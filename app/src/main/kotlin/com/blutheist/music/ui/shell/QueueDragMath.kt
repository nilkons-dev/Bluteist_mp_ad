package com.blutheist.music.ui.shell

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/** lib/useSortable.ts for equal rows [step] apart: the sizes are whatever unit the caller measures in. */
object QueueDragMath {
    /** Where the dragged row's [offset] may go among [count] rows of its own group. */
    fun clampOffset(from: Int, offset: Float, step: Float, count: Int): Float =
        offset.coerceIn(-from * step, (count - 1 - from) * step)

    /** The slot: how many other rows' centres lie above the dragged row's centre. */
    fun target(from: Int, offset: Float, step: Float, count: Int): Int {
        var t = 0
        for (j in 0 until count) if (j != from && (j - from) * step < offset) t++
        return t
    }

    /** How far row [i] slides out of the way. */
    fun shift(i: Int, from: Int, target: Int, step: Float): Float = when {
        from < target && i > from && i <= target -> -step
        target < from && i >= target && i < from -> step
        else -> 0f
    }

    /** Scroll per frame (CSS px = dp) with the finger at [y] in a viewport [height] tall. */
    fun autoScroll(y: Float, height: Float, edge: Float = 48f): Float {
        val over = if (y < edge) y - edge else if (y > height - edge) y - height + edge else 0f
        if (over == 0f) return 0f
        val speed = min(18f, maxOf(1f, floor(abs(over) / 3f + 0.5f)))
        return if (over < 0) -speed else speed
    }
}
