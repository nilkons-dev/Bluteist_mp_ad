package com.blutheist.music.ui.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Rules read off components/TopBar.tsx (not a golden run). */
class SearchSuggestTest {
    @Test fun debounceMergeCacheAndClose() = runBlocking {
        val asked = ArrayList<String>()
        val s = SearchSuggest<String, String>(
            this, { asked += it; listOf("$it-1") }, { delay(100); "$it-row" }, { a, r -> a + r }, { it.startsWith("http") },
        )
        s.update("ab", true)
        s.update("abc ", true) // the first timer is dropped
        delay(220)
        assertEquals(listOf("abc"), asked)
        assertEquals(listOf("abc-1"), s.state.value.items)
        delay(150)
        assertEquals(listOf("abc-1", "abc-row"), s.state.value.items)
        s.down(); s.down(); s.down()
        assertEquals(2, s.state.value.active)
        assertEquals("abc-row", s.picked())
        s.update("a", true)
        assertEquals(false, s.state.value.open)
        s.update("abc", true) // cached: no new request, at once
        assertEquals(2, s.state.value.items.size)
        assertEquals(1, asked.size)
        s.update("xyz", true)
        delay(180)
        s.close()
        delay(150)
        assertEquals(false, s.state.value.open)
        s.update("http://x", true)
        assertEquals(0, s.state.value.items.size)
        assertEquals(true, SearchSuggest.historyOpen(true, false, 1, "  "))
    }
}
