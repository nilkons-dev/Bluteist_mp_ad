package com.blutheist.music.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRestoreTest {
    @Test fun onlyNamedStoresReloadAndOldSequencesAreIgnored() {
        val seen = ArrayList<String>()
        val restore = SyncRestore(mapOf("library" to { seen.add("library") }, "settings" to { error("broken") }, "recent-searches" to { seen.add("recents") }))
        restore.apply(listOf("settings", "library", "listening-history", "unknown"), 2)
        restore.apply(listOf("recent-searches"), 2)
        restore.apply(listOf("recent-searches"), 1)
        assertEquals(listOf("library"), seen)
        assertEquals(1, restore.statsVersion.value)
    }
}
