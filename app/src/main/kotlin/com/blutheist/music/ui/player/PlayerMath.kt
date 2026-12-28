package com.blutheist.music.ui.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Gesture and seek numbers of the phone's full-screen player (src/mobile/PlayerScreen.tsx, components/EyeTransport.tsx).
 * Distances are dp (the original's CSS px), times are ms.
 */
object PlayerMath {
    const val SLOP = 10f
    const val SWIPE = 70f

    enum class Axis { NONE, VERTICAL, HORIZONTAL }
    enum class Release { CLOSE, SETTLE, NEXT, PREV }

    /** The drag's axis: decided once, the first time either direction passes the slop. */
    fun axis(current: Axis, dx: Float, dy: Float): Axis = when {
        current != Axis.NONE -> current
        abs(dx) > SLOP || abs(dy) > SLOP -> if (abs(dy) > abs(dx)) Axis.VERTICAL else Axis.HORIZONTAL
        else -> Axis.NONE
    }

    /** How far the sheet moves for a finger at [dy]: 1:1 downwards, a little resistance above the top. */
    fun sheetOffset(dy: Float): Float = if (dy > 0f) dy else dy * 0.15f

    private fun progress(offset: Float, height: Float): Float = min(1f, offset / (height * 0.7f))

    fun sheetScale(offset: Float, height: Float): Float = 1f - progress(offset, height) * 0.07f

    /** Corner radius in dp, rounded as `Math.round`; a negative CSS radius is rejected, so never below 0. */
    fun sheetRadius(offset: Float, height: Float): Float = max(0f, floor(min(1f, progress(offset, height) * 5f) * 34f + 0.5f))

    /** What lifting the finger does. A cancelled touch never counts as a sideways swipe. */
    fun release(axis: Axis, dx: Float, dy: Float, elapsedMs: Float, height: Float, cancelled: Boolean): Release {
        val velocity = dy / max(1f, elapsedMs)
        if (axis == Axis.VERTICAL && (dy > height * 0.2f || velocity > 0.6f)) return Release.CLOSE
        if (!cancelled && axis == Axis.HORIZONTAL && abs(dx) > SWIPE) return if (dx < 0f) Release.NEXT else Release.PREV
        return Release.SETTLE
    }

    /** Where on the seek bar the finger is, 0..1. */
    fun seekRatio(x: Float, barLeft: Float, barWidth: Float): Float = max(0f, min(1f, (x - barLeft) / max(1f, barWidth)))

    /** Download ring percentage; the store may hold 0..1 or 0..100. */
    fun downloadPercent(progress: Double): Int = max(0.0, min(100.0, floor((if (progress <= 1.0) progress * 100.0 else progress) + 0.5))).toInt()

    /** A Web Animations keyframe track at progress [p]: straight lines between [values] placed at the ascending [offsets]. */
    fun keyframes(p: Float, offsets: FloatArray, values: FloatArray): Float {
        var i = 1
        while (i < offsets.size - 1 && p > offsets[i]) i++
        val span = offsets[i] - offsets[i - 1]
        return values[i - 1] + (values[i] - values[i - 1]) * ((p - offsets[i - 1]) / span)
    }

    const val BARS = 30
    const val BAR_BASE = 0.045

    /** One frame of a spectrum bar: up within ~40 ms, down over ~150 ms, whatever the frame rate. [dt] in seconds. */
    fun barStep(value: Double, target: Double, dt: Double): Double = value + (target - value) * (1 - exp(-dt / if (target > value) 0.04 else 0.15))

    /** The meter's own movement for bar [i] at [t] seconds, when there are no real levels. */
    fun synthLevel(i: Int, t: Double): Double {
        val beat = max(0.0, sin(t * 11.9)).pow(3)
        val k = i.toDouble() / (BARS - 1)
        val body = 0.62 - 0.34 * k
        val drift = 0.5 + 0.5 * sin(t * (1.3 + 0.41 * i) + i * 1.7)
        val flutter = 0.5 + 0.5 * sin(t * (3.1 + 0.23 * i) + i * 0.9)
        val hit = beat * (1 - k) * 0.35
        return min(1.0, max(0.06, body * (0.45 + 0.4 * drift + 0.15 * flutter) + hit))
    }

    /** What the song reaches, falling slowly: quiet songs still fill the frame. [live] are 0..1. */
    fun liveRef(previous: Double, loudest: Double): Double = max(0.35, max(loudest, previous * 0.995))

    /** A gentle expansion: loud bands stand out from the quiet ones. */
    fun liveLevel(x: Double, ref: Double): Double = min(1.0, x / ref).pow(1.35) * 0.98
}
