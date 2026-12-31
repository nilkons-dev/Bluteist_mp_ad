package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BarMathTest {
    @Test fun scrollingDownThePageHides() = assertEquals(true, BarMath.hide(-12f, 0f))

    @Test fun pullingBackShows() {
        assertEquals(false, BarMath.hide(12f, 0f))
        assertEquals(false, BarMath.hide(0f, 8f)) // already at the top
    }

    @Test fun endOfPageAndTinyMovesChangeNothing() {
        assertEquals(null, BarMath.hide(0f, -30f))
        assertEquals(null, BarMath.hide(-0.2f, 0f))
    }

    @Test fun blurAndAlphaEnds() {
        assertEquals(0f, BarMath.blur(0f), 0.001f)
        assertEquals(7f, BarMath.blur(0.5f), 0.001f)
        assertEquals(4.2f, BarMath.blur(1f), 0.001f)
        assertEquals(1f, BarMath.alpha(0f), 0.001f)
        assertEquals(0.4f, BarMath.alpha(1f), 0.001f)
    }
}
