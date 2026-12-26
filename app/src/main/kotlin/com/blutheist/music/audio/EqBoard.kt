package com.blutheist.music.audio

import kotlin.math.abs
import kotlin.math.floor

/** The pure half of components/EqualizerBoard.tsx: the built-in curves and how values read. */
object EqBoard {
    val PRESETS: List<Pair<String, List<Double>>> = listOf(
        "Flat" to listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Bass" to listOf(6.0, 5.0, 4.0, 2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Treble" to listOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 4.0, 5.0, 6.0),
        "Vocal" to listOf(-2.0, -2.0, -1.0, 0.0, 2.0, 4.0, 4.0, 2.0, 0.0, -1.0),
        "Loudness" to listOf(5.0, 4.0, 2.0, 0.0, -1.0, -1.0, 0.0, 2.0, 4.0, 5.0),
    )

    /** The rules drawn across the board, dB. */
    val RULES = doubleArrayOf(12.0, 6.0, 0.0, -6.0, -12.0)

    /** `curve.every((g, i) => g === gains[i])`. */
    fun same(curve: List<Double>, gains: List<Double>): Boolean = curve.indices.all { curve[it] == gains.getOrNull(it) }

    private fun num(v: Double): String = if (v == floor(v)) v.toLong().toString() else v.toString()

    fun bandLabel(hz: Double): String = if (hz >= 1000) "${num(hz / 1000)}k" else num(hz)

    fun db(g: Double): String = "${if (g > 0) "+" else ""}${num(g)} dB"

    /** +3, 0, −2 (a real minus). */
    fun gainText(g: Double): String = if (g > 0) "+${num(g)}" else if (g < 0) "\u2212${num(abs(g))}" else "0"
}
