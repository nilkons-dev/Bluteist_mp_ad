package com.blutheist.music.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The launch show of public/intro.js as pure functions of the show's own clock (milliseconds before the
 * phone's speed-up: real time = show time × [SPEED]). Called every frame, so Kotlin, not Rust.
 */
object IntroMath {
    const val SPEED = 0.72

    const val EYE_AT = 2500.0     // the eye group appears and its lid starts opening
    const val PUPIL_AT = 3350.0
    const val RIPPLE_AT = 3600.0  // ripple 1300 ms; the stack rises 1800 ms
    const val WORD_AT = 4100.0    // the wordmark starts
    const val END = 6235.0

    fun out(t: Double) = 1 - (1 - t).pow(3)
    fun io(t: Double) = if (t < 0.5) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2
    fun back(t: Double): Double {
        val c = 2.70158
        return 1 + c * (t - 1).pow(3) + 1.70158 * (t - 1).pow(2)
    }

    private fun tween(t: Double, from: Double, ms: Double, a: Double, b: Double, e: (Double) -> Double) =
        a + (b - a) * e(min(1.0, max(0.0, (t - from) / ms)))

    /** `stroke-dashoffset` of the outline (pathLength 1). */
    fun outlineOffset(t: Double) = tween(t, 350.0, 1500.0, 1.0, 0.0, ::io)
    fun bodyOpacity(t: Double) = tween(t, 1850.0, 650.0, 0.0, 1.0, ::out)
    fun outlineOpacity(t: Double) = 1 - bodyOpacity(t)
    fun logoScale(t: Double) = tween(t, 350.0, 2600.0, 0.9, 1.0, ::out)

    /** Lid scale: opens, then one blink near the end. Never drawn thinner than 0.025. */
    fun lid(t: Double): Double {
        val v = when {
            t < 5390 -> tween(t, EYE_AT, 850.0, 0.0, 1.0, ::back)
            t < 5485 -> tween(t, 5390.0, 95.0, 1.0, 0.0, ::out)
            else -> tween(t, 5485.0, 150.0, 0.0, 1.0, ::out)
        }
        return max(v, 0.025)
    }

    /** How far above its place the pupil still is (viewBox units). */
    fun pupilDrop(t: Double) = tween(t, PUPIL_AT, 950.0, -320.0, 0.0, ::back)

    /** Where the pupil is looking to (it follows this smoothly, see [follow]). */
    fun gazeX(t: Double) = if (t < 4050 || t >= 5090) 0.0 else if (t < 4570) -70.0 else 70.0
    fun gazeY(t: Double) = if (t < 4050 || t >= 5090) 0.0 else if (t < 4570) -14.0 else 10.0

    /** The original's `p += (target - p) * 0.14` per 60 Hz frame, kept the same on faster screens. */
    fun follow(p: Double, target: Double, frameMs: Double) = p + (target - p) * (1 - 0.86.pow(frameMs / (1000.0 / 60)))

    /** Progress 0..1 (not eased) of an animation of [ms] starting at [from]. */
    fun progress(t: Double, from: Double, ms: Double) = min(1.0, max(0.0, (t - from) / ms))

    /** WAAPI keyframes: [p] is the already eased progress (it may not leave 0..1 here), [offsets] ascend from 0 to 1. */
    fun frames(p: Double, offsets: DoubleArray, values: DoubleArray): Double {
        var i = 0
        while (i < offsets.size - 2 && p > offsets[i + 1]) i++
        val k = (p - offsets[i]) / (offsets[i + 1] - offsets[i])
        return values[i] + (values[i + 1] - values[i]) * k
    }

    /** The nine slices of the wordmark picture (1346 wide): x and width of slice [k] in picture pixels. */
    private val CUTS = intArrayOf(109, 326, 427, 621, 737, 936, 1090, 1198, 1339, 1455)
    fun sliceX(k: Int) = CUTS[k] - CUTS[0]
    fun sliceW(k: Int) = CUTS[k + 1] - CUTS[k]
}
