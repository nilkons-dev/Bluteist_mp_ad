package com.blutheist.music.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchSectionsTest {
    @Test
    fun groupsTheAllTab() {
        val rows = listOf("top" to null, "track" to null, "browse" to "album", "browse" to "artist", "track" to null, "browse" to "podcast")
        assertEquals(
            listOf("Songs" to listOf(1, 4), "Artists" to listOf(3), "Albums" to listOf(2)),
            SearchSections.of(rows, "all"),
        )
        assertEquals(listOf("" to listOf(0, 1, 2, 3, 4, 5)), SearchSections.of(rows, "songs"))
    }
}
