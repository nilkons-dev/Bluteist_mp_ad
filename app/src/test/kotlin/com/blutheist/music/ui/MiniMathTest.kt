package com.blutheist.music.ui

import com.blutheist.music.ui.MiniMath.Release
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values worked out by hand from the original component (not a golden run). */
class MiniMathTest {
    @Test fun gestures() {
        assertEquals(Release.AWAY, MiniMath.release(10f, 65f))
        assertEquals(Release.NONE, MiniMath.release(0f, 64f))
        assertEquals(Release.OPEN, MiniMath.release(0f, -37f))
        assertEquals(Release.NEXT, MiniMath.release(-61f, 5f))
        assertEquals(Release.PREV, MiniMath.release(61f, -30f))
        assertEquals(0f, MiniMath.pull(20f, 15f))
        assertEquals(-90f, MiniMath.pull(0f, -200f))
        assertEquals(160f, MiniMath.pull(0f, 400f))
        assertEquals(-30f, MiniMath.pulled(-50f).first, 0.001f)
        assertEquals(0.15f, MiniMath.pulled(150f).third, 0.001f)
    }

    @Test fun fit() {
        assertEquals(0, MiniMath.fitShift(1f))
        assertEquals(74, MiniMath.fitShift(50f))
        assertEquals(1.85f, MiniMath.fitSlide(74))
        assertEquals(1.2f, MiniMath.fitSlide(30))
    }
}
