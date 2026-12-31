package com.blutheist.music.ui

import kotlin.math.max

/** The menu bar that slides away while a page scrolls. Numbers come from docs/design/mini-player-morph.html. */
object BarMath {
    /** The bar comes back this long after the last scroll. */
    const val RETURN_MS = 2500L

    /** Critically damped spring, omega = 11. */
    const val STIFFNESS = 121f

    private const val SLOP = 0.5f

    /**
     * `true` hide, `false` show, `null` leave as it is. [consumed] is what the page scrolled and [available] what it could
     * not, both in px with the sign of the finger: negative means going further down the page.
     */
    fun hide(consumed: Float, available: Float): Boolean? = when {
        consumed > SLOP || available > SLOP -> false
        consumed < -SLOP -> true
        else -> null
    }

    /** Blur sigma in dp at [h] (0 shown, 1 hidden): strongest mid-way, a little stays while hidden. */
    fun blur(h: Float): Float {
        val t = h.coerceIn(0f, 1f)
        return 7f * max(4f * t * (1f - t), 0.6f * t)
    }

    fun alpha(h: Float): Float = 1f - 0.6f * h.coerceIn(0f, 1f)
}
