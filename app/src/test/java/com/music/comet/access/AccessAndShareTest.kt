package com.music.comet.access

import com.google.firebase.Timestamp
import com.music.comet.share.ShareCardKind
import com.music.comet.share.ShareCardPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.concurrent.TimeUnit

class AccessAndShareTest {

    private val now = 1_800_000_000_000L

    @Test
    fun renewalQueue_includesOnlyNewRequestsNeedingAttentionNewestFirst() {
        val users = listOf(
            UserAccess(
                userId = "olderReq",
                email = "a@example.com",
                accessStatus = AccessStatus.APPROVED.wireValue,
                accessGrantedAt = Timestamp(Date(now - TimeUnit.DAYS.toMillis(20))),
                accessExpiresAt = Timestamp(Date(now + TimeUnit.DAYS.toMillis(2))),
                accessRequestedAt = Timestamp(Date(now - TimeUnit.HOURS.toMillis(5))),
            ),
            UserAccess(
                userId = "newerReq",
                email = "b@example.com",
                accessStatus = AccessStatus.APPROVED.wireValue,
                accessGrantedAt = Timestamp(Date(now - TimeUnit.DAYS.toMillis(30))),
                accessExpiresAt = Timestamp(Date(now - TimeUnit.HOURS.toMillis(1))),
                accessRequestedAt = Timestamp(Date(now - TimeUnit.HOURS.toMillis(1))),
            ),
            // Old request made BEFORE current grant should not re-appear
            UserAccess(
                userId = "alreadyHandled",
                email = "c@example.com",
                accessStatus = AccessStatus.APPROVED.wireValue,
                accessGrantedAt = Timestamp(Date(now - TimeUnit.HOURS.toMillis(2))),
                accessExpiresAt = Timestamp(Date(now + TimeUnit.DAYS.toMillis(5))),
                accessRequestedAt = Timestamp(Date(now - TimeUnit.DAYS.toMillis(3))),
            ),
        )
        val filtered = RenewalQueueLogic.filterPendingRenewals(users, now)
        assertEquals(listOf("newerReq", "olderReq"), filtered.map { it.userId })
    }

    @Test
    fun shareCardPayload_formatsCaptionWithInviteCodeAndLink() {
        val payload = ShareCardPayload(
            kind = ShareCardKind.COLLAB_PLAYLIST,
            title = "Road Trip",
            subtitle = "3 members",
            deepLink = "comet://playlist/ABCD2345",
            inviteCode = "ABCD2345",
        )
        val caption = payload.caption()
        assertTrue(caption.contains("Road Trip"))
        assertTrue(caption.contains("CODE".lowercase(), ignoreCase = true))
        assertTrue(caption.contains("ABCD2345"))
        assertTrue(caption.contains("comet://playlist/ABCD2345"))
    }
}
