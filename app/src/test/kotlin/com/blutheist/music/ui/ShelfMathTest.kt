package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ShelfMathTest {
    @Test fun `card width follows the screen within its limits`() {
        assertEquals(96f, shelfCardWidth(320f), 0.001f)
        assertEquals(113.846f, shelfCardWidth(410f), 0.001f)
        assertEquals(140f, shelfCardWidth(800f), 0.001f)
    }
}
