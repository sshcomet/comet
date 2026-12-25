package com.music.comet.collab

import kotlin.math.roundToInt

/** Pure drag-and-drop index calculation helper for collaborative playlist rows. */
object CollabDragReorderLogic {
    fun computeDropIndex(
        fromIndex: Int,
        dragOffsetPx: Float,
        rowHeightPx: Float,
        itemCount: Int,
    ): Int {
        if (itemCount <= 1 || rowHeightPx <= 0f) return fromIndex.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
        val delta = (dragOffsetPx / rowHeightPx).roundToInt()
        return (fromIndex + delta).coerceIn(0, itemCount - 1)
    }
}
