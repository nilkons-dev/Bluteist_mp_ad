package com.blutheist.music.ui

import kotlin.math.cos
import kotlin.math.sin

/** CoverStack.tsx + `.stack-sleeve` (phone values): pure geometry. */
object StackMath {
    /** `[...new Set(covers.filter(Boolean))].slice(0, 3)` */
    fun sleeves(covers: List<String?>): List<String> = covers.filterNotNull().filter { it.isNotEmpty() }.distinct().take(3)

    /** Degrees, shift in sleeve-size fractions (already turned with the sleeve, as CSS `rotate() translate()` does), scale. */
    data class Pose(val deg: Float, val x: Float, val y: Float, val scale: Float)

    fun pose(index: Int, lit: Float, mosaic: Boolean): Pose {
        if (index == 0) return Pose(0f, 0f, (if (mosaic) -0.03f else -0.05f) * lit, 1f + (if (mosaic) 0.03f else 0.04f) * lit)
        val side = if (index == 1) -1f else 1f
        val deg = side * (5f + 9f * lit)
        val tx = side * (0.04f + 0.18f * lit)
        val ty = 0.01f * lit
        val a = Math.toRadians(deg.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return Pose(deg, c * tx - s * ty, s * tx + c * ty, 1f)
    }
}
