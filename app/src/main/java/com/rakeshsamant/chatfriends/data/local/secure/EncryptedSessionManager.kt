package com.rakeshsamant.chatfriends.data.local.secure

import android.content.Context
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.serialization.json.Json

/**
 * Stores the Supabase session (access + refresh token) encrypted with a Keystore-held key instead of
 * the library default, which writes it to SharedPreferences as plain JSON.
 *
 * Fails safe: if the stored blob cannot be decrypted (key lost after a restore or a lock-screen
 * change, corruption, tampering) the user is simply signed out. It never falls back to plaintext.
 */
class EncryptedSessionManager(
    context: Context,
    private val cipher: TextCipher,
) : SessionManager {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun saveSession(session: UserSession) {
        val token = cipher.encrypt(json.encodeToString(UserSession.serializer(), session))
        prefs.edit().putString(KEY, token).apply()
    }

    /** The library's contract: throw when there is no usable session (its loadSessionOrNull() catches this). */
    override suspend fun loadSession(): UserSession {
        val token = prefs.getString(KEY, null) ?: error("no stored session")
        val session = cipher.decrypt(token)
            ?.let { runCatching { json.decodeFromString(UserSession.serializer(), it) }.getOrNull() }
        if (session == null) {
            prefs.edit().remove(KEY).apply()   // unreadable: drop it, the user signs in again
            error("stored session is unreadable")
        }
        return session
    }

    override suspend fun deleteSession() {
        prefs.edit().remove(KEY).apply()
    }

    private companion object {
        const val FILE = "cf_secure_session"
        const val KEY = "session"
    }
}
