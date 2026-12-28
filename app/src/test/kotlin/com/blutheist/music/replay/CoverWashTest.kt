package com.blutheist.music.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverWashTest {
    // expected values by hand: grey is untouched by saturate, brightened by 1.25, and opaque alpha becomes 0.85
    @Test
    fun aGreyCoverStaysEvenInTheMiddleAndFadesOut() {
        val wash = coverWash(IntArray(32 * 32) { 0xFF646464.toInt() }, 32, 5)
        assertEquals(62, wash.side)
        assertEquals(0xD97D7D7D.toInt(), wash.pixels[31 * 62 + 31])
        assertEquals(0, wash.pixels[0])
        val edge = wash.pixels[31 * 62 + 15] ushr 24
        assertTrue(edge in 60..160)
    }
}
