package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeListLinkTest {
    private fun parse(s: String) = YouTubeListLink.parse(s)

    @Test fun mixLinks() {
        val a = parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ&start_radio=1")!!
        assertTrue(a.isMix)
        assertEquals("dQw4w9WgXcQ", a.videoId)
        assertEquals("dQw4w9WgXcQ", parse("https://youtu.be/dQw4w9WgXcQ?list=RDdQw4w9WgXcQ&si=x")!!.videoId)
        assertEquals("dQw4w9WgXcQ", parse("music.youtube.com/playlist?list=RDAMVMdQw4w9WgXcQ")!!.seedVideoId)
        assertNull(parse("https://youtube.com/playlist?list=RDMM")!!.seedVideoId)
    }

    @Test fun playlistLinks() {
        assertFalse(parse("https://music.youtube.com/playlist?list=PLabcdefghij&si=1")!!.isMix)
        assertFalse(parse("https://music.youtube.com/playlist?list=RDCLAK5uy_abcdefg")!!.isMix)
        assertTrue(parse("https://music.youtube.com/playlist?list=LM")!!.isPrivate)
    }

    @Test fun otherText() {
        assertNull(parse("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?list=PLabc"))
        assertNull(parse("https://evilyoutube.com/playlist?list=PLabcdefghij"))
        assertNull(parse("Tame Impala - Let It Happen"))
        assertNull(parse("https://youtube.com/playlist?list=PL1\nArtist - Song"))
    }
}
