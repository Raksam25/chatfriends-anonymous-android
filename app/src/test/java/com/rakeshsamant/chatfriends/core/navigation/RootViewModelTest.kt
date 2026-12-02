package com.rakeshsamant.chatfriends.core.navigation

import com.rakeshsamant.chatfriends.FakeAuthRepository
import com.rakeshsamant.chatfriends.MainDispatcherRule
import com.rakeshsamant.chatfriends.data.repository.DataResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RootViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val auth = FakeAuthRepository()

    @Test fun `logged out goes to auth`() {
        auth.loggedIn = false
        assertEquals(RootState.LoggedOut, RootViewModel(auth).state.value)
    }

    @Test fun `signed in with a finished profile is ready`() {
        auth.onboarding = DataResult.Ok(true)
        assertEquals(RootState.Ready, RootViewModel(auth).state.value)
    }

    @Test fun `signed in without a profile needs onboarding`() {
        auth.onboarding = DataResult.Ok(false)
        assertEquals(RootState.NeedsOnboarding, RootViewModel(auth).state.value)
    }

    /** Regression: a failed lookup used to be treated as "completed", skipping onboarding and consent. */
    @Test fun `a failed onboarding lookup is an error, never ready`() {
        auth.onboarding = DataResult.Err("offline")
        assertEquals(RootState.Error, RootViewModel(auth).state.value)
    }

    @Test fun `retry recovers once the server answers`() {
        auth.onboarding = DataResult.Err("offline")
        val vm = RootViewModel(auth)
        assertEquals(RootState.Error, vm.state.value)

        auth.onboarding = DataResult.Ok(false)
        vm.retry()
        assertEquals(RootState.NeedsOnboarding, vm.state.value)
        assertEquals(2, auth.onboardingChecks)
    }
}
