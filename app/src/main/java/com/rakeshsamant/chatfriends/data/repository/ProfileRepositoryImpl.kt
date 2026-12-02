package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.local.MessageDao
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.local.OnboardingPrefs
import com.rakeshsamant.chatfriends.data.remote.dto.DiscoveryPreferencesDto
import com.rakeshsamant.chatfriends.data.remote.dto.ProfileDto
import com.rakeshsamant.chatfriends.data.remote.dto.ProfileWriteDto
import com.rakeshsamant.chatfriends.data.remote.dto.UserIntentDto
import com.rakeshsamant.chatfriends.data.remote.dto.parseEnumOrNull
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.data.remote.dto.toDto
import com.rakeshsamant.chatfriends.data.remote.dto.toWriteDto
import com.rakeshsamant.chatfriends.domain.model.AgeVerificationStart
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.Intent
import com.rakeshsamant.chatfriends.domain.model.Profile
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

class ProfileRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val storage: Storage,
    private val functions: Functions,
    private val onboardingPrefs: OnboardingPrefs,
    private val messageDao: MessageDao,
) : ProfileRepository {

    private fun requireUserId(): String =
        auth.currentUserOrNull()?.id ?: error(UiStrings.get(R.string.err_not_signed_in))

    override suspend fun getMyProfile(): DataResult<Profile> = dataResult { loadProfile(requireUserId()) }

    override suspend fun getProfile(userId: String): DataResult<Profile> = dataResult { loadProfile(userId) }

    private suspend fun loadProfile(userId: String): Profile {
        val dto = postgrest.from("profiles").select { filter { eq("user_id", userId) } }
            .decodeSingle<ProfileDto>()
        val interests = postgrest.rpc("user_interest_names", buildJsonObject { put("p_user_id", userId) })
            .decodeAs<List<String>>()
        val intents = postgrest.rpc("user_intent_names", buildJsonObject { put("p_user_id", userId) })
            .decodeAs<List<String>>().mapNotNull { parseEnumOrNull<Intent>(it) }
        return dto.toDomain(interests, intents)
    }

    override suspend fun updateMyProfile(profile: Profile): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        postgrest.from("profiles").upsert(profile.copy(userId = userId).toWriteDto())
        postgrest.rpc(
            "set_user_interests",
            buildJsonObject {
                put("p_names", buildJsonArray { profile.interests.forEach { add(JsonPrimitive(it)) } })
            },
        )
    }

    override suspend fun completeOnboarding(
        displayName: String,
        interests: List<String>,
        intents: List<Intent>,
        photoBytes: ByteArray?,
    ): DataResult<Unit> = dataResult {
        val userId = requireUserId()
        val photoUrl = photoBytes?.let {
            val path = "$userId/avatar.jpg"
            val bucket = storage.from("avatars")
            bucket.upload(path, it) { upsert = true }
            bucket.publicUrl(path)
        }
        postgrest.from("profiles").upsert(
            ProfileWriteDto(userId = userId, displayName = displayName, photoUrl = photoUrl)
        )
        replaceInterestsAndIntents(interests, intents)
        onboardingPrefs.setCompleted(true)
    }

    private suspend fun replaceInterestsAndIntents(interests: List<String>, intents: List<Intent>) {
        postgrest.rpc(
            "set_user_interests",
            buildJsonObject {
                put("p_names", buildJsonArray { interests.forEach { add(JsonPrimitive(it)) } })
            },
        )
        // Goes through set_active_intents (not a direct user_intents write) so DATING is silently
        // no-op'd for an unverified account instead of tripping enforce_dating_verified and failing
        // the whole write after the previous selection was already cleared.
        postgrest.rpc(
            "set_active_intents",
            buildJsonObject {
                put("p_intents", buildJsonArray { intents.forEach { add(JsonPrimitive(it.name)) } })
            },
        )
    }

    override suspend fun getPreferences(): DataResult<DiscoveryPreferences> = dataResult {
        val userId = requireUserId()
        val base = postgrest.from("discovery_preferences").select { filter { eq("user_id", userId) } }
            .decodeList<DiscoveryPreferencesDto>()
            .firstOrNull()?.toDomain() ?: DiscoveryPreferences()
        // Active intents live in user_intents (is_active), not on discovery_preferences.
        val activeIntents = postgrest.from("user_intents").select {
            filter {
                eq("user_id", userId)
                eq("is_active", true)
            }
        }.decodeList<UserIntentDto>().mapNotNull { parseEnumOrNull<Intent>(it.intent) }
        base.copy(activeIntents = activeIntents)
    }

    override suspend fun updatePreferences(prefs: DiscoveryPreferences): DataResult<Unit> = dataResult {
        postgrest.from("discovery_preferences").upsert(prefs.toDto(requireUserId()))
        postgrest.rpc(
            "set_active_intents",
            buildJsonObject {
                put("p_intents", buildJsonArray { prefs.activeIntents.forEach { add(JsonPrimitive(it.name)) } })
            },
        )
        Unit
    }

    override suspend fun deleteAccount(password: String): DataResult<Unit> = dataResult {
        // Any failure here (network, rate limit, function missing or erroring) must surface as an
        // error. It previously swallowed a missing function, told the user their data was deleted,
        // and signed them out with the account still intact.
        functions.invokeJson("delete-account", buildJsonObject {
            put("confirm", true)
            put("password", password)
        })

        // From here the account no longer exists server-side, so local cleanup is best effort and
        // must never turn a completed deletion into a reported failure (the stored token is now
        // invalid, so the server-side sign-out call is expected to fail).
        runCatching { auth.signOut() }
        onboardingPrefs.setCompleted(false)
        messageDao.deleteAll()
    }

    override suspend fun startAgeVerification(): DataResult<AgeVerificationStart> = dataResult {
        parseAgeVerificationStart(functions.invokeJson("start-age-verification"))
    }
}

/** Only an https URL is ever offered to the user: the response is from our backend, but never trust a scheme. */
internal fun parseAgeVerificationStart(o: kotlinx.serialization.json.JsonObject): AgeVerificationStart {
    val status = (o["status"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: "pending"
    val url = (o["url"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") }
    return AgeVerificationStart(status, url)
}
