package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.remote.dto.BlockDto
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.remote.dto.BlockedUserDto
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

class SafetyRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val functions: Functions,
) : SafetyRepository {

    private fun requireUserId(): String = auth.currentUserOrNull()?.id ?: error(UiStrings.get(R.string.err_not_signed_in))

    override suspend fun block(userId: String): DataResult<Unit> = dataResult {
        postgrest.from("blocks").insert(BlockDto(blockerId = requireUserId(), blockedId = userId))
        Unit
    }

    override suspend fun unblock(userId: String): DataResult<Unit> = dataResult {
        val me = requireUserId()
        postgrest.from("blocks").delete {
            filter {
                eq("blocker_id", me)
                eq("blocked_id", userId)
            }
        }
        Unit
    }

    override suspend fun listBlocked(): DataResult<List<BlockedUser>> = dataResult {
        postgrest.rpc("list_blocked_users").decodeList<BlockedUserDto>().map { it.toDomain() }
    }

    override suspend fun report(
        reportedUserId: String,
        chatId: String?,
        reason: String,
        description: String?,
        attachRecentMessages: Boolean,
    ): DataResult<Unit> = dataResult {
        functions.invokeJson(
            "submit-report",
            buildJsonObject {
                put("reportedUserId", reportedUserId)
                put("chatId", chatId?.let { JsonPrimitive(it) } ?: JsonNull)
                put("reason", reason)
                put("description", description?.let { JsonPrimitive(it) } ?: JsonNull)
                put("attachRecentMessages", attachRecentMessages)
            },
        )
        Unit
    }
}
