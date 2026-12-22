package com.music.comet.playlists

import com.music.comet.data.model.Song
import java.util.concurrent.TimeUnit

enum class SmartPlaylistKind {
    TOP_THIS_MONTH,
    FORGOTTEN_FAVORITES,
    ADDED_THIS_WEEK,
    DOWNLOADED_ONLY,
    NEVER_PLAYED,
}

data class SmartTrackRecord(
    val song: Song,
    val playCountThisMonth: Int = 0,
    val totalPlayCount: Int = 0,
    val lastPlayedMs: Long? = null,
    val addedAtMs: Long? = null,
    val isDownloaded: Boolean = false,
)

/**
 * Generates offline dynamic playlists from local stats & library metadata (zero server cost).
 */
object SmartPlaylistEngine {
    const val DEFAULT_LIMIT = 50
    private val ONE_WEEK_MS = TimeUnit.DAYS.toMillis(7)
    private val FORTY_FIVE_DAYS_MS = TimeUnit.DAYS.toMillis(45)

    fun build(
        kind: SmartPlaylistKind,
        records: List<SmartTrackRecord>,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = DEFAULT_LIMIT,
    ): List<Song> {
        val cleanLimit = limit.coerceAtLeast(1)
        val filtered = when (kind) {
            SmartPlaylistKind.TOP_THIS_MONTH ->
                records
                    .filter { it.playCountThisMonth > 0 }
                    .sortedWith(compareByDescending<SmartTrackRecord> { it.playCountThisMonth }.thenByDescending { it.lastPlayedMs ?: 0L })

            SmartPlaylistKind.FORGOTTEN_FAVORITES ->
                records
                    .filter {
                        val last = it.lastPlayedMs ?: return@filter false
                        it.totalPlayCount >= 5 && (nowMs - last) >= FORTY_FIVE_DAYS_MS
                    }
                    .sortedWith(compareByDescending<SmartTrackRecord> { it.totalPlayCount }.thenBy { it.lastPlayedMs ?: Long.MAX_VALUE })

            SmartPlaylistKind.ADDED_THIS_WEEK ->
                records
                    .filter {
                        val added = it.addedAtMs ?: return@filter false
                        (nowMs - added) in 0L..ONE_WEEK_MS
                    }
                    .sortedByDescending { it.addedAtMs ?: 0L }

            SmartPlaylistKind.DOWNLOADED_ONLY ->
                records
                    .filter { it.isDownloaded }
                    .sortedByDescending { it.addedAtMs ?: it.lastPlayedMs ?: 0L }

            SmartPlaylistKind.NEVER_PLAYED ->
                records
                    .filter { it.totalPlayCount == 0 && it.lastPlayedMs == null }
                    .sortedByDescending { it.addedAtMs ?: 0L }
        }
        return filtered.distinctBy { it.song.videoId }.take(cleanLimit).map { it.song }
    }
}
