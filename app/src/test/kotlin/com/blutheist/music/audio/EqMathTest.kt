package com.blutheist.music.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class EqMathTest {
    private val f = doubleArrayOf(100.0, 1000.0, 10000.0)
    private val g = doubleArrayOf(-6.0, 0.0, 6.0)

    @Test fun flatBelowFirstBand() = assertEquals(-6.0, EqMath.bandGain(20.0, f, g), 1e-9)
    @Test fun flatAboveLastBand() = assertEquals(6.0, EqMath.bandGain(20000.0, f, g), 1e-9)
    @Test fun exactBandReturnsItsGain() = assertEquals(0.0, EqMath.bandGain(1000.0, f, g), 1e-9)
    @Test fun interpolatesInLogFrequency() = assertEquals(-3.0, EqMath.bandGain(Math.sqrt(100.0 * 1000.0), f, g), 1e-9)
}
