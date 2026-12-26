package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class StackMathTest {
    @Test fun sleevesAreUniqueAndAtMostThree() {
        assertEquals(listOf("a", "b", "c"), StackMath.sleeves(listOf(null, "a", "a", "", "b", "c", "d")))
    }

    @Test fun restingAndLitPoses() {
        assertEquals(-5f, StackMath.pose(1, 0f, false).deg, 1e-4f)
        assertEquals(14f, StackMath.pose(2, 1f, false).deg, 1e-4f)
        assertEquals(-0.05f, StackMath.pose(0, 1f, false).y, 1e-4f)
    }
}
