package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.domain.model.AgeVerificationStart
import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import com.rakeshsamant.chatfriends.domain.model.Connection
import com.rakeshsamant.chatfriends.domain.model.ConnectionRequest
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.Intent
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageType
import com.rakeshsamant.chatfriends.domain.model.Profile
import kotlinx.coroutines.flow.Flow

/** Thin result wrapper so ViewModels can render error state without try/catch everywhere. */
sealed interface DataResult<out T> {
    data class Ok<T>(val value: T) : DataResult<T>
    data class Err(val message: String, val cause: Throwable? = null) : DataResult<Nothing>
}

interface AuthRepository {
    suspend fun isLoggedIn(): Boolean
    /**
     * Ok(true/false) when the server answered; Err when it could not be reached. Callers must NOT
     * treat Err as "completed": that would let a new user skip onboarding (and its consent step).
     */
    suspend fun hasCompletedOnboarding(): DataResult<Boolean>
    suspend fun signUpWithEmail(email: String, password: String, dateOfBirth: String): DataResult<Unit>
    suspend fun signInWithEmail(email: String, password: String): DataResult<Unit>
    suspend fun signOut()
    fun currentUserId(): String?
}

interface ProfileRepository {
    suspend fun getMyProfile(): DataResult<Profile>
    suspend fun updateMyProfile(profile: Profile): DataResult<Unit>
    suspend fun completeOnboarding(
        displayName: String,
        interests: List<String>,
        intents: List<Intent>,
        photoBytes: ByteArray?,
    ): DataResult<Unit>
    /** Returns the redacted view permitted by RLS; full profile only after a mutual connection. */
    suspend fun getProfile(userId: String): DataResult<Profile>
    suspend fun getPreferences(): DataResult<DiscoveryPreferences>
    suspend fun updatePreferences(prefs: DiscoveryPreferences): DataResult<Unit>
    /** Requires the account password: the server re-authenticates before deleting anything. */
    suspend fun deleteAccount(password: String): DataResult<Unit>
    /** Required before the DATING intent can be enabled (selfie liveness / ID check). */
    suspend fun startAgeVerification(): DataResult<AgeVerificationStart>
}

interface DiscoveryRepository {
    suspend fun updatePresence(lat: Double, lon: Double): DataResult<Unit>
    suspend fun nearby(prefs: DiscoveryPreferences): DataResult<List<DiscoveryCard>>
    suspend fun byDestination(destination: String): DataResult<List<DiscoveryCard>>
    /**
     * Publishes that the caller will be at [destinationName] so others' destination search can
     * find them; destination_users only ever matches rows written here. [startDate]/[endDate] are
     * ISO-8601 (yyyy-MM-dd), start <= end.
     */
    suspend fun shareTravelPlan(destinationName: String, startDate: String, endDate: String): DataResult<Unit>
    /**
     * Enters (or refreshes a place in) the random-match queue; the backend Edge Function enforces
     * safety then scores. Returns null (inside Ok) when no match was found yet on this attempt —
     * the caller is expected to keep calling this (or otherwise watch for a newly created chat)
     * while still queued, since the match that eventually pairs this user may be driven by someone
     * else's call instead of this one.
     */
    suspend fun startRandomMatch(intents: List<Intent>): DataResult<String? /* chatId */>
    suspend fun stopRandomMatch(): DataResult<Unit>
    /** Opens (or reuses) a temporary chat with a discovered user. */
    suspend fun startConversation(targetUserId: String): DataResult<String /* chatId */>
}

interface ChatRepository {
    suspend fun listChats(): DataResult<List<ChatRoom>>
    fun observeMessages(chatId: String): Flow<List<Message>>
    suspend fun sendMessage(chatId: String, type: MessageType, content: String): DataResult<Unit>
    suspend fun sendMedia(chatId: String, type: MessageType, bytes: ByteArray, mime: String): DataResult<Unit>
    /** Mints a short-lived signed URL for a `chat-media` storage path, for display at render time. */
    suspend fun getMediaUrl(path: String): DataResult<String>
    suspend fun markRead(chatId: String): DataResult<Unit>
    suspend fun endChat(chatId: String): DataResult<Unit>
    suspend fun muteChat(chatId: String, muted: Boolean): DataResult<Unit>
    suspend fun deleteChat(chatId: String): DataResult<Unit>
}

interface ConnectionRepository {
    suspend fun sendRequest(chatId: String): DataResult<Unit>
    suspend fun incomingRequests(): DataResult<List<ConnectionRequest>>
    suspend fun accept(requestId: String): DataResult<Unit>
    suspend fun reject(requestId: String): DataResult<Unit>
    suspend fun listConnections(): DataResult<List<Connection>>
    suspend fun remove(connectionId: String): DataResult<Unit>
}

interface SafetyRepository {
    suspend fun block(userId: String): DataResult<Unit>
    suspend fun unblock(userId: String): DataResult<Unit>
    suspend fun listBlocked(): DataResult<List<BlockedUser>>
    suspend fun report(
        reportedUserId: String,
        chatId: String?,
        reason: String,
        description: String?,
        attachRecentMessages: Boolean,
    ): DataResult<Unit>
}
