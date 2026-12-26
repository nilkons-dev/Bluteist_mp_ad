package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Golden run of public/intro.js on a virtual clock (tools/golden-generators/gen_intro.mjs). */
class IntroMathTest {
    private val rows = javaClass.classLoader!!.getResource("intro_golden.tsv")!!.readText()
        .split("\n").filter { it.isNotEmpty() }.map { it.split(" ") }

    // The script chains its tweens frame by frame, so each starts a few ms after the round number.
    @Test fun frameValuesMatchTheOriginal() {
        val samples = rows.filter { it[0] == "s" }
        assertEquals(166, samples.size)
        for (r in samples) {
            val t = r[1].toDouble()
            val at = r.joinToString(" ")
            assertEquals(at, r[2].toDouble(), IntroMath.outlineOffset(t), 0.02)
            assertEquals(at, r[3].toDouble(), IntroMath.bodyOpacity(t), 0.04)
            assertEquals(at, r[4].toDouble(), IntroMath.logoScale(t), 0.002)
            assertEquals(at, r[5].toDouble(), IntroMath.lid(t), 0.08)
            if (r[6] != "-") assertEquals(at, r[6].toDouble(), IntroMath.pupilDrop(t), 6.0)
        }
    }

    @Test fun animationStartsAndEnd() {
        val a = rows.filter { it[0] == "a" }
        fun first(name: String) = a.first { it[1] == name }[2].toDouble()
        assertEquals(IntroMath.RIPPLE_AT, first("ig-ripple"), 12.0)
        assertEquals(IntroMath.WORD_AT, first("halo"), 12.0)
        assertEquals(IntroMath.END, rows.last()[1].toDouble(), 12.0)
    }

    @Test fun keyframesAndSlices() {
        val o = doubleArrayOf(0.0, 0.55, 1.0)
        assertEquals(1.6, IntroMath.frames(0.55, o, doubleArrayOf(0.0, 1.6, 1.0)), 1e-9)
        assertEquals(1.3, IntroMath.frames(0.775, o, doubleArrayOf(0.0, 1.6, 1.0)), 1e-9)
        assertEquals(1346, IntroMath.sliceX(8) + IntroMath.sliceW(8))
    }
}
