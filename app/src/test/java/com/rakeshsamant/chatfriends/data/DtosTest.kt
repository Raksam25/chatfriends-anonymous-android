package com.rakeshsamant.chatfriends.data

import com.rakeshsamant.chatfriends.data.remote.dto.BlockedUserDto
import com.rakeshsamant.chatfriends.data.remote.dto.DiscoveryCardDto
import com.rakeshsamant.chatfriends.data.remote.dto.toDomain
import com.rakeshsamant.chatfriends.data.repository.RepoJson
import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DtosTest {
    /** Since migration 0008 the server always sends photo_url = null for discovery rows. */
    @Test fun `discovery rows decode with a null photo`() {
        val json = """[{"user_id":"u1","temporary_alias":"BraveOtter42","distance_band":"within 1 km",
            "shared_interests":["hiking"],"intents":["FRIENDSHIP"],"photo_url":null}]"""
        val card = RepoJson.decodeFromString<List<DiscoveryCardDto>>(json).single().toDomain()
        assertEquals("BraveOtter42", card.temporaryAlias)
        assertEquals("within 1 km", card.distanceBand)
        assertNull(card.photoUrl)
    }

    @Test fun `discovery rows tolerate extra and missing fields`() {
        val json = """[{"user_id":"u1","temporary_alias":"A","new_server_field":123}]"""
        val card = RepoJson.decodeFromString<List<DiscoveryCardDto>>(json).single().toDomain()
        assertEquals("", card.distanceBand)
        assertNull(card.photoUrl)
    }

    @Test fun `blocked users decode from list_blocked_users`() {
        val json = """[{"user_id":"u9","alias":"CalmFox17","blocked_at":"2026-11-29T10:00:00+00:00"}]"""
        val user = RepoJson.decodeFromString<List<BlockedUserDto>>(json).single().toDomain()
        assertEquals(BlockedUser("u9", "CalmFox17", "2026-11-29T10:00:00+00:00"), user)
    }
}
