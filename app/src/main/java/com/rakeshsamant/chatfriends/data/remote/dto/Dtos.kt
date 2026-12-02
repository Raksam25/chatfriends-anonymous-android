package com.rakeshsamant.chatfriends.data.remote.dto

import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.ChatType
import com.rakeshsamant.chatfriends.domain.model.Connection
import com.rakeshsamant.chatfriends.domain.model.ConnectionRequest
import com.rakeshsamant.chatfriends.domain.model.ConnectionRequestStatus
import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.DiscoveryType
import com.rakeshsamant.chatfriends.domain.model.Gender
import com.rakeshsamant.chatfriends.domain.model.Intent
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageStatus
import com.rakeshsamant.chatfriends.domain.model.MessageType
import com.rakeshsamant.chatfriends.domain.model.Profile
import com.rakeshsamant.chatfriends.domain.model.ProfileVisibility
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** DB enums are stored lowercase; parse leniently so unknown values never crash the app. */
internal inline fun <reified E : Enum<E>> parseEnum(value: String?, default: E): E =
    value?.let { v -> enumValues<E>().firstOrNull { it.name.equals(v, ignoreCase = true) } } ?: default

internal inline fun <reified E : Enum<E>> parseEnumOrNull(value: String?): E? =
    value?.let { v -> enumValues<E>().firstOrNull { it.name.equals(v, ignoreCase = true) } }

internal fun Enum<*>.dbValue(): String = name.lowercase()

/** messages.message_type uses 'audio' for what the app models as VOICE. */
internal fun MessageType.toDbValue(): String = when (this) {
    MessageType.VOICE -> "audio"
    else -> name.lowercase()
}

internal fun parseMessageType(value: String?): MessageType = when (value?.lowercase()) {
    "image" -> MessageType.IMAGE
    "audio", "voice" -> MessageType.VOICE
    else -> MessageType.TEXT
}

/** Read shape of a `profiles` row. `verified` lives on the `users` table, surfaced here via verified_status. */
@Serializable
data class ProfileDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String = "",
    val bio: String? = null,
    @SerialName("photo_url") val photoUrl: String? = null,
    val gender: String? = null,
    val city: String? = null,
    val country: String? = null,
    @SerialName("profile_visibility") val profileVisibility: String? = null,
    @SerialName("verified_status") val verifiedStatus: String? = null,
)

/** Only the columns a client may write to `profiles`; verified_status is server-controlled. */
@Serializable
data class ProfileWriteDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String,
    val bio: String? = null,
    @SerialName("photo_url") val photoUrl: String? = null,
    val gender: String? = null,
    val city: String? = null,
    val country: String? = null,
    // 'connections_only' | 'hidden' — the DB's two states (see ProfileVisibility).
    @SerialName("profile_visibility") val profileVisibility: String = "connections_only",
)

@Serializable
data class UserIntentDto(
    @SerialName("user_id") val userId: String,
    @SerialName("intent_type") val intent: String,
)

fun ProfileDto.toDomain(interests: List<String>, intents: List<Intent>) = Profile(
    userId = userId,
    displayName = displayName,
    bio = bio,
    photoUrl = photoUrl,
    gender = parseEnumOrNull<Gender>(gender),
    city = city,
    country = country,
    interests = interests,
    intents = intents,
    verified = verifiedStatus == "verified",
    visibility = parseEnum(profileVisibility, ProfileVisibility.CONNECTIONS_ONLY),
)

fun Profile.toWriteDto() = ProfileWriteDto(
    userId = userId,
    displayName = displayName,
    bio = bio,
    photoUrl = photoUrl,
    gender = gender?.dbValue(),
    city = city,
    country = country,
    profileVisibility = visibility.dbValue(),
)

@Serializable
data class DiscoveryPreferencesDto(
    @SerialName("user_id") val userId: String,
    @SerialName("search_radius") val radiusMeters: Int = 5_000,
    @SerialName("preferred_languages") val preferredLanguages: List<String> = emptyList(),
    @SerialName("preferred_age_min") val ageMin: Int = 18,
    @SerialName("preferred_age_max") val ageMax: Int = 99,
    @SerialName("preferred_genders") val preferredGenders: List<String> = emptyList(),
    @SerialName("online_discovery_enabled") val onlineDiscoveryEnabled: Boolean = true,
)

// Active intents live in the `user_intents` table, not on discovery_preferences, so the domain
// model's activeIntents keeps its default here and is populated from that table separately.
fun DiscoveryPreferencesDto.toDomain() = DiscoveryPreferences(
    radiusMeters = radiusMeters,
    preferredLanguages = preferredLanguages,
    ageMin = ageMin,
    ageMax = ageMax,
    preferredGenders = preferredGenders.mapNotNull { parseEnumOrNull<Gender>(it) },
    onlineDiscoveryEnabled = onlineDiscoveryEnabled,
)

