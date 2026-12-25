package com.music.comet.playlists

import com.music.comet.data.model.Song
import com.music.comet.playback.CrossSourceFailover
import com.music.comet.playback.FailoverCandidate
import com.music.comet.playback.FailoverSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class CoreMusicFeaturesTest {

    private val now = 1_800_000_000_000L

    private fun song(id: String, title: String = "Title $id", artist: String = "Artist") =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null)

    @Test
    fun smartPlaylists_buildsEachDynamicKindAccurately() {
        val records = listOf(
            SmartTrackRecord(song("top1"), playCountThisMonth = 20, totalPlayCount = 25, lastPlayedMs = now - 1000),
            SmartTrackRecord(song("top2"), playCountThisMonth = 5, totalPlayCount = 8, lastPlayedMs = now - 5000),
            SmartTrackRecord(song("oldFav"), totalPlayCount = 12, lastPlayedMs = now - TimeUnit.DAYS.toMillis(60)),
            SmartTrackRecord(song("recent"), addedAtMs = now - TimeUnit.DAYS.toMillis(2), isDownloaded = true),
            SmartTrackRecord(song("never"), totalPlayCount = 0, lastPlayedMs = null, addedAtMs = now - 1000),
        )

        assertEquals(listOf("top1", "top2"), SmartPlaylistEngine.build(SmartPlaylistKind.TOP_THIS_MONTH, records, now).map { it.videoId })
        assertEquals(listOf("oldFav"), SmartPlaylistEngine.build(SmartPlaylistKind.FORGOTTEN_FAVORITES, records, now).map { it.videoId })
        assertEquals(listOf("never", "recent"), SmartPlaylistEngine.build(SmartPlaylistKind.ADDED_THIS_WEEK, records, now).map { it.videoId })
        assertEquals(listOf("recent"), SmartPlaylistEngine.build(SmartPlaylistKind.DOWNLOADED_ONLY, records, now).map { it.videoId })
        assertEquals(listOf("never", "recent"), SmartPlaylistEngine.build(SmartPlaylistKind.NEVER_PLAYED, records, now).map { it.videoId })
    }

    @Test
    fun crossSourceFailover_prefersLocalThenAddonAndSkipsFailed() {
        val addon = FailoverCandidate(song("addon1", "Midnight City", "M83"), FailoverSourceKind.ADDON, "HiFi Addon", 244)
        val local = FailoverCandidate(song("local1", "Midnight City (Official Audio)", "M83"), FailoverSourceKind.LOCAL_OR_CACHE, "Local", 243)
        val wrongDur = FailoverCandidate(song("wrong1", "Midnight City", "M83"), FailoverSourceKind.LOCAL_OR_CACHE, "Local", 90)

        val first = CrossSourceFailover.selectBestAlternative("Midnight City", "M83", 244, listOf(addon, wrongDur, local))
        assertEquals("local1", first?.song?.videoId)

        val second = CrossSourceFailover.selectBestAlternative(
            "Midnight City", "M83", 244, listOf(addon, local), failedSourceIds = setOf("local1"),
        )
        assertEquals("addon1", second?.song?.videoId)

        assertNull(
            CrossSourceFailover.selectBestAlternative(
                "Midnight City", "M83", 244, listOf(addon), failedSourceIds = setOf("addon1"),
            ),
        )
    }

    @Test
    fun fuzzyTrackFilter_matchesTyposAndMetadataFilters() {
        val meta = TrackMetadataNote(
            videoId = "s1",
            mood = "Chill",
            language = "English",
            bpm = 118,
            durationSeconds = 210,
            tags = listOf("night-drive", "synth"),
            note = "Best on headphones",
        )
        assertTrue(
            FuzzyTrackFilter.matches(
                title = "Resonance",
                artist = "HOME",
                album = "Odyssey",
                meta = meta,
                criteria = TrackFilterCriteria(
                    query = "rsnnc synth",
                    mood = "chill",
                    language = "english",
                    tag = "night-drive",
                    minBpm = 100,
                    maxBpm = 130,
                    minDurationSeconds = 180,
                    maxDurationSeconds = 240,
                ),
            ),
        )
        assertFalse(
            FuzzyTrackFilter.matches(
                title = "Resonance",
                artist = "HOME",
                album = "Odyssey",
                meta = meta,
                criteria = TrackFilterCriteria(minBpm = 140),
            ),
        )
    }
}
