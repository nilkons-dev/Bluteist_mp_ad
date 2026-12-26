package com.blutheist.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsViewMathTest {
    @Test
    fun activeLine() {
        val t = doubleArrayOf(1.0, 5.0, 9.0)
        assertEquals(-1, LyricsViewMath.activeIndex(t, 0.5))
        assertEquals(0, LyricsViewMath.activeIndex(t, 0.65))
        assertEquals(2, LyricsViewMath.activeIndex(t, 20.0))
    }

    @Test
    fun spans() {
        assertEquals(8.0, LyricsViewMath.windowEnd(5.0, 8.0, 12.0), 1e-9)
        assertEquals(6.0, LyricsViewMath.windowEnd(5.0, 8.0, 5.5), 1e-9)
        assertEquals(9.0, LyricsViewMath.windowEnd(5.0, null, 0.0), 1e-9)
        assertEquals(listOf(0.0 to 1.0, 1.0 to 2.0), LyricsViewMath.wordSpans(doubleArrayOf(0.0, 1.0), doubleArrayOf(0.0, 2.0), 0.0, 2.0))
        assertEquals(listOf(1.0 to 2.0), LyricsViewMath.wordSpans(doubleArrayOf(0.9), doubleArrayOf(2.3), 1.0, 2.0))
        assertEquals(0.5f, LyricsViewMath.lit(1.5, 1.0, 2.0))
        assertEquals(1f, LyricsViewMath.lit(1.0, 1.0, 1.0))
    }

    @Test
    fun depthAndText() {
        assertEquals(0.35f, LyricsViewMath.opacity(-1, true), 1e-6f)
        assertEquals(0.1f, LyricsViewMath.opacity(9, false), 1e-6f)
        assertEquals("Captions", LyricsViewMath.sourceName("YouTube Captions"))
        assertEquals("a\nb", LyricsViewMath.staticText(" ", listOf(" a", "", "b")))
        assertNull(LyricsViewMath.staticText(null, listOf("")))
    }
}
