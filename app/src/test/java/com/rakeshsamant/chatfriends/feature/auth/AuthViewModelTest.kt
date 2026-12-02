package com.rakeshsamant.chatfriends.feature.auth

import com.rakeshsamant.chatfriends.FakeAuthRepository
import com.rakeshsamant.chatfriends.MainDispatcherRule
import com.rakeshsamant.chatfriends.data.repository.DataResult
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AuthViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val vm = AuthViewModel(auth)

    private fun fill(signUp: Boolean, dob: LocalDate? = null) {
        vm.setSignUp(signUp)
        vm.onEmailChange("person@example.com")
        vm.onPasswordChange("correct-horse")
        dob?.let(vm::onDateOfBirthChange)
    }

    @Test fun `sign in with a finished profile skips onboarding`() {
        auth.onboarding = DataResult.Ok(true)
        fill(signUp = false)
        vm.submit()
        assertEquals(false, vm.state.value.authenticated) // authenticated = needsOnboarding
    }

    @Test fun `sign in without a profile goes to onboarding`() {
        auth.onboarding = DataResult.Ok(false)
        fill(signUp = false)
        vm.submit()
        assertEquals(true, vm.state.value.authenticated)
    }

    /** Regression: previously a network error here silently routed the user into the app. */
    @Test fun `sign in does not proceed when onboarding cannot be confirmed`() {
        auth.onboarding = DataResult.Err("offline")
        fill(signUp = false)
        vm.submit()
        val s = vm.state.value
        assertNull(s.authenticated)
        assertNotNull(s.error)
        assertFalse(s.loading)
    }

    @Test fun `sign up always needs onboarding and never asks the server`() {
        fill(signUp = true, dob = LocalDate.now().minusYears(30))
        vm.submit()
        assertEquals(true, vm.state.value.authenticated)
        assertEquals(0, auth.onboardingChecks)
    }

    @Test fun `under 18 is stopped before any request`() {
        fill(signUp = true, dob = LocalDate.now().minusYears(17))
        vm.submit()
        assertTrue(vm.state.value.ageGateFailed)
        assertNull(vm.state.value.authenticated)
    }

    @Test fun `short password is rejected locally`() {
        vm.setSignUp(false)
        vm.onEmailChange("person@example.com")
        vm.onPasswordChange("short")
        vm.submit()
        assertNotNull(vm.state.value.error)
        assertNull(vm.state.value.authenticated)
    }

    @Test fun `server rejection of the credentials is shown`() {
        auth.signIn = DataResult.Err("Invalid login credentials")
        fill(signUp = false)
        vm.submit()
        assertEquals("Invalid login credentials", vm.state.value.error)
    }
}
