package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapMathTest {
    @Test fun settlesOnlyNearAColumnStart() {
        assertEquals(0f, SnapMath.delta(0f, 100f), 0.001f)
        assertEquals(-20f, SnapMath.delta(20f, 100f), 0.001f)
        assertEquals(0f, SnapMath.delta(50f, 100f), 0.001f)
        assertEquals(15f, SnapMath.delta(185f, 100f), 0.001f)
        assertEquals(-10f, SnapMath.delta(210f, 100f), 0.001f)
    }

    @Test fun noStepNoMove() = assertEquals(0f, SnapMath.delta(40f, 0f), 0.001f)
}
