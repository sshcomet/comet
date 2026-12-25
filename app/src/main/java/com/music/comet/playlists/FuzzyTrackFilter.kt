package com.music.comet.playlists

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class TrackMetadataNote(
    val videoId: String,
    val mood: String = "",
    val language: String = "",
    val bpm: Int? = null,
    val durationSeconds: Int? = null,
    val tags: List<String> = emptyList(),
    val note: String = "",
)

data class TrackFilterCriteria(
    val query: String = "",
    val mood: String? = null,
    val language: String? = null,
    val tag: String? = null,
    val minBpm: Int? = null,
    val maxBpm: Int? = null,
    val minDurationSeconds: Int? = null,
    val maxDurationSeconds: Int? = null,
)

/** Typo-tolerant fuzzy search + attribute filter across YouTube, local, and shared playlists. */
object FuzzyTrackFilter {
    fun matches(
        title: String,
        artist: String,
        album: String?,
        meta: TrackMetadataNote?,
        criteria: TrackFilterCriteria,
    ): Boolean {
        if (!criteria.mood.isNullOrBlank()) {
            if (!meta?.mood.equals(criteria.mood.trim(), ignoreCase = true)) return false
        }
        if (!criteria.language.isNullOrBlank()) {
            if (!meta?.language.equals(criteria.language.trim(), ignoreCase = true)) return false
        }
        if (!criteria.tag.isNullOrBlank()) {
            val wanted = criteria.tag.trim().lowercase()
            if (meta?.tags?.none { it.lowercase() == wanted } != false) return false
        }
        val bpm = meta?.bpm
        if (criteria.minBpm != null && (bpm == null || bpm < criteria.minBpm)) return false
        if (criteria.maxBpm != null && (bpm == null || bpm > criteria.maxBpm)) return false
        val dur = meta?.durationSeconds
        if (criteria.minDurationSeconds != null && (dur == null || dur < criteria.minDurationSeconds)) return false
        if (criteria.maxDurationSeconds != null && (dur == null || dur > criteria.maxDurationSeconds)) return false

        val q = criteria.query.trim().lowercase()
        if (q.isEmpty()) return true
        val haystack = buildString {
            append(title.lowercase()).append(' ')
            append(artist.lowercase()).append(' ')
            if (!album.isNullOrBlank()) append(album.lowercase()).append(' ')
            if (meta != null) {
                if (meta.mood.isNotBlank()) append(meta.mood.lowercase()).append(' ')
                if (meta.language.isNotBlank()) append(meta.language.lowercase()).append(' ')
                if (meta.note.isNotBlank()) append(meta.note.lowercase()).append(' ')
                meta.tags.forEach { append(it.lowercase()).append(' ') }
            }
        }
        return q.split(Regex("\\s+")).all { token ->
            haystack.contains(token) || isSubsequence(token, haystack)
        }
    }

    internal fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length <= 2) return haystack.contains(needle)
        var i = 0
        for (ch in haystack) {
            if (ch == needle[i]) {
                i++
                if (i == needle.length) return true
            }
        }
        return false
    }
}

/** Local SharedPreferences JSON store for per-track custom tags, mood, language, and notes. */
class TrackTagsStore(private val prefs: SharedPreferences? = null) {
    private val _notes = MutableStateFlow<Map<String, TrackMetadataNote>>(emptyMap())
    val notes: StateFlow<Map<String, TrackMetadataNote>> = _notes.asStateFlow()

    init {
        load()
    }

    fun get(videoId: String): TrackMetadataNote? = _notes.value[videoId]

    fun upsert(entry: TrackMetadataNote) {
        val clean = entry.copy(
            mood = entry.mood.trim().take(40),
            language = entry.language.trim().take(40),
            tags = entry.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().take(12),
            note = entry.note.trim().take(300),
        )
        val updated = _notes.value.toMutableMap().apply { put(clean.videoId, clean) }
        _notes.value = updated
        persist(updated)
    }

    fun remove(videoId: String) {
        val updated = _notes.value - videoId
        _notes.value = updated
        persist(updated)
    }

    private fun load() {
        val raw = prefs?.getString(KEY_NOTES, null) ?: return
        runCatching {
            val root = JSONObject(raw)
            val map = mutableMapOf<String, TrackMetadataNote>()
            root.keys().forEach { videoId ->
                val obj = root.optJSONObject(videoId) ?: return@forEach
                val tagsJson = obj.optJSONArray("tags") ?: JSONArray()
                val tags = buildList {
                    for (i in 0 until tagsJson.length()) {
                        val t = tagsJson.optString(i).trim()
                        if (t.isNotEmpty()) add(t)
                    }
                }
                map[videoId] = TrackMetadataNote(
                    videoId = videoId,
                    mood = obj.optString("mood"),
                    language = obj.optString("language"),
                    bpm = if (obj.has("bpm") && !obj.isNull("bpm")) obj.optInt("bpm") else null,
                    durationSeconds = if (obj.has("dur") && !obj.isNull("dur")) obj.optInt("dur") else null,
                    tags = tags,
                    note = obj.optString("note"),
                )
            }
            _notes.value = map
        }
    }

    private fun persist(map: Map<String, TrackMetadataNote>) {
        val p = prefs ?: return
        val root = JSONObject()
        map.forEach { (videoId, entry) ->
            val tagsArr = JSONArray()
            entry.tags.forEach { tagsArr.put(it) }
            root.put(
                videoId,
                JSONObject().apply {
                    put("mood", entry.mood)
                    put("language", entry.language)
                    put("bpm", entry.bpm ?: JSONObject.NULL)
                    put("dur", entry.durationSeconds ?: JSONObject.NULL)
                    put("tags", tagsArr)
                    put("note", entry.note)
                },
            )
        }
        p.edit().putString(KEY_NOTES, root.toString()).apply()
    }

    companion object {
        private const val PREF_NAME = "comet_track_tags"
        private const val KEY_NOTES = "notes_json"

        @Volatile
        private var instance: TrackTagsStore? = null

        fun get(context: Context): TrackTagsStore =
            instance ?: synchronized(this) {
                instance ?: TrackTagsStore(
                    context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }
    }
}
