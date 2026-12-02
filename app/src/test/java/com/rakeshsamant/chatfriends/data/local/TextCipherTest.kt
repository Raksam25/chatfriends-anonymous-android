package com.rakeshsamant.chatfriends.data.local

import com.rakeshsamant.chatfriends.data.local.secure.AesGcmTextCipher
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageStatus
import com.rakeshsamant.chatfriends.domain.model.MessageType
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextCipherTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val key = newKey()
    private val cipher = AesGcmTextCipher { key }

    @Test fun `round trips text including unicode and empty`() {
        for (s in listOf("hello", "héllo 👋 日本語", "", "x".repeat(10_000))) {
            assertEquals(s, cipher.decrypt(cipher.encrypt(s)))
        }
    }

    @Test fun `ciphertext does not contain the plaintext and differs every time`() {
        val a = cipher.encrypt("secret message")
        val b = cipher.encrypt("secret message")
        assertTrue(a.startsWith("v1:"))
        assertTrue("secret" !in a)
        assertNotEquals("fresh IV per message", a, b)
    }

    @Test fun `tampering is detected`() {
        val token = cipher.encrypt("pay me")
        val flipped = token.dropLast(6) + (if (token[token.length - 6] == 'A') "B" else "A") + token.takeLast(5)
        assertNull(cipher.decrypt(flipped))
        assertNull(cipher.decrypt(token.dropLast(4)))
    }

    @Test fun `a different key cannot read it`() {
        val other = AesGcmTextCipher { newKey() }
        assertNull(other.decrypt(cipher.encrypt("private")))
    }

    @Test fun `legacy plaintext and garbage are treated as unreadable, not as text`() {
        for (s in listOf("hello", "v1:", "v1:!!!notbase64", "v1:AAAA", "")) assertNull(s, cipher.decrypt(s))
    }

    @Test fun `cached message rows are stored encrypted and read back`() {
        val msg = Message("1", "c1", "u1", MessageType.TEXT, "meet at 8", "2026-01-01T00:00:00Z", MessageStatus.SENT)
        val row = msg.toEntity(cipher)
        assertTrue("meet" !in row.content)
        assertEquals(msg, row.toDomain(cipher))
    }

    @Test fun `a row that cannot be decrypted is skipped instead of crashing or leaking`() {
        val legacy = MessageEntity("1", "c1", "u1", "TEXT", "plain old text", "2026-01-01T00:00:00Z", "SENT")
        assertNull(legacy.toDomain(cipher))
        val foreign = Message("2", "c1", "u1", MessageType.TEXT, "x", "t", MessageStatus.SENT).toEntity(AesGcmTextCipher { newKey() })
        assertNull(foreign.toDomain(cipher))
    }
}
