package com.blutheist.music.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values worked out by hand from views/SettingsView.tsx. */
class SettingsModelTest {
    @Test fun categories() {
        assertEquals(0, SettingsModel.indexOf(null))
        assertEquals(0, SettingsModel.indexOf("nope"))
        assertEquals(2, SettingsModel.indexOf("sound"))
    }

    @Test fun search() {
        val rows = listOf("Crossfade Blend the end", "Skip silence")
        assertEquals(listOf(0, 1), SettingsModel.shown("", "Playback", "Transitions", rows))
        assertEquals(listOf(0, 1), SettingsModel.shown("playb", "Playback", "Transitions", rows))
        assertEquals(listOf(0, 1), SettingsModel.shown("TRANS", "Playback", "Transitions", rows))
        assertEquals(listOf(1), SettingsModel.shown(" silence ", "Playback", "Transitions", rows))
        assertEquals(emptyList<Int>(), SettingsModel.shown("zzz", "Playback", null, rows))
    }

    @Test fun readings() {
        assertEquals("1x", SettingsModel.speed(1.0))
        assertEquals("1.5x", SettingsModel.speed(1.5))
        assertEquals("1.75x", SettingsModel.speed(1.75))
        assertEquals("0.55x", SettingsModel.speed(0.55))
        assertEquals("Off", SettingsModel.fade(0.0, false))
        assertEquals("Auto", SettingsModel.fade(0.0, true))
        assertEquals("12s", SettingsModel.fade(12.0, false))
    }

    @Test fun slider() {
        val m = SettingsModel.marks(0.5, 2.0, 0.05, 0.25, 1.0, 1.25)
        assertEquals(31, m.size)
        assertEquals(SettingsModel.Stop.ORIGIN, m[10].kind)
        assertEquals(SettingsModel.Stop.MAJOR, m[15].kind)
        assertEquals(true, m[15].on)
        assertEquals(1, m.count { it.on })
        assertEquals(1.05, SettingsModel.valueAt((0.55f / 1.5f), 0.5, 2.0, 0.05), 1e-9)
        assertEquals(-3.0, SettingsModel.valueAt(-1f, -3.0, 3.0, 0.25), 1e-9)
        assertEquals(12.0, SettingsModel.valueAt(2f, 0.0, 12.0, 1.0), 1e-9)
    }
}
