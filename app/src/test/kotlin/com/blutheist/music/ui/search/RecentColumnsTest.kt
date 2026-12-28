package com.blutheist.music.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentColumnsTest {
    @Test
    fun columns() {
        assertEquals(emptyList<List<Int>>(), RecentColumns.of(0))
        assertEquals(listOf(listOf(0), listOf(1)), RecentColumns.of(2))
        assertEquals(listOf(listOf(0, 2), listOf(1)), RecentColumns.of(3))
        assertEquals(listOf(listOf(0, 2), listOf(1, 3), listOf(4, 5), listOf(6)), RecentColumns.of(7))
    }
}
