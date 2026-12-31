package com.blutheist.music.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Numbers of the mini player <-> full player morph (docs/design/mini-player-morph.html). p: 0 mini, 1 full. */
object MorphMath {
    /** Critically damped spring, omega = 13. */
    const val STIFFNESS = 169f
    /** dp per ms: a faster release decides by its direction. */
    private const val FLICK = 0.4f

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /** smoothstep of x clamped to 0..1 */
    fun smooth(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 0 before [from], 1 after [from] + [span]. */
    fun step(p: Float, from: Float, span: Float): Float = smooth((p - from) / span)

    /** Card corner in dp. */
    fun radius(p: Float): Float = lerp(16f, 30f, smooth(p * 5f)) * (1f - step(p, 0.8f, 0.2f))

    /** The heart leaves the card early and comes back at its full-player place. */
    fun heartAlpha(p: Float): Float = maxOf(1f - smooth(p * 12f), step(p, 0.8f, 0.2f))

    /** Left edge of a title or artist line: to [inset] first, then to the centre of the full player. */
    fun textLeft(mini: Float, inset: Float, centre: Float, width: Float, p: Float): Float =
        lerp(lerp(mini, inset, step(p, 0.25f, 0.35f)), centre - width / 2f, step(p, 0.45f, 0.55f))

    /** How far the round play button has become the eye. */
    fun eye(p: Float): Float = step(p, 0.15f, 0.7f)

    /** Every number of a path string, in order. */
    fun numbers(d: String): FloatArray = Regex("-?\\d+(\\.\\d+)?").findAll(d).map { it.value.toFloat() }.toList().toFloatArray()

    /**
     * A circle as 12 cubic segments, clockwise from the top: x, y of the start, then six numbers per segment. It pairs
     * one to one with the eye's outline, so the two can be blended number by number.
     */
    fun circle(cx: Float, cy: Float, r: Float): FloatArray {
        val h = 4.0 / 3.0 * tan(PI / 24) * r
        val out = FloatArray(2 + 12 * 6)
        var i = 0
        fun put(t: Double, m: Double) {
            out[i++] = (cx + r * cos(t) + m * sin(t)).toFloat()
            out[i++] = (cy + r * sin(t) - m * cos(t)).toFloat()
        }
        put(-PI / 2, 0.0)
        for (n in 0 until 12) {
            val a = -PI / 2 + n * PI / 6
            val z = a + PI / 6
            put(a, -h)
            put(z, h)
            put(z, 0.0)
        }
        return out
    }

    /** [dy] dp of finger travel (up is negative) over [distance] dp, from [start]. */
    fun drag(start: Float, dy: Float, distance: Float): Float = (start - dy / distance.coerceAtLeast(1f)).coerceIn(0f, 1f)

    /** Whether a release opens the player. [velocity] in dp per ms, up is negative. */
    fun opens(start: Float, p: Float, velocity: Float): Boolean = when {
        velocity < -FLICK -> true
        velocity > FLICK -> false
        start < 0.5f -> p > 0.2f
        else -> p >= 0.8f
    }
}
