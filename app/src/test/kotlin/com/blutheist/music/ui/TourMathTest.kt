package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class TourMathTest {
    @Test fun startsClosed() = assertEquals(0f, TourMath.exitRadius(0f, 1080f, 2400f), 0.001f)

    @Test fun endsAsTheCssCircle() = assertEquals(150f, TourMath.exitRadius(1f, 100f, 100f), 0.001f)

    @Test fun coversEveryCornerAtTheEnd() {
        for ((w, h) in listOf(290f to 600f, 1080f to 2400f, 1600f to 2560f, 2400f to 1080f)) {
            val x = w * TourMath.EXIT_X
            val y = h * TourMath.EXIT_Y
            val far = maxOf(hypot(x, y), hypot(w - x, y), hypot(x, h - y), hypot(w - x, h - y))
            assertTrue("$w x $h", TourMath.exitRadius(1f, w, h) >= far)
        }
    }

    @Test fun progressIsClamped() =
        assertEquals(TourMath.exitRadius(1f, 100f, 200f), TourMath.exitRadius(1.4f, 100f, 200f), 0.001f)
}
