package com.blutheist.music.ui

import com.blutheist.music.ui.DrawerMath.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values worked out by hand from the original component (not a golden run). */
class DrawerMathTest {
    @Test fun gestures() {
        assertEquals(Mode.UNDECIDED, DrawerMath.mode(-9f, 9f))
        assertEquals(Mode.HORIZONTAL, DrawerMath.mode(-13f, 10f))
        assertEquals(Mode.VERTICAL, DrawerMath.mode(-12f, 10f))
        assertEquals(Mode.VERTICAL, DrawerMath.mode(40f, 0f))
        assertEquals(true, DrawerMath.closes(-120f, 1000f, 400f))
        assertEquals(false, DrawerMath.closes(-112f, 1000f, 400f))
        assertEquals(true, DrawerMath.closes(-41f, 50f, 400f))
        assertEquals(false, DrawerMath.closes(-40f, 10f, 400f))
        assertEquals(0.5f, DrawerMath.scrim(-180f, 400f), 0.001f)
        assertEquals(false, DrawerMath.sheetCloses(110f))
    }
}
