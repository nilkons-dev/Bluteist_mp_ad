package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphMathTest {
    @Test fun cornerEnds() {
        assertEquals(16f, MorphMath.radius(0f), 0.001f)
        assertEquals(30f, MorphMath.radius(0.5f), 0.001f)
        assertEquals(0f, MorphMath.radius(1f), 0.001f)
    }

    @Test fun fingerTravel() {
        assertEquals(0.5f, MorphMath.drag(0f, -300f, 600f), 0.001f)
        assertEquals(1f, MorphMath.drag(1f, -50f, 600f), 0.001f)
        assertEquals(0f, MorphMath.drag(0f, 50f, 600f), 0.001f)
    }

    @Test fun release() {
        assertTrue(MorphMath.opens(0f, 0.3f, 0f))
        assertFalse(MorphMath.opens(0f, 0.1f, 0f))
        assertTrue(MorphMath.opens(0f, 0.05f, -1f))
        assertFalse(MorphMath.opens(1f, 0.7f, 0f))
        assertFalse(MorphMath.opens(1f, 0.95f, 1f))
    }

    @Test fun sharedElements() {
        assertEquals(1f, MorphMath.heartAlpha(0f), 0.001f)
        assertEquals(0f, MorphMath.heartAlpha(0.5f), 0.001f)
        assertEquals(1f, MorphMath.heartAlpha(1f), 0.001f)
        assertEquals(72f, MorphMath.textLeft(72f, 30f, 180f, 100f, 0f), 0.001f)
        assertEquals(130f, MorphMath.textLeft(72f, 30f, 180f, 100f, 1f), 0.001f)
    }

    @Test fun eyeShape() {
        val c = MorphMath.circle(627f, 600f, 306f)
        assertEquals(74, c.size)
        assertEquals(627f, c[0], 0.01f)
        assertEquals(294f, c[1], 0.01f)
        assertEquals(933f, c[18], 0.01f) // end of the third segment: the right-hand point
        assertEquals(600f, c[19], 0.01f)
        assertEquals(c[0], c[72], 0.01f)
        assertEquals(c[1], c[73], 0.01f)
        assertEquals(3, MorphMath.numbers("M1 -2.5Q3").size)
        assertEquals(0f, MorphMath.eye(0.1f), 0.001f)
        assertEquals(1f, MorphMath.eye(0.9f), 0.001f)
    }
}
