package com.rakeshsamant.chatfriends.ui

import com.rakeshsamant.chatfriends.FakeAuthRepository
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.feature.auth.AuthScreen
import com.rakeshsamant.chatfriends.feature.auth.AuthViewModel
import com.rakeshsamant.chatfriends.feature.chat.ChatDetailScreen
import com.rakeshsamant.chatfriends.feature.chat.ChatDetailViewModel
import com.rakeshsamant.chatfriends.feature.profile.ProfileScreen
import com.rakeshsamant.chatfriends.feature.profile.ProfileViewModel
import com.rakeshsamant.chatfriends.feature.safety.BlockedUsersScreen
import com.rakeshsamant.chatfriends.feature.safety.BlockedUsersViewModel
import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.ChatType
import com.rakeshsamant.chatfriends.domain.model.DiscoveryType
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Real Compose UI tests, run on the JVM with Robolectric (no emulator needed). They exercise the
 * actual screens, so they catch broken resource strings, missing format arguments and wiring slips.
 * They do not replace testing the release build on physical devices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ScreenTests {
    @get:Rule(order = 0) val strings = RealStringsRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    // ---- sign in / sign up -------------------------------------------------------------------

    @Test fun `sign in with empty fields shows the validation message`() {
        val auth = FakeAuthRepository()
        compose.setContent { AuthScreen(onAuthenticated = {}, viewModel = AuthViewModel(auth)) }

        compose.onNodeWithText(str(R.string.email)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.password)).assertIsDisplayed()
        compose.onAllNodesWithTextCompat(str(R.string.sign_in)).onLast().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.err_invalid_credentials_input)).assertIsDisplayed()
    }

    @Test fun `sign up shows the date of birth picker and the 18 plus notice`() {
        compose.setContent { AuthScreen(onAuthenticated = {}, viewModel = AuthViewModel(FakeAuthRepository())) }
        compose.onNodeWithText(str(R.string.sign_up)).performClick()
        compose.onNodeWithText(str(R.string.select_date_of_birth)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.age_gate_title)).performScrollTo().assertIsDisplayed()
    }

    // ---- blocked users -------------------------------------------------------------------------

    @Test fun `blocked users list, unblock confirmation text and unblock action`() {
        val safety = FakeSafetyRepository(listOf(BlockedUser("u1", "Fox", "2026-03-04T10:00:00Z")))
        compose.setContent { BlockedUsersScreen(onBack = {}, viewModel = BlockedUsersViewModel(safety)) }

        compose.onNodeWithText("Fox").assertIsDisplayed()
        compose.onNodeWithText("Blocked 2026-03-04").assertIsDisplayed()   // literal: proves the format argument is filled

        compose.onNodeWithText(str(R.string.unblock)).performClick()
        compose.onNodeWithText("Unblock Fox?").assertIsDisplayed()

        compose.onAllNodesWithTextCompat(str(R.string.unblock)).onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("u1"), safety.unblocked)
        compose.onNodeWithText(str(R.string.no_blocked_users)).assertIsDisplayed()
    }

    // ---- delete account (re-authentication) ----------------------------------------------------

    @Test fun `delete account needs the password before the button works`() {
        val repo = FakeProfileRepository()
        compose.setContent {
            ProfileScreen(onOpenBlockedUsers = {}, onSignedOut = {}, viewModel = ProfileViewModel(repo, FakeAuthRepository()))
        }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.delete_account)).performScrollTo().performClick()

        compose.onNodeWithText(str(R.string.enter_your_password_to_confirm)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.delete)).assertIsNotEnabled()

        compose.onNodeWithText(str(R.string.enter_your_password_to_confirm)).performTextInput("hunter2-pw")
        compose.onNodeWithText(str(R.string.delete)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf("hunter2-pw"), repo.deletePasswords)
    }

    @Test fun `a wrong password is explained in plain language`() {
        val repo = FakeProfileRepository(deleteResult = com.rakeshsamant.chatfriends.data.repository.DataResult.Err(
            com.rakeshsamant.chatfriends.data.repository.userMessageFor(RuntimeException("invalid_password"))))
        compose.setContent {
            ProfileScreen(onOpenBlockedUsers = {}, onSignedOut = {}, viewModel = ProfileViewModel(repo, FakeAuthRepository()))
        }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.delete_account)).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.enter_your_password_to_confirm)).performTextInput("nope-nope")
        compose.onNodeWithText(str(R.string.delete)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.err_invalid_password)).performScrollTo().assertIsDisplayed()
    }

    @Test fun `cancelling the delete dialog sends nothing`() {
        val repo = FakeProfileRepository()
        compose.setContent {
            ProfileScreen(onOpenBlockedUsers = {}, onSignedOut = {}, viewModel = ProfileViewModel(repo, FakeAuthRepository()))
        }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.delete_account)).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.cancel)).performClick()
        compose.onNodeWithText(str(R.string.enter_your_password_to_confirm)).assertDoesNotExist()
        assertTrue(repo.deletePasswords.isEmpty())
    }

    // ---- chat ---------------------------------------------------------------------------------------

    private fun chatViewModel(chat: FakeChatRepository) = ChatDetailViewModel(
        SavedStateHandle(mapOf("chatId" to "c1")), chat, FakeConnectionRepository(), FakeSafetyRepository(), FakeAuthRepository(),
    )

    @Test fun `chat has no attach or voice buttons and sends plain text`() {
        val chat = FakeChatRepository(listOf(ChatRoom("c1", ChatType.TEMPORARY, DiscoveryType.NEARBY, "Fox", "u2")))
        compose.setContent { ChatDetailScreen(chatId = "c1", onBack = {}, onViewProfile = {}, viewModel = chatViewModel(chat)) }
        compose.waitForIdle()

        compose.onNodeWithText("Fox").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.say_hi)).assertIsDisplayed()
        compose.onNodeWithContentDescription("Attach image").assertDoesNotExist()
        compose.onNodeWithContentDescription("Voice message").assertDoesNotExist()

        compose.onNodeWithContentDescription(str(R.string.send)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.message)).performTextInput("hello there")
        compose.onNodeWithContentDescription(str(R.string.send)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf("hello there"), chat.sent)
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCompat(text: String) =
    onAllNodes(androidx.compose.ui.test.hasText(text))
