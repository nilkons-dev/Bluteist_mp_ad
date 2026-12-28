package com.blutheist.music.audio

/** Port of lib/eqScale.ts: where a band of the Settings equalizer sits. */
object EqScale {
    /** The bands' range, ± dB. */
    const val RANGE = 12.0

    /** A knob's centre, from the slider's top, for [gain] dB on a vertical slider [height] tall with a [thumb]-sized thumb. */
    fun y(gain: Double, height: Double, thumb: Double): Double {
        val g = maxOf(-RANGE, minOf(RANGE, gain))
        return thumb / 2 + (1 - (g + RANGE) / (2 * RANGE)) * (height - thumb)
    }

    /** The inverse of [y], as a native range with `step=1` reads a press: whole dB, kept inside ±[RANGE]. */
    fun gainAt(y: Double, height: Double, thumb: Double): Double {
        val t = (y - thumb / 2) / (height - thumb)
        val g = RANGE - t * 2 * RANGE
        return maxOf(-RANGE, minOf(RANGE, kotlin.math.floor(g + 0.5)))
    }
}
