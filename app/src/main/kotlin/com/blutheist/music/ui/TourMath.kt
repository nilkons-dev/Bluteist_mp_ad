package com.blutheist.music.ui

import kotlin.math.sqrt

/** Numbers of the feature tour. */
object TourMath {
    /** Centre of the closing circle, as a part of the screen's width and height. */
    const val EXIT_X = 0.8f
    const val EXIT_Y = 0.93f

    /**
     * Radius of the closing circle at progress [t] (0..1): CSS `circle(150% ...)` at the end,
     * where 100% is the diagonal of a [width] x [height] box divided by the square root of 2.
     */
    fun exitRadius(t: Float, width: Float, height: Float): Float =
        t.coerceIn(0f, 1f) * 1.5f * sqrt((width * width + height * height) / 2f)
}
