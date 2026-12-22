package com.music.comet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackUpgradesTest {

    @Test
    fun sleepTimer_smoothFadeVolumeRampsDownSmoothly() {
        assertEquals(1f, SleepTimer.calculateSmoothFadeVolume(60_000L, 30_000L, true), 0.001f)
        assertEquals(0.25f, SleepTimer.calculateSmoothFadeVolume(15_000L, 30_000L, true), 0.001f)
        assertEquals(0f, SleepTimer.calculateSmoothFadeVolume(0L, 30_000L, true), 0.001f)
        assertEquals(1f, SleepTimer.calculateSmoothFadeVolume(5_000L, 30_000L, false), 0.001f)
    }

    @Test
    fun abLoop_enforcesMinLengthAndSeeksBackToA() {
        AbLoopController.clear()
        assertFalse(AbLoopController.setPointB(5_000L))
        AbLoopController.setPointA(10_000L)
        assertFalse(AbLoopController.setPointB(10_500L))
        assertTrue(AbLoopController.setPointB(20_000L))
        assertNull(AbLoopController.seekTargetForPosition(15_000L))
        assertEquals(10_000L, AbLoopController.seekTargetForPosition(20_000L))
        assertEquals(10_000L, AbLoopController.seekTargetForPosition(22_000L))
        // Moving A past B clears B safely.
        AbLoopController.setPointA(25_000L)
        assertNull(AbLoopController.state.value.pointBMs)
        AbLoopController.clear()
    }

    @Test
    fun contextualEq_resolvesPlaylistThenSpecificDeviceThenKind() {
        val profiles = ContextualEqProfiles(prefs = null)
        profiles.setDevicePreset(ContextualEqProfiles.keyForDevice(AudioRouting.Kind.BLUETOOTH), EqualizerPreset.BASS_BOOST)
        profiles.setDevicePreset(
            ContextualEqProfiles.keyForDevice(AudioRouting.Kind.BLUETOOTH, AudioRouting.Form.CAR),
            EqualizerPreset.LOUDNESS,
        )
        profiles.setDevicePreset(ContextualEqProfiles.keyForDevice(AudioRouting.Kind.USB), EqualizerPreset.FLAT)
        profiles.setPlaylistPreset("pl_podcast", EqualizerPreset.SPOKEN_WORD)

        assertEquals(
            EqualizerPreset.SPOKEN_WORD,
            profiles.resolve("pl_podcast", AudioRouting.Kind.BLUETOOTH, AudioRouting.Form.CAR),
        )
        assertEquals(
            EqualizerPreset.LOUDNESS,
            profiles.resolve("pl_music", AudioRouting.Kind.BLUETOOTH, AudioRouting.Form.CAR),
        )
        assertEquals(
            EqualizerPreset.BASS_BOOST,
            profiles.resolve(null, AudioRouting.Kind.BLUETOOTH, AudioRouting.Form.HEADPHONES),
        )
        assertEquals(
            EqualizerPreset.FLAT,
            profiles.resolve(null, AudioRouting.Kind.USB),
        )
        assertNull(profiles.resolve(null, AudioRouting.Kind.HDMI))
    }
}
