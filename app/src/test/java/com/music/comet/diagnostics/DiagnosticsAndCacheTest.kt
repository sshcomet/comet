package com.music.comet.diagnostics

import com.music.comet.download.DownloadQueuePolicy
import com.music.comet.download.TrackOfflineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsAndCacheTest {

    @Test
    fun scrubSensitiveText_stripsTokensCookiesAndJwts() {
        val raw = """
            GET https://example.com/audio?sig=secret123&pot=tok999&lsig=abc
            Authorization: Bearer my-super-secret-token
            Cookie: SID=abc123; HSID=xyz789
            {"api_key":"sk-live-secret","token":"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"}
        """.trimIndent()

        val scrubbed = DiagnosticBundleExporter.scrubSensitiveText(raw)
        assertFalse(scrubbed.contains("secret123"))
        assertFalse(scrubbed.contains("tok999"))
        assertFalse(scrubbed.contains("my-super-secret-token"))
        assertFalse(scrubbed.contains("SID=abc123"))
        assertFalse(scrubbed.contains("sk-live-secret"))
        assertFalse(scrubbed.contains("dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"))
        assertTrue(scrubbed.contains("<redacted>"))
    }

    @Test
    fun resolveTrackStatus_distinguishesPartialVsFullCacheVsDownloaded() {
        assertEquals(
            TrackOfflineStatus.DOWNLOADED,
            DownloadQueuePolicy.resolveTrackStatus(isDownloaded = true, isDownloading = false, cachedBytes = 0, expectedBytes = 100),
        )
        assertEquals(
            TrackOfflineStatus.DOWNLOADING,
            DownloadQueuePolicy.resolveTrackStatus(isDownloaded = false, isDownloading = true, cachedBytes = 50, expectedBytes = 100),
        )
        assertEquals(
            TrackOfflineStatus.PARTIAL_CACHE,
            DownloadQueuePolicy.resolveTrackStatus(isDownloaded = false, isDownloading = false, cachedBytes = 50, expectedBytes = 100),
        )
        assertEquals(
            TrackOfflineStatus.FULL_CACHE,
            DownloadQueuePolicy.resolveTrackStatus(isDownloaded = false, isDownloading = false, cachedBytes = 100, expectedBytes = 100),
        )
        assertEquals(
            TrackOfflineStatus.NOT_SAVED,
            DownloadQueuePolicy.resolveTrackStatus(isDownloaded = false, isDownloading = false, cachedBytes = 0, expectedBytes = 100),
        )
    }

    @Test
    fun itemsToRequeueOnWifi_respectsPauseSettingAndNetworkType() {
        val dropped = listOf("a", "b", "a")
        assertEquals(
            listOf("a", "b"),
            DownloadQueuePolicy.itemsToRequeueOnWifi(false, true, true, dropped),
        )
        assertEquals(
            emptyList<String>(),
            DownloadQueuePolicy.itemsToRequeueOnWifi(true, true, true, dropped),
        )
        assertEquals(
            emptyList<String>(),
            DownloadQueuePolicy.itemsToRequeueOnWifi(false, false, true, dropped),
        )
        assertEquals(
            emptyList<String>(),
            DownloadQueuePolicy.itemsToRequeueOnWifi(false, true, false, dropped),
        )
    }
}
