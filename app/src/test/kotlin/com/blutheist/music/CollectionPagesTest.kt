package com.blutheist.music

import com.blutheist.music.backend.Track
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.CollectionPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionPagesTest {
    private fun t(id: String, artist: String, artistId: String? = null, duration: Int = 100) =
        Track(id = id, title = id, artist = artist, artistId = artistId, duration = duration)

    @Test fun wallRepeatsDistinctCovers() {
        assertEquals(listOf("a", "b", "a"), CollectionPages.wallCovers(listOf("a", null, "", "b", "a"), 3))
        assertTrue(CollectionPages.wallCovers(listOf(null, ""), 4).isEmpty())
    }

    @Test fun factsNameTheShortestCreditAndNeedThreeSongs() {
        val f = CollectionPages.collectionFacts(listOf(t("1", "The Weeknd, Daft Punk", "w"), t("2", "The Weeknd", "w"), t("3", "The Weeknd", "w")))
        assertEquals("3 songs", f.songs)
        assertEquals("5 min", f.length)
        assertEquals("The Weeknd", f.topArtist?.name)
        assertNull(CollectionPages.collectionFacts(listOf(t("1", "A", duration = 0))).topArtist)
    }

    @Test fun openRow() {
        assertTrue(CollectionPages.rowIsOpen("__liked__", "liked", null, View(ViewName.LIBRARY, "liked")))
        assertTrue(CollectionPages.rowIsOpen("p", "playlist", "x", View(ViewName.ARTIST, "x")))
    }
}
