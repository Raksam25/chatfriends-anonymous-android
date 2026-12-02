package com.rakeshsamant.chatfriends.domain.model

/** Social intentions a user can advertise. Dating is gated behind age verification. */
enum class Intent {
    FRIENDSHIP, TRAVEL, EXPLORING, SOCIAL, DATING, NETWORKING;

    companion object {
        /** What the UI offers. Dating is hidden unless age verification is available (BuildConfig.DATING_ENABLED). */
        val offered: List<Intent> get() = entries.filter { it != DATING || com.rakeshsamant.chatfriends.BuildConfig.DATING_ENABLED }
    }
}

/** Result of asking the backend to start age verification. [url] is where the user completes it. */
data class AgeVerificationStart(val status: String, val url: String?)

enum class Gender { MALE, FEMALE, NON_BINARY, OTHER, PREFER_NOT_TO_SAY }

/** Matches the backend `profiles.profile_visibility` column; reveal itself is governed by RLS. */
enum class ProfileVisibility { CONNECTIONS_ONLY, HIDDEN }

enum class ChatType { TEMPORARY, PERMANENT }

enum class DiscoveryType { NEARBY, RANDOM, DESTINATION }

enum class ChatParticipantStatus { ACTIVE, LEFT, REMOVED }

enum class ConnectionRequestStatus { PENDING, ACCEPTED, DECLINED, CANCELLED, EXPIRED }

enum class MessageType { TEXT, IMAGE, VOICE }

enum class MessageStatus { SENDING, SENT, DELIVERED, READ, FAILED }

/** Public-facing profile. Fields are redacted server-side (RLS) before a mutual connection exists. */
data class Profile(
    val userId: String,
    val displayName: String,
    val bio: String? = null,
    val photoUrl: String? = null,
    val gender: Gender? = null,
    val city: String? = null,
    val country: String? = null,
    val interests: List<String> = emptyList(),
    val intents: List<Intent> = emptyList(),
    val verified: Boolean = false,
    val visibility: ProfileVisibility = ProfileVisibility.CONNECTIONS_ONLY,
)

/** Discovery preferences used by the matching engine. */
data class DiscoveryPreferences(
    val radiusMeters: Int = 3_000,
    val preferredLanguages: List<String> = emptyList(),
    val ageMin: Int = 18,
    val ageMax: Int = 99,
    val preferredGenders: List<Gender> = emptyList(),
    val onlineDiscoveryEnabled: Boolean = true,
    val activeIntents: List<Intent> = listOf(Intent.FRIENDSHIP),
)

/** A person surfaced in the Discover feed. Only approximate distance is ever exposed. */
data class DiscoveryCard(
    val userId: String,
    val temporaryAlias: String,
    val distanceBand: String,   // e.g. "within 1 km" — never exact coordinates
    val sharedInterests: List<String>,
    val intents: List<Intent>,
    val photoUrl: String? = null,
)

data class ChatRoom(
    val id: String,
    val type: ChatType,
    val discoveryType: DiscoveryType,
    val otherAlias: String,
    val otherUserId: String,
    val lastMessagePreview: String? = null,
    val lastMessageAt: String? = null,
    val profileRevealed: Boolean = false,
    val unreadCount: Int = 0,
    val muted: Boolean = false,
)

data class Message(
    val id: String,
    val chatId: String,
    val senderId: String,
    val type: MessageType,
    val content: String,          // text, or a signed media URL for image/voice
    val createdAt: String,
    val status: MessageStatus = MessageStatus.SENT,
)

data class ConnectionRequest(
    val id: String,
    val chatId: String? = null,
    val senderId: String,
    val receiverId: String,
    val status: ConnectionRequestStatus,
)

data class Connection(
    val id: String,
    val otherUserId: String,
    val otherDisplayName: String,
    val connectionType: Intent,
    val photoUrl: String? = null,
)

/** Someone the current user has blocked. [alias] is the same anonymous alias discovery showed. */
data class BlockedUser(
    val userId: String,
    val alias: String,
    val blockedAt: String? = null,
)

data class TravelPlan(
    val id: String,
    val destinationName: String,
    val startDate: String?,
    val endDate: String?,
)
