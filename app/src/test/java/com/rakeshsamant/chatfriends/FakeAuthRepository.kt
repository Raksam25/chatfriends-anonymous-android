package com.rakeshsamant.chatfriends

import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult

/** Programmable stand-in for the real repository; every answer can be changed mid-test. */
class FakeAuthRepository : AuthRepository {
    var loggedIn = true
    var onboarding: DataResult<Boolean> = DataResult.Ok(true)
    var signIn: DataResult<Unit> = DataResult.Ok(Unit)
    var signUp: DataResult<Unit> = DataResult.Ok(Unit)
    var onboardingChecks = 0

    override suspend fun isLoggedIn() = loggedIn

    override suspend fun hasCompletedOnboarding(): DataResult<Boolean> {
        onboardingChecks++
        return onboarding
    }

    override suspend fun signUpWithEmail(email: String, password: String, dateOfBirth: String) = signUp
    override suspend fun signInWithEmail(email: String, password: String) = signIn
    override suspend fun signOut() = Unit
    override fun currentUserId(): String? = "user-1"
}
