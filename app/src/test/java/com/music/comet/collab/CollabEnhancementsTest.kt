package com.music.comet.collab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollabEnhancementsTest {

    @Test
    fun toggleUpvote_addsAndRemovesOnlyCallerUid() {
        val afterAdd = CollabVotingLogic.toggleUpvote(listOf("u1"), "u2")
        assertEquals(listOf("u1", "u2"), afterAdd)

        val afterRemove = CollabVotingLogic.toggleUpvote(afterAdd, "u2")
        assertEquals(listOf("u1"), afterRemove)
    }

    @Test
    fun isInviteUsable_checksActiveSingleUseAndExpiry() {
        val now = 1_000_000L
        assertTrue(CollabVotingLogic.isInviteUsable(active = true, singleUse = false, usedByUid = null, expiresAtMs = now + 5000, nowMs = now))
        assertFalse(CollabVotingLogic.isInviteUsable(active = false, singleUse = false, usedByUid = null, expiresAtMs = now + 5000, nowMs = now))
        assertFalse(CollabVotingLogic.isInviteUsable(active = true, singleUse = true, usedByUid = "u9", expiresAtMs = now + 5000, nowMs = now))
        assertFalse(CollabVotingLogic.isInviteUsable(active = true, singleUse = false, usedByUid = null, expiresAtMs = now - 1, nowMs = now))
    }

    @Test
    fun formatActivitySummary_buildsReadableEntries() {
        assertEquals("Alex added Starlight", CollabVotingLogic.formatActivitySummary("Alex", "added_song", "Starlight"))
        assertEquals("Alex joined", CollabVotingLogic.formatActivitySummary("Alex", "joined"))
        assertEquals("Someone revoked the invite link", CollabVotingLogic.formatActivitySummary("  ", "revoked_invite"))
    }

    @Test
    fun dragReorder_computesClampedDropIndex() {
        assertEquals(3, CollabDragReorderLogic.computeDropIndex(fromIndex = 1, dragOffsetPx = 140f, rowHeightPx = 70f, itemCount = 5))
        assertEquals(0, CollabDragReorderLogic.computeDropIndex(fromIndex = 1, dragOffsetPx = -500f, rowHeightPx = 70f, itemCount = 5))
        assertEquals(4, CollabDragReorderLogic.computeDropIndex(fromIndex = 2, dragOffsetPx = 500f, rowHeightPx = 70f, itemCount = 5))
    }
}
