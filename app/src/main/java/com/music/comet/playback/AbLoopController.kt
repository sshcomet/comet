package com.music.comet.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AbLoopState(
    val pointAMs: Long? = null,
    val pointBMs: Long? = null,
) {
    val isActive: Boolean
        get() = pointAMs != null && pointBMs != null && pointBMs > pointAMs
}

/**
 * Practice/study A-B loop state machine.
 * Call [seekTargetForPosition] from playback ticks; returns point A when playback reaches B.
 */
object AbLoopController {
    const val MIN_LOOP_DURATION_MS = 1_000L

    private val _state = MutableStateFlow(AbLoopState())
    val state: StateFlow<AbLoopState> = _state.asStateFlow()

    fun setPointA(positionMs: Long) {
        val cleanA = positionMs.coerceAtLeast(0L)
        val currentB = _state.value.pointBMs
        _state.value = if (currentB != null && currentB <= cleanA + MIN_LOOP_DURATION_MS) {
            AbLoopState(pointAMs = cleanA, pointBMs = null)
        } else {
            AbLoopState(pointAMs = cleanA, pointBMs = currentB)
        }
    }

    fun setPointB(positionMs: Long): Boolean {
        val a = _state.value.pointAMs ?: return false
        if (positionMs < a + MIN_LOOP_DURATION_MS) return false
        _state.value = AbLoopState(pointAMs = a, pointBMs = positionMs)
        return true
    }

    fun clear() {
        _state.value = AbLoopState()
    }

    fun seekTargetForPosition(positionMs: Long, state: AbLoopState = _state.value): Long? {
        val a = state.pointAMs ?: return null
        val b = state.pointBMs ?: return null
        if (b <= a) return null
        return if (positionMs >= b) a else null
    }
}
