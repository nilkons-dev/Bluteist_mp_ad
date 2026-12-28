package com.blutheist.music.audio

import com.blutheist.music.data.LoudnessLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoudnessSleepTest {
    @Test fun gainIsAttenuationOnly() {
        assertEquals(1.0, Loudness.gainForLufs(-20.0, -14.0), 1e-12)          // quiet master: untouched
        assertEquals(0.5012, Loudness.gainForLufs(-8.0, -14.0), 1e-3)           // loud master: scaled down
        assertEquals(0.05, Loudness.gainForLufs(-80.0 + 100.0, -14.0), 1e-12)   // floor
    }
    @Test fun targets() {
        assertEquals(-14.0, Loudness.target(LoudnessLevel.NORMAL)!!, 0.0); assertNull(Loudness.target(LoudnessLevel.OFF))
    }
    @Test fun glideIsEased() {
        assertEquals(0.2, Loudness.glided(0.2, 1.0, 0.0), 1e-12)
        assertEquals(0.6, Loudness.glided(0.2, 1.0, 1000.0), 1e-12)
        assertEquals(1.0, Loudness.glided(0.2, 1.0, 5000.0), 1e-12)
    }
    @Test fun lruDropsOldest() {
        val b = Loudness.Book()
        for (i in 0 until Loudness.GAINS_MAX + 5) b.remember("t$i", -10.0)
        assertNull(b["t0"]); assertEquals(-10.0, b["t604"]!!, 0.0)
        b.remember("t5", -9.0); b.remember("new", -8.0)
        assertEquals(-9.0, b["t5"]!!, 0.0)
    }
    @Test fun sleepParsing() {
        assertEquals(90, SleepTimer.parseMinutes("90")); assertEquals(90, SleepTimer.parseMinutes("1:30")); assertEquals(90, SleepTimer.parseMinutes("1h 30m"))
        assertEquals(45, SleepTimer.parseMinutes("45 min")); assertNull(SleepTimer.parseMinutes("abc")); assertNull(SleepTimer.parseMinutes(""))
    }
    @Test fun sleepFormatting() {
        assertEquals("4:05", SleepTimer.formatLeft(245_000)); assertEquals("1:02:03", SleepTimer.formatLeft(3_723_000)); assertEquals("0:00", SleepTimer.formatLeft(-5))
        assertEquals(0.5, SleepTimer.fadeLevel(5000), 1e-12); assertEquals(1.0, SleepTimer.fadeLevel(20000), 0.0)
    }
}
