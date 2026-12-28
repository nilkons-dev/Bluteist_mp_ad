package com.blutheist.music.replay

import org.junit.Assert.assertEquals
import org.junit.Test

class MeterTintTest {
    // expected values worked out by hand from the CSS filter matrices
    @Test
    fun greyOnlyBrightens() {
        assertEquals(0xFF606060.toInt(), meterTint(0x3C3C3C))
        assertEquals(0xFFFFFFFF.toInt(), meterTint(0xC8C8C8))
        assertEquals(0xFF000000.toInt(), meterTint(0x000000))
    }

    @Test
    fun colourIsLiftedThenSaturated() {
        assertEquals(0xFFAD4D14.toInt(), meterTint(0x643214))
    }
}
