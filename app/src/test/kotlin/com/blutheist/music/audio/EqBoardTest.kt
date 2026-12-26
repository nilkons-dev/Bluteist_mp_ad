package com.blutheist.music.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EqBoardTest {
    @Test
    fun labels() {
        assertEquals(
            listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"),
            EqMath.BANDS.map { EqBoard.bandLabel(it) },
        )
        assertEquals("+3", EqBoard.gainText(3.0))
        assertEquals("0", EqBoard.gainText(0.0))
        assertEquals("\u22122", EqBoard.gainText(-2.0))
        assertEquals("+3 dB", EqBoard.db(3.0))
        assertEquals("-2 dB", EqBoard.db(-2.0))
    }

    @Test
    fun presets() {
        assertTrue(EqBoard.PRESETS.all { it.second.size == 10 })
        assertTrue(EqBoard.same(EqBoard.PRESETS[1].second, listOf(6.0, 5.0, 4.0, 2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)))
        assertFalse(EqBoard.same(EqBoard.PRESETS[0].second, emptyList()))
    }

    @Test
    fun pressReadsBackTheKnob() {
        for (g in -12..12) assertEquals(g.toDouble(), EqScale.gainAt(EqScale.y(g.toDouble(), 160.0, 16.0), 160.0, 16.0), 0.0)
        assertEquals(12.0, EqScale.gainAt(-50.0, 160.0, 16.0), 0.0)
        assertEquals(-12.0, EqScale.gainAt(500.0, 160.0, 16.0), 0.0)
    }
}
