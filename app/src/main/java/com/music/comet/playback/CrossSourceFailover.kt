package com.music.comet.playback

import com.music.comet.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

enum class FailoverSourceKind {
    LOCAL_OR_CACHE,
    ADDON,
    YOUTUBE,
}

data class FailoverCandidate(
    val song: Song,
    val sourceKind: FailoverSourceKind,
    val sourceLabel: String,
    val durationSeconds: Int? = null,
)

data class FailoverNotice(
    val videoId: String,
    val sourceLabel: String,
    val sourceKind: FailoverSourceKind,
    val reason: String,
)

/**
 * Deterministic cross-source track failover picker.
 * When a stream fails or is region-locked, tries local/cached copies first, then enabled addons,
 * never selecting a source already tried for this playback.
 */
object CrossSourceFailover {
    private const val MAX_DURATION_DELTA_SECONDS = 8

    private val _lastNotice = MutableStateFlow<FailoverNotice?>(null)
    val lastNotice: StateFlow<FailoverNotice?> = _lastNotice.asStateFlow()

    fun clearNotice() {
        _lastNotice.value = null
    }

    fun recordNotice(videoId: String, sourceLabel: String, sourceKind: FailoverSourceKind, reason: String) {
        _lastNotice.value = FailoverNotice(videoId, sourceLabel, sourceKind, reason)
    }

    fun selectBestAlternative(
        targetTitle: String,
        targetArtist: String,
        targetDurationSeconds: Int?,
        candidates: List<FailoverCandidate>,
        failedSourceIds: Set<String> = emptySet(),
    ): FailoverCandidate? {
        val normTitle = normalize(targetTitle)
        val normArtist = normalize(targetArtist)
        if (normTitle.isEmpty()) return null

        val priority = mapOf(
            FailoverSourceKind.LOCAL_OR_CACHE to 0,
            FailoverSourceKind.ADDON to 1,
            FailoverSourceKind.YOUTUBE to 2,
        )

        return candidates
            .asSequence()
            .filter { it.song.videoId !in failedSourceIds }
            .filter { candidate ->
                val cTitle = normalize(candidate.song.title)
                val cArtist = normalize(candidate.song.artist)
                val titleMatches = cTitle == normTitle || cTitle.contains(normTitle) || normTitle.contains(cTitle)
                val artistMatches = normArtist.isEmpty() || cArtist.isEmpty() ||
                    cArtist == normArtist || cArtist.contains(normArtist) || normArtist.contains(cArtist)
                val durationMatches = targetDurationSeconds == null || candidate.durationSeconds == null ||
                    abs(targetDurationSeconds - candidate.durationSeconds) <= MAX_DURATION_DELTA_SECONDS
                titleMatches && artistMatches && durationMatches
            }
            .sortedWith(
                compareBy<FailoverCandidate>(
                    { priority[it.sourceKind] ?: 9 },
                    { if (normalize(it.song.title) == normTitle) 0 else 1 },
                    { if (normalize(it.song.artist) == normArtist) 0 else 1 },
                    {
                        if (targetDurationSeconds != null && it.durationSeconds != null) {
                            abs(targetDurationSeconds - it.durationSeconds)
                        } else {
                            MAX_DURATION_DELTA_SECONDS
                        }
                    },
                ),
            )
            .firstOrNull()
    }

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("""\([^)]*(?:official|audio|video|lyrics|remaster)[^)]*\)"""), " ")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
}
