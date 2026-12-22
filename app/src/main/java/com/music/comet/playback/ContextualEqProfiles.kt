package com.music.comet.playback

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Stores per-output-device (e.g., Bluetooth car, wired headphones, USB DAC) and per-playlist
 * equalizer preset overrides.
 *
 * Resolution priority:
 * 1. Explicit playlist preset
 * 2. Specific output device profile (`kind:form` or `deviceName`)
 * 3. General output kind (`WIRED`, `USB`, `BLUETOOTH`, `PHONE`, ...)
 * 4. Fallback preset (or null to leave current EQ untouched)
 */
class ContextualEqProfiles(private val prefs: SharedPreferences? = null) {
    private val devicePresets = mutableMapOf<String, EqualizerPreset>()
    private val playlistPresets = mutableMapOf<String, EqualizerPreset>()

    init {
        load()
    }

    fun setDevicePreset(deviceKey: String, preset: EqualizerPreset?) {
        val key = deviceKey.trim().lowercase()
        if (key.isEmpty()) return
        if (preset == null) devicePresets.remove(key) else devicePresets[key] = preset
        persist()
    }

    fun setPlaylistPreset(playlistId: String, preset: EqualizerPreset?) {
        val key = playlistId.trim()
        if (key.isEmpty()) return
        if (preset == null) playlistPresets.remove(key) else playlistPresets[key] = preset
        persist()
    }

    fun resolve(
        playlistId: String?,
        outputKind: AudioRouting.Kind?,
        bluetoothForm: AudioRouting.Form? = null,
        deviceName: String? = null,
    ): EqualizerPreset? {
        if (!playlistId.isNullOrBlank()) {
            playlistPresets[playlistId.trim()]?.let { return it }
        }
        val specificKeys = buildList {
            if (!deviceName.isNullOrBlank()) add("name:${deviceName.trim().lowercase()}")
            if (outputKind != null && bluetoothForm != null && bluetoothForm != AudioRouting.Form.UNKNOWN) {
                add("${outputKind.name.lowercase()}:${bluetoothForm.name.lowercase()}")
            }
            if (outputKind != null) add(outputKind.name.lowercase())
        }
        return specificKeys.firstNotNullOfOrNull { devicePresets[it] }
    }

    private fun load() {
        val raw = prefs?.getString(KEY_JSON, null) ?: return
        runCatching {
            val root = JSONObject(raw)
            root.optJSONObject("devices")?.let { d ->
                d.keys().forEach { k ->
                    runCatching { EqualizerPreset.valueOf(d.getString(k)) }.getOrNull()?.let {
                        devicePresets[k] = it
                    }
                }
            }
            root.optJSONObject("playlists")?.let { p ->
                p.keys().forEach { k ->
                    runCatching { EqualizerPreset.valueOf(p.getString(k)) }.getOrNull()?.let {
                        playlistPresets[k] = it
                    }
                }
            }
        }
    }

    private fun persist() {
        val p = prefs ?: return
        val root = JSONObject().apply {
            put("devices", JSONObject().apply { devicePresets.forEach { (k, v) -> put(k, v.name) } })
            put("playlists", JSONObject().apply { playlistPresets.forEach { (k, v) -> put(k, v.name) } })
        }
        p.edit().putString(KEY_JSON, root.toString()).apply()
    }

    companion object {
        private const val PREF_NAME = "comet_contextual_eq"
        private const val KEY_JSON = "profiles_json"

        fun keyForDevice(kind: AudioRouting.Kind, form: AudioRouting.Form = AudioRouting.Form.UNKNOWN): String =
            if (form != AudioRouting.Form.UNKNOWN) "${kind.name.lowercase()}:${form.name.lowercase()}"
            else kind.name.lowercase()

        fun create(context: Context): ContextualEqProfiles =
            ContextualEqProfiles(
                context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE),
            )
    }
}
