package com.rakeshsamant.chatfriends.data.repository

import io.github.jan.supabase.functions.Functions
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal val RepoJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal suspend inline fun <T> dataResult(crossinline block: suspend () -> T): DataResult<T> =
    try {
        DataResult.Ok(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DataResult.Err(userMessageFor(e), e)
    }

/**
 * Server-defined, user-actionable errors (raised by migration 0008 and the edge functions) get
 * plain-language text. Anything else falls back to the raw message, as before.
 */
internal fun userMessageFor(e: Throwable): String {
    val raw = e.message ?: return UiStrings.get(R.string.unexpected_error)
    return when {
        "rate_limited" in raw -> UiStrings.get(R.string.err_rate_limited)
        "not_discoverable" in raw -> UiStrings.get(R.string.err_not_discoverable)
        "invalid_password" in raw -> UiStrings.get(R.string.err_invalid_password)
        "password_required" in raw -> UiStrings.get(R.string.err_password_required)
        "verification_unavailable" in raw -> UiStrings.get(R.string.err_verification_unavailable)
        "already_verified" in raw -> UiStrings.get(R.string.err_already_verified)
        "account_restricted" in raw || "user_banned" in raw || "is banned" in raw ->
            UiStrings.get(R.string.err_account_restricted)
        else -> raw
    }
}

/**
 * Invokes an edge function and parses the response body as a JSON object.
 * Throws on a non-2xx status (surfacing the function's `error` code) so callers can't mistake
 * a rejected request for success.
 */
internal suspend fun Functions.invokeJson(name: String, body: JsonObject = JsonObject(emptyMap())): JsonObject {
    val response = try {
        invoke(function = name, body = body)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        error(e.message ?: UiStrings.get(R.string.err_request_failed))
    }
    val text = response.bodyAsText()
    val obj = if (text.isBlank()) JsonObject(emptyMap()) else RepoJson.parseToJsonElement(text).jsonObject
    if (!response.status.isSuccess()) {
        val code = (obj["error"] as? JsonPrimitive)?.contentOrNull
        error(code ?: UiStrings.get(R.string.err_request_failed_status, response.status.value))
    }
    return obj
}
