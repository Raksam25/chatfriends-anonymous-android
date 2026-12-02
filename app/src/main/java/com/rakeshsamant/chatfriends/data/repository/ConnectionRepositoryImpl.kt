package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.remote.dto.ChatParticipantDto
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.remote.dto.ConnectionDto
import com.rakeshsamant.chatfriends.data.remote.dto.ConnectionRequestDto
import com.rakeshsamant.chatfriends.data.remote.dto.ConnectionRequestInsertDto
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.domain.model.Connection
import com.rakeshsamant.chatfriends.domain.model.ConnectionRequest
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

class ConnectionRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val functions: Functions,
) : ConnectionRepository {

    private fun requireUserId(): String = auth.currentUserOrNull()?.id ?: error(UiStrings.get(R.string.err_not_signed_in))

    override suspend fun sendRequest(chatId: String): DataResult<Unit> = dataResult {
        val me = requireUserId()
        val other = postgrest.from("chat_participants").select {
            filter {
                eq("chat_id", chatId)
                neq("user_id", me)
            }
        }.decodeList<ChatParticipantDto>().firstOrNull() ?: error(UiStrings.get(R.string.err_no_other_participant))
        postgrest.from("connection_requests").insert(
            ConnectionRequestInsertDto(chatId = chatId, senderId = me, receiverId = other.userId)
        )
        Unit
    }

    override suspend fun incomingRequests(): DataResult<List<ConnectionRequest>> = dataResult {
        val me = requireUserId()
        postgrest.from("connection_requests").select {
            filter {
                eq("receiver_id", me)
                eq("request_status", "pending")
            }
        }.decodeList<ConnectionRequestDto>().map { it.toDomain() }
    }

    override suspend fun accept(requestId: String): DataResult<Unit> = dataResult {
        functions.invokeJson("accept-connection", buildJsonObject { put("requestId", requestId) })
        Unit
    }

    override suspend fun reject(requestId: String): DataResult<Unit> = dataResult {
        postgrest.from("connection_requests").update({ set("request_status", "declined") }) {
            filter { eq("id", requestId) }
        }
        Unit
    }

    override suspend fun listConnections(): DataResult<List<Connection>> = dataResult {
        postgrest.rpc("list_connections").decodeList<ConnectionDto>().map { it.toDomain() }
    }

    override suspend fun remove(connectionId: String): DataResult<Unit> = dataResult {
        // connections delete/update is revoked from clients; the RPC soft-removes it.
        postgrest.rpc("remove_connection", buildJsonObject { put("p_connection_id", connectionId) })
        Unit
    }
}
