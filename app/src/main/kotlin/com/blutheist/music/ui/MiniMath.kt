package com.blutheist.music.ui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Pure numbers of the mini player's gestures (mobile/MobileShell.tsx) and FitText's slide (components/FitText.tsx). */
object MiniMath {
    enum class Release { AWAY, OPEN, NEXT, PREV, NONE }

    /** how far the bar follows the finger (dp); 0 when the move is not a vertical one */
    fun pull(dx: Float, dy: Float): Float = if (abs(dy) > 8 && abs(dy) > abs(dx)) max(-90f, min(dy, 160f)) else 0f

    fun release(dx: Float, dy: Float): Release = when {
        dy > 64 && dy > abs(dx) -> Release.AWAY
        dy < -36 && abs(dy) > abs(dx) -> Release.OPEN
        abs(dx) > 60 && abs(dx) > abs(dy) -> if (dx < 0) Release.NEXT else Release.PREV
        else -> Release.NONE
    }

    /** translateY (dp), scale, opacity while the bar is pulled */
    fun pulled(pull: Float): Triple<Float, Float, Float> = when {
        pull > 0 -> Triple(pull, 1f - min(0.04f, pull / 3000f), max(0.15f, 1f - pull / 120f))
        pull < 0 -> Triple(pull * 0.6f, 1f, 1f)
        else -> Triple(0f, 1f, 1f)
    }

    /** px of slide for a line that overflows by [over]; 0 when it fits */
    fun fitShift(over: Float): Int = if (over > 1) floor(over + 24 + 0.5f).toInt() else 0

    /** one leg of the slide, seconds */
    fun fitSlide(shift: Int): Float = max(1.2f, shift / 40f)
}
