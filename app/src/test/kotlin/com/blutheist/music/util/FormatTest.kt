package com.blutheist.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test fun time() {
        assertEquals("0:00", Format.fmtTime(-1.0)); assertEquals("3:05", Format.fmtTime(185.9)); assertEquals("1:02:03", Format.fmtTime(3723.0))
    }
    @Test fun total() {
        assertEquals("1 min", Format.fmtTotal(10.0)); assertEquals("1 hr 2 min", Format.fmtTotal(3720.0)); assertEquals("3 hr", Format.fmtTotal(10800.0))
    }
    @Test fun shortTitleDropsSourceAndVideoLabels() {
        assertEquals("Gehra Hua", Format.shortTitle("Gehra Hua (From \"Dhurandhar\")"))
        assertEquals("Dhurandhar", Format.titleSource("Gehra Hua (From \"Dhurandhar\")"))
        assertEquals("Song", Format.shortTitle("Song (Official Video)"))
        assertEquals("Song (Live)", Format.shortTitle("Song (Live)"))
        assertEquals("Naatu Naatu", Format.shortTitle("Naatu Naatu - From \"RRR\""))
        assertEquals("RRR", Format.titleSource("Naatu Naatu - From \"RRR\""))
        assertNull(Format.titleSource("Plain"))
        assertEquals("(Official Video)", Format.shortTitle("(Official Video)"))
    }
    @Test fun step() { assertEquals(0, Format.titleStep("a".repeat(26))); assertEquals(1, Format.titleStep("a".repeat(27))); assertEquals(2, Format.titleStep("a".repeat(49))) }
}
