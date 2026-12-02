package com.rakeshsamant.chatfriends.data.local.secure

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Authenticated encryption for small strings that are stored on disk (auth session, cached chat text).
 * Output is `v1:` + base64(iv || ciphertext || tag). [decrypt] returns null for anything it cannot
 * authenticate: tampered data, a different key, or legacy plaintext. Callers treat null as "not there".
 */
interface TextCipher {
    fun encrypt(plain: String): String
    fun decrypt(token: String): String?
}

/** AES-256-GCM. The key comes from [key]; on a device that is an Android Keystore key (see [KeystoreKeys]). */
class AesGcmTextCipher(private val key: () -> SecretKey) : TextCipher {

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // No IV is supplied: Keystore keys insist on generating it themselves (and that is what we want).
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(out)
    }

    override fun decrypt(token: String): String? {
        if (!token.startsWith(PREFIX)) return null
        return try {
            val raw = Base64.getDecoder().decode(token.removePrefix(PREFIX))
            if (raw.size < IV_BYTES + TAG_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BYTES * 8, raw, 0, IV_BYTES))
            String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
        } catch (e: Exception) {
            null   // bad tag, wrong key, malformed base64, invalidated Keystore key...
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFIX = "v1:"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
    }
}