fun DiscoveryPreferences.toDto(userId: String) = DiscoveryPreferencesDto(
    userId = userId,
    radiusMeters = radiusMeters,
    preferredLanguages = preferredLanguages,
    ageMin = ageMin,
    ageMax = ageMax,
    preferredGenders = preferredGenders.map { it.dbValue() },
    onlineDiscoveryEnabled = onlineDiscoveryEnabled,
)

/** Write shape for `travel_plans`: the only path that makes destination discovery non-empty. */
@Serializable
data class TravelPlanInsertDto(
    @SerialName("user_id") val userId: String,
    @SerialName("destination_name") val destinationName: String,
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String,
)

/** Row returned by the nearby_users / destination_users RPCs. */
@Serializable
data class DiscoveryCardDto(
    @SerialName("user_id") val userId: String,
    @SerialName("temporary_alias") val temporaryAlias: String,
    @SerialName("distance_band") val distanceBand: String = "",
    @SerialName("shared_interests") val sharedInterests: List<String> = emptyList(),
    val intents: List<String> = emptyList(),
    @SerialName("photo_url") val photoUrl: String? = null,
)

fun DiscoveryCardDto.toDomain() = DiscoveryCard(
    userId = userId,
    temporaryAlias = temporaryAlias,
    distanceBand = distanceBand,
    sharedInterests = sharedInterests,
    intents = intents.mapNotNull { parseEnumOrNull<Intent>(it) },
    photoUrl = photoUrl,
)

/** Row returned by the list_chats view/RPC. */
@Serializable
data class ChatRoomDto(
    val id: String,
    val type: String,
    @SerialName("discovery_type") val discoveryType: String,
    @SerialName("other_alias") val otherAlias: String = "",
    @SerialName("other_user_id") val otherUserId: String,
    @SerialName("last_message_preview") val lastMessagePreview: String? = null,
    @SerialName("last_message_at") val lastMessageAt: String? = null,
    @SerialName("profile_revealed") val profileRevealed: Boolean = false,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("muted") val muted: Boolean = false,
)

fun ChatRoomDto.toDomain() = ChatRoom(
    id = id,
    type = parseEnum(type, ChatType.TEMPORARY),
    discoveryType = parseEnum(discoveryType, DiscoveryType.NEARBY),
    otherAlias = otherAlias,
    otherUserId = otherUserId,
    lastMessagePreview = lastMessagePreview,
    lastMessageAt = lastMessageAt,
    profileRevealed = profileRevealed,
    unreadCount = unreadCount,
    muted = muted,
)

@Serializable
data class MessageDto(
    val id: String,
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("message_type") val type: String = "text",
    val content: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("message_status") val status: String? = null,
)

@Serializable
data class MessageInsertDto(
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("message_type") val type: String,
    val content: String,
)

fun MessageDto.toDomain() = Message(
    id = id,
    chatId = chatId,
    senderId = senderId,
    type = parseMessageType(type),
    content = content,
    createdAt = createdAt,
    status = parseEnum(status, MessageStatus.SENT),
)

@Serializable
data class ConnectionRequestDto(
    val id: String,
    // connection_requests.chat_id is nullable (ON DELETE SET NULL when the room is removed).
    @SerialName("chat_id") val chatId: String? = null,
    @SerialName("sender_id") val senderId: String,
    @SerialName("receiver_id") val receiverId: String,
    @SerialName("request_status") val status: String = "pending",
)

// request_status is not granted to clients on insert (DB defaults it to 'pending'), so it is omitted.
@Serializable
data class ConnectionRequestInsertDto(
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("receiver_id") val receiverId: String,
)

fun ConnectionRequestDto.toDomain() = ConnectionRequest(
    id = id,
    chatId = chatId,
    senderId = senderId,
    receiverId = receiverId,
    status = parseEnum(status, ConnectionRequestStatus.PENDING),
)

@Serializable
data class ChatParticipantDto(
    @SerialName("chat_id") val chatId: String,
    @SerialName("user_id") val userId: String,
)

/** Row from the connections view, already joined with the other user's display fields. */
@Serializable
data class ConnectionDto(
    val id: String,
    @SerialName("other_user_id") val otherUserId: String,
    @SerialName("other_display_name") val otherDisplayName: String = "",
    @SerialName("connection_type") val connectionType: String = "friendship",
    @SerialName("photo_url") val photoUrl: String? = null,
)

fun ConnectionDto.toDomain() = Connection(
    id = id,
    otherUserId = otherUserId,
    otherDisplayName = otherDisplayName,
    connectionType = parseEnum(connectionType, Intent.FRIENDSHIP),
    photoUrl = photoUrl,
)

@Serializable
data class BlockDto(
    @SerialName("blocker_id") val blockerId: String,
    @SerialName("blocked_id") val blockedId: String,
)

/** Row from the list_blocked_users() RPC. */
@Serializable
data class BlockedUserDto(
    @SerialName("user_id") val userId: String,
    val alias: String,
    @SerialName("blocked_at") val blockedAt: String? = null,
)

fun BlockedUserDto.toDomain() = BlockedUser(userId = userId, alias = alias, blockedAt = blockedAt)
