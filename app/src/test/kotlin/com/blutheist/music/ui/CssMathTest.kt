package com.blutheist.music.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CssMathTest {
    @Test fun `gradient ends follow CSS angles`() {
        assertArrayEquals(floatArrayOf(0f, 20f, 100f, 20f), cssGradientEnds(90f, 100f, 40f), 0.001f)
        assertArrayEquals(floatArrayOf(50f, 0f, 50f, 40f), cssGradientEnds(180f, 100f, 40f), 0.001f)
    }

    @Test fun `shimmer runs two whole tiles per period`() {
        assertEquals(-200f, shimmerOffset(0f, 100f), 0.001f)
        assertEquals(200f, shimmerOffset(1f, 100f), 0.001f)
    }
}
