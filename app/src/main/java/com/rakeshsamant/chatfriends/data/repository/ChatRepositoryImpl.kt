package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.local.MessageDao
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.local.secure.TextCipher
import com.rakeshsamant.chatfriends.data.local.toDomain
import com.rakeshsamant.chatfriends.data.local.toEntity
import com.rakeshsamant.chatfriends.data.remote.dto.ChatRoomDto
import com.rakeshsamant.chatfriends.data.remote.dto.MessageDto
import com.rakeshsamant.chatfriends.data.remote.dto.MessageInsertDto
import com.rakeshsamant.chatfriends.data.remote.dto.toDbValue
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageType
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecord
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.storage.Storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours

class ChatRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val realtime: Realtime,
    private val storage: Storage,
    private val messageDao: MessageDao,
    private val cipher: TextCipher,
) : ChatRepository {

    // Channel teardown must outlive the channelFlow's own (already-cancelling) scope, or the
    // cleanup launched from awaitClose never runs and "messages:<chatId>" channels leak.
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun requireUserId(): String = auth.currentUserOrNull()?.id ?: error(UiStrings.get(R.string.err_not_signed_in))

    override suspend fun listChats(): DataResult<List<ChatRoom>> = dataResult {
        postgrest.rpc("list_chats").decodeList<ChatRoomDto>().map { it.toDomain() }
    }

    override fun observeMessages(chatId: String): Flow<List<Message>> = channelFlow {
        val byId = LinkedHashMap<String, Message>()
        suspend fun publish() = send(byId.values.sortedBy { it.createdAt })

        // Offline-ready: show cached messages immediately.
        runCatching { messageDao.getForChat(chatId) }.getOrNull()?.let { cached ->
            cached.forEach { row -> row.toDomain(cipher)?.let { byId[it.id] = it } }
            if (byId.isNotEmpty()) publish()
        }

        // Subscribe before the initial select so no insert is lost in between.
        val channel = realtime.channel("messages:$chatId")
        val inserts = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "messages"
            filter("chat_id", FilterOperator.EQ, chatId)
        }
        val job = launch {
            inserts.catch { }.collect { action ->
                val msg = action.decodeRecord<MessageDto>().toDomain()
                byId[msg.id] = msg
                runCatching { messageDao.upsertAll(listOf(msg.toEntity(cipher))) }
                publish()
            }
        }
        runCatching { channel.subscribe(blockUntilSubscribed = true) }

        runCatching {
            postgrest.from("messages").select {
                filter { eq("chat_id", chatId) }
                order("created_at", io.github.jan.supabase.postgrest.query.Order.ASCENDING)
            }.decodeList<MessageDto>().map { it.toDomain() }
        }.onSuccess { remote ->
            remote.forEach { byId[it.id] = it }
            runCatching { messageDao.upsertAll(remote.map { it.toEntity(cipher) }) }
            publish()
        }

        awaitClose {
            job.cancel()
            cleanupScope.launch {
                runCatching { channel.unsubscribe() }
                runCatching { realtime.removeChannel(channel) }
            }
        }
    }

    override suspend fun sendMessage(chatId: String, type: MessageType, content: String): DataResult<Unit> =
        dataResult {
            postgrest.from("messages").insert(
                MessageInsertDto(chatId, requireUserId(), type.toDbValue(), content)
            )
            Unit
        }

    override suspend fun sendMedia(
        chatId: String,
        type: MessageType,
        bytes: ByteArray,
        mime: String,
    ): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        val ext = mime.substringAfter('/', "bin").substringBefore(';')
        val path = "$chatId/${UUID.randomUUID()}.$ext"
        val bucket = storage.from("chat-media")
        bucket.upload(path, bytes) { contentType = ContentType.parse(mime) }
        // Store the storage path, not a signed URL: a URL signed now would expire (even a 365-day
        // one) long before a permanent chat's media does. The path is resolved to a fresh signed
        // URL on demand via getMediaUrl.
        postgrest.from("messages").insert(MessageInsertDto(chatId, userId, type.toDbValue(), path))
        Unit
    }

    override suspend fun getMediaUrl(path: String): DataResult<String> = dataResult {
        storage.from("chat-media").createSignedUrl(path, 1.hours)
    }

    override suspend fun markRead(chatId: String): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        postgrest.from("chat_participants").update({ set("last_read_at", Instant.now().toString()) }) {
            filter {
                eq("chat_id", chatId)
                eq("user_id", userId)
            }
        }
        Unit
    }

    override suspend fun endChat(chatId: String): DataResult<Unit> = dataResult {
        // chat_rooms update is revoked from clients; the RPC closes the room for both members.
        postgrest.rpc("end_chat", buildJsonObject { put("p_chat_id", chatId) })
        Unit
    }

    override suspend fun muteChat(chatId: String, muted: Boolean): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        postgrest.from("chat_participants").update({ set("muted", muted) }) {
            filter {
                eq("chat_id", chatId)
                eq("user_id", userId)
            }
        }
        Unit
    }

    override suspend fun deleteChat(chatId: String): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        // No delete policy exists on chat_participants; leaving (participant_status = 'left') is the
        // granted path and removes the chat from this user's list_chats results.
        postgrest.from("chat_participants").update({ set("participant_status", "left") }) {
            filter {
                eq("chat_id", chatId)
                eq("user_id", userId)
            }
        }
        runCatching { messageDao.deleteForChat(chatId) }
        Unit
    }
}
