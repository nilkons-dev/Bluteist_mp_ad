package com.blutheist.music.replay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HourCurveTest {
    // expected values printed by the original monotonePath (views/ReplayView.tsx) run in node
    @Test
    fun matchesTheOriginalCurve() {
        val hours = intArrayOf(0, 0, 0, 0, 0, 0, 1, 4, 9, 3, 2, 2, 5, 5, 0, 1, 2, 8, 12, 20, 7, 30, 6, 1)
        val max = 30.0
        val ys = DoubleArray(24) { 64.0 - 1 - hours[it] / max * (64 - 9) }
        val got = monotoneSegments(ys, 0.5 / 24 * 240, 10.0, 1.0, 63.0)
        assertEquals(23, got.size)
        val expected = mapOf(
            0 to doubleArrayOf(8.333333, 63.000000, 11.666667, 63.000000, 15.000000, 63.000000),
            5 to doubleArrayOf(58.333333, 63.000000, 61.666667, 62.388889, 65.000000, 61.166667),
            8 to doubleArrayOf(88.333333, 46.500000, 91.666667, 56.277778, 95.000000, 57.500000),
            13 to doubleArrayOf(138.333333, 53.833333, 141.666667, 63.000000, 145.000000, 63.000000),
            17 to doubleArrayOf(178.333333, 45.277778, 181.666667, 44.666667, 185.000000, 41.000000),
            20 to doubleArrayOf(208.333333, 50.166667, 211.666667, 8.000000, 215.000000, 8.000000),
            22 to doubleArrayOf(228.333333, 58.111111, 231.666667, 58.111111, 235.000000, 61.166667),
        )
        expected.forEach { (i, e) -> assertArrayEquals(e, got[i], 1e-5) }
    }

    @Test
    fun skyFollowsTheDay() {
        assertEquals(listOf(0x5450D6, 0x269EA8, 0x3A84E2, 0xDE547C, 0x684ECE), listOf(4, 5, 11, 17, 21).map { skyAt(it) })
    }
}
