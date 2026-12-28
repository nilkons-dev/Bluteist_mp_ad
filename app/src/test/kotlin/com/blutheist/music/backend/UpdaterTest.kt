package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** electron/updater.ts `newerVersion` / `tagFromLocation` (written, not yet run). */
class UpdaterTest {
    @Test fun newer() {
        assertEquals("1.2.0", Updater.newerVersion("v1.2.0", "1.1.9"))
        assertEquals("2.0.1", Updater.newerVersion("2.0.1", "2.0.0"))
        assertNull(Updater.newerVersion("v1.1.9", "1.1.9"))
        assertNull(Updater.newerVersion("v1.0.0", "1.1.9"))
        assertNull(Updater.newerVersion("latest", "1.1.9"))
        assertNull(Updater.newerVersion("v1.2.0", "dev"))
    }

    @Test fun tag() {
        assertEquals("v1.2.0", Updater.tagFromLocation("https://github.com/a/b/releases/tag/v1.2.0"))
        assertEquals("v1.2.0", Updater.tagFromLocation("https://github.com/a/b/releases/tag/v1.2.0/"))
        assertNull(Updater.tagFromLocation("https://github.com/a/b/releases"))
        assertNull(Updater.tagFromLocation(null))
    }
}
