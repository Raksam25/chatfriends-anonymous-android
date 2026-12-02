package com.rakeshsamant.chatfriends.data.repository

import com.rakeshsamant.chatfriends.data.local.MessageDao
import com.rakeshsamant.chatfriends.data.local.OnboardingPrefs
import com.rakeshsamant.chatfriends.data.remote.dto.ProfileDto
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

class AuthRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val onboardingPrefs: OnboardingPrefs,
    private val messageDao: MessageDao,
) : AuthRepository {

    override suspend fun isLoggedIn(): Boolean {
        auth.awaitInitialization()
        return auth.currentSessionOrNull() != null
    }

    /**
     * Authoritative onboarding check: the local flag is device-only and is cleared on sign-out,
     * so a returning sign-in (or a new device) must confirm against the server that a profile row
     * exists before skipping onboarding — otherwise onboarding would re-run and overwrite the profile.
     */
    override suspend fun hasCompletedOnboarding(): DataResult<Boolean> {
        if (onboardingPrefs.isCompleted()) return DataResult.Ok(true)
        val uid = auth.currentUserOrNull()?.id ?: return DataResult.Ok(false)
        // A failed lookup is an error, never "completed": defaulting to true on a network blip let
        // brand-new users skip onboarding (display name, interests, consent) with no profile row.
        return dataResult {
            val exists = postgrest.from("profiles").select { filter { eq("user_id", uid) } }
                .decodeList<ProfileDto>().isNotEmpty()
            if (exists) onboardingPrefs.setCompleted(true)
            exists
        }
    }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        dateOfBirth: String,
    ): DataResult<Unit> = dataResult {
        auth.signUpWith(Email) {
            this.email = email
            this.password = password
            data = buildJsonObject { put("date_of_birth", dateOfBirth) }
        }
        Unit
    }

    override suspend fun signInWithEmail(email: String, password: String): DataResult<Unit> = dataResult {
        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    override suspend fun signOut() {
        runCatching { auth.signOut() }
        onboardingPrefs.setCompleted(false)
        // The cache holds plaintext message bodies; the next account on this device must not see them.
        messageDao.deleteAll()
    }

    override fun currentUserId(): String? = auth.currentUserOrNull()?.id
}
