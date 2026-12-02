package com.rakeshsamant.chatfriends.ui

import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.data.repository.*
import com.rakeshsamant.chatfriends.domain.model.*
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.rules.TestWatcher
import org.junit.runner.Description

private val context: Context get() = ApplicationProvider.getApplicationContext()

/** Real resource text, so assertions read like what a user sees and fail if a string goes missing. */
fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

/** Makes UiStrings (used by ViewModels/repositories) resolve against the real resources, then restores it. */
class RealStringsRule : TestWatcher() {
    override fun starting(description: Description) {
        UiStrings.install { id, args -> context.getString(id, *args) }
    }
    override fun finished(description: Description) = UiStrings.reset()
}

class FakeSafetyRepository(var blocked: List<BlockedUser> = emptyList()) : SafetyRepository {
    val unblocked = mutableListOf<String>()
    override suspend fun block(userId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun unblock(userId: String): DataResult<Unit> {
        unblocked += userId
        blocked = blocked.filterNot { it.userId == userId }
        return DataResult.Ok(Unit)
    }
    override suspend fun listBlocked(): DataResult<List<BlockedUser>> = DataResult.Ok(blocked)
    override suspend fun report(
        reportedUserId: String, chatId: String?, reason: String, description: String?, attachRecentMessages: Boolean,
    ): DataResult<Unit> = DataResult.Ok(Unit)
}

class FakeProfileRepository(
    var profile: Profile = Profile(userId = "me", displayName = "Alex"),
    var deleteResult: DataResult<Unit> = DataResult.Ok(Unit),
) : ProfileRepository {
    val deletePasswords = mutableListOf<String>()
    override suspend fun getMyProfile(): DataResult<Profile> = DataResult.Ok(profile)
    override suspend fun updateMyProfile(profile: Profile): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun completeOnboarding(
        displayName: String, interests: List<String>, intents: List<Intent>, photoBytes: ByteArray?,
    ): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun getProfile(userId: String): DataResult<Profile> = DataResult.Ok(profile)
    override suspend fun getPreferences(): DataResult<DiscoveryPreferences> = DataResult.Ok(DiscoveryPreferences())
    override suspend fun updatePreferences(prefs: DiscoveryPreferences): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun deleteAccount(password: String): DataResult<Unit> {
        deletePasswords += password
        return deleteResult
    }
    override suspend fun startAgeVerification(): DataResult<AgeVerificationStart> =
        DataResult.Ok(AgeVerificationStart("pending", null))
}

class FakeChatRepository(var chats: List<ChatRoom> = emptyList()) : ChatRepository {
    val messages = MutableStateFlow<List<Message>>(emptyList())
    val sent = mutableListOf<String>()
    override suspend fun listChats(): DataResult<List<ChatRoom>> = DataResult.Ok(chats)
    override fun observeMessages(chatId: String): Flow<List<Message>> = messages
    override suspend fun sendMessage(chatId: String, type: MessageType, content: String): DataResult<Unit> {
        sent += content
        return DataResult.Ok(Unit)
    }
    override suspend fun sendMedia(chatId: String, type: MessageType, bytes: ByteArray, mime: String) = DataResult.Ok(Unit)
    override suspend fun getMediaUrl(path: String): DataResult<String> = DataResult.Ok("https://example.invalid/$path")
    override suspend fun markRead(chatId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun endChat(chatId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun muteChat(chatId: String, muted: Boolean): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun deleteChat(chatId: String): DataResult<Unit> = DataResult.Ok(Unit)
}

class FakeConnectionRepository : ConnectionRepository {
    override suspend fun sendRequest(chatId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun incomingRequests(): DataResult<List<ConnectionRequest>> = DataResult.Ok(emptyList())
    override suspend fun accept(requestId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun reject(requestId: String): DataResult<Unit> = DataResult.Ok(Unit)
    override suspend fun listConnections(): DataResult<List<Connection>> = DataResult.Ok(emptyList())
    override suspend fun remove(connectionId: String): DataResult<Unit> = DataResult.Ok(Unit)
}
