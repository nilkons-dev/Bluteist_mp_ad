package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class YtVideoTest {
    private fun ok() = VideoInfoLike(title = " Song ", author = "Artist - Topic", channelId = "UC123", durationSec = 200.5, thumbnailUrl = "https://t/x.jpg", playabilityStatus = "OK")
    private fun failure(info: VideoInfoLike?): String = try { YtVideo.trackFromVideoInfo(info, "abcdefghijk"); fail("expected failure"); "" } catch (e: VideoUnavailableException) { e.message!! }

    @Test fun shapesAPlayerResponseIntoATrack() {
        val t = YtVideo.trackFromVideoInfo(ok(), "abcdefghijk")
        assertEquals("Song", t.title)
        assertEquals("Artist", t.artist)
        assertEquals("UC123", t.artistId)
        assertEquals(201, t.duration)
        assertEquals("https://t/x.jpg", t.thumb)
    }

    @Test fun fallbacks() {
        val t = YtVideo.trackFromVideoInfo(VideoInfoLike(title = "T", channelId = "xyz"), "abcdefghijk")
        assertEquals("Unknown artist", t.artist)
        assertNull(t.artistId)
        assertEquals(0, t.duration)
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", t.thumb)
    }

    @Test fun refusals() {
        assertEquals("This video isn't available.", failure(null))
        assertEquals("Gone.", failure(VideoInfoLike(playabilityReason = " Gone. ")))
        assertEquals("Private.", failure(ok().copy(playabilityStatus = "LOGIN_REQUIRED", playabilityReason = "Private.")))
        assertEquals("This video can't be played.", failure(ok().copy(playabilityStatus = "ERROR")))
        assertEquals("Live streams can't be played as songs.", failure(ok().copy(isLive = true)))
        assertEquals("This video hasn't started yet.", failure(ok().copy(isUpcoming = true)))
    }

    @Test fun offlineLiveAndContentCheckAreAllowed() {
        YtVideo.trackFromVideoInfo(ok().copy(playabilityStatus = "LIVE_STREAM_OFFLINE"), "abcdefghijk")
        YtVideo.trackFromVideoInfo(ok().copy(playabilityStatus = "CONTENT_CHECK_REQUIRED"), "abcdefghijk")
    }

    @Test fun videoIds() {
        assertTrue(YtVideo.VIDEO_ID.matches("abc_DEF-123"))
        assertTrue(!YtVideo.VIDEO_ID.matches("abc_DEF-123\n"))
        assertTrue(!YtVideo.VIDEO_ID.matches("short"))
    }
}
