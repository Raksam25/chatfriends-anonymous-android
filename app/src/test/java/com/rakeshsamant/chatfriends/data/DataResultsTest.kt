package com.rakeshsamant.chatfriends.data

import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.dataResult
import com.rakeshsamant.chatfriends.data.repository.userMessageFor
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DataResultsTest {
    /** Outside a device the lookup returns a stable placeholder per string id, so ids can be compared. */
    private fun text(id: Int) = UiStrings.get(id)

    @Test fun `rate limit errors become plain language`() {
        assertEquals(text(R.string.err_rate_limited), userMessageFor(IllegalStateException("rate_limited")))
    }

    @Test fun `rate limit text is recognised inside a longer server message`() {
        val msg = userMessageFor(RuntimeException("rate_limited\n\nURL: https://x.supabase.co/rest/v1/rpc/start_conversation"))
        assertEquals(text(R.string.err_rate_limited), msg)
        assertTrue("must not leak the backend URL", "supabase" !in msg)
    }

    @Test fun `not discoverable is plain language and does not reveal why`() {
        assertEquals(text(R.string.err_not_discoverable), userMessageFor(RuntimeException("not_discoverable")))
    }

    @Test fun `restricted accounts get a clear message, from the database or from sign-in`() {
        for (raw in listOf("account_restricted", "User is banned", "user_banned")) {
            assertEquals(raw, text(R.string.err_account_restricted), userMessageFor(RuntimeException(raw)))
        }
    }

    @Test fun `delete-account password errors are plain language`() {
        assertEquals(text(R.string.err_invalid_password), userMessageFor(RuntimeException("invalid_password")))
        assertEquals(text(R.string.err_password_required), userMessageFor(RuntimeException("password_required")))
    }

    @Test fun `age verification errors are plain language`() {
        assertEquals(text(R.string.err_verification_unavailable), userMessageFor(RuntimeException("verification_unavailable")))
        assertEquals(text(R.string.err_already_verified), userMessageFor(RuntimeException("already_verified")))
    }

    @Test fun `age verification response only exposes https urls`() {
        fun parse(json: String) = com.rakeshsamant.chatfriends.data.repository.parseAgeVerificationStart(
            kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject)
        assertEquals("https://v.example/x", parse("""{"status":"pending","url":"https://v.example/x"}""").url)
        assertEquals(null, parse("""{"status":"pending","url":"javascript:alert(1)"}""").url)
        assertEquals(null, parse("""{"status":"pending","url":"http://v.example/x"}""").url)
        assertEquals(null, parse("""{"status":"pending","url":null}""").url)
        assertEquals("pending", parse("""{}""").status)
    }

    @Test fun `unknown errors fall back to their message, or a default`() {
        assertEquals("boom", userMessageFor(RuntimeException("boom")))
        assertEquals(text(R.string.unexpected_error), userMessageFor(RuntimeException()))
    }

    @Test fun `dataResult wraps success and failure`() = runTest {
        assertEquals(DataResult.Ok(7), dataResult { 7 })
        val err = dataResult<Int> { error("nope") }
        assertTrue(err is DataResult.Err && err.message == "nope")
    }

    /** Swallowing cancellation breaks structured concurrency (a cancelled screen keeps working). */
    @Test fun `dataResult rethrows cancellation`() = runTest {
        try {
            dataResult<Unit> { throw CancellationException("cancelled") }
            fail("CancellationException must propagate")
        } catch (e: CancellationException) {
            assertEquals("cancelled", e.message)
        }
    }
}
