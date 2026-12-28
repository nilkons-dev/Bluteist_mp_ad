package com.blutheist.music.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueDragMathTest {
    @Test
    fun slots() {
        assertEquals(1, QueueDragMath.target(1, 0f, 50f, 4))
        assertEquals(1, QueueDragMath.target(1, 50f, 50f, 4))
        assertEquals(2, QueueDragMath.target(1, 51f, 50f, 4))
        assertEquals(0, QueueDragMath.target(1, -50f, 50f, 4))
        assertEquals(1, QueueDragMath.target(1, -49f, 50f, 4))
        assertEquals(100f, QueueDragMath.clampOffset(1, 999f, 50f, 4), 0f)
        assertEquals(-50f, QueueDragMath.clampOffset(1, -999f, 50f, 4), 0f)
    }

    @Test
    fun shiftsAndScroll() {
        assertEquals(-50f, QueueDragMath.shift(2, 1, 3, 50f), 0f)
        assertEquals(50f, QueueDragMath.shift(0, 2, 0, 50f), 0f)
        assertEquals(0f, QueueDragMath.shift(3, 1, 2, 50f), 0f)
        assertEquals(0f, QueueDragMath.autoScroll(100f, 400f), 0f)
        assertEquals(-16f, QueueDragMath.autoScroll(0f, 400f), 0f)
        assertEquals(18f, QueueDragMath.autoScroll(500f, 400f), 0f)
    }
}
