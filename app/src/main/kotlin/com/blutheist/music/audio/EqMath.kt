package com.blutheist.music.audio

import kotlin.math.ln
import kotlin.math.max

object EqMath {
    /** Band centres (Hz) of the 10-band graphic EQ; settings.eqGains maps 1:1 (lib/audio.ts `EQ_BANDS`). */
    val BANDS = doubleArrayOf(32.0, 64.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

    /** dB at [hz]: linear in log-frequency between the app's bands, held flat beyond the outer ones. */
    fun bandGain(hz: Double, freqs: DoubleArray, gains: DoubleArray): Double {
        val n = freqs.size
        val lf = ln(max(hz, 1.0))
        if (lf <= ln(freqs[0])) return gains[0]
        for (i in 1 until n) {
            val f1 = ln(freqs[i])
            if (lf <= f1) {
                val f0 = ln(freqs[i - 1])
                val t = (lf - f0) / (f1 - f0)
                return gains[i - 1] + (gains[i] - gains[i - 1]) * t
            }
        }
        return gains[n - 1]
    }
}
