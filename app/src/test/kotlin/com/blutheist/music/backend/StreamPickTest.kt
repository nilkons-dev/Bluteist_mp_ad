package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from tests/format-pick.test.mjs. */
class StreamPickTest {
    private fun mk(itag: Int, mime: String, bitrate: Int, avg: Int? = null, clen: Long? = null, drc: Boolean = false, original: Boolean? = null, url: String = "https://example/$itag") =
        Rendition(itag, mime, bitrate, avg, clen, drc, original, url, -7.65, 6.35)

    private val aac5 = "audio/mp4; codecs=\"mp4a.40.5\""
    private val aac2 = "audio/mp4; codecs=\"mp4a.40.2\""
    private val opus = "audio/webm; codecs=\"opus\""
    private val set = listOf(mk(139, aac5, 50213), mk(140, aac2, 130613), mk(249, opus, 60224), mk(250, opus, 78320), mk(251, opus, 151105))

    @Test fun streamingPicksOpus251() {
        val p = StreamPick.pickAudio(set)!!
        assertEquals("https://example/251", p.url)
        assertTrue(p.mime.contains("webm"))
        assertEquals(-7.65, p.lufs!!, 0.0)
    }

    @Test fun downloadsKeepMp4() {
        val p = StreamPick.pickAudio(set, mp4Only = true)!!
        assertEquals("https://example/140", p.url)
        assertTrue(p.mime.contains("mp4"))
    }

    @Test fun aac141OutranksOpus251() {
        val all = set + mk(141, aac2, 256000)
        assertEquals("https://example/141", StreamPick.pickAudio(all)!!.url)
        assertEquals("https://example/141", StreamPick.pickAudio(all, mp4Only = true)!!.url)
    }

    @Test fun lowCeilingPicksOpus249OverHeAac() = assertEquals("https://example/249", StreamPick.pickAudio(set, maxKbps = 64)!!.url)
    @Test fun ceilingWithNothingUnderCapStillStreamsTheBest() = assertEquals("https://example/251", StreamPick.pickAudio(set, maxKbps = 10)!!.url)

    @Test fun mp4OnlyFallsBackWhenNoMp4() {
        val webm = listOf(mk(249, opus, 60224), mk(251, opus, 151105))
        assertEquals("https://example/251", StreamPick.pickAudio(webm, mp4Only = true)!!.url)
    }

    @Test fun unknownItagsOrderByBitrate() =
        assertEquals("https://example/999", StreamPick.pickAudio(listOf(mk(998, opus, 90000), mk(999, opus, 200000)))!!.url)

    @Test fun lufs() {
        assertEquals(-10.66, StreamPick.formatLufs(-10.66, 3.34)!!, 0.0)
        assertEquals(3.34 - 14, StreamPick.formatLufs(null, 3.34)!!, 0.0)
        assertNull(StreamPick.formatLufs(null, null))
        assertNull(StreamPick.formatLufs(Double.NaN, Double.POSITIVE_INFINITY))
    }

    @Test fun averageBitrateDecidesUnderACeiling() {
        assertEquals("https://example/140", StreamPick.pickAudio(set, maxKbps = 128, mp4Only = true)!!.url)
        val withAvg = listOf(mk(139, aac5, 50213, avg = 48000), mk(140, aac2, 145000, avg = 129000))
        assertEquals("https://example/140", StreamPick.pickAudio(withAvg, maxKbps = 128, mp4Only = true)!!.url)
    }

    @Test fun plainTrackBeatsDrcAndDubbedCopies() {
        val copies = listOf(
            mk(251, opus, 160000, drc = true, url = "https://example/251-drc"),
            mk(251, opus, 158000, original = false, url = "https://example/251-dub"),
            mk(251, opus, 151105, original = true, url = "https://example/251-plain"),
        )
        assertEquals("https://example/251-plain", StreamPick.pickAudio(copies)!!.url)
    }

    @Test fun pinnedFileWinsAndAMissingOneFallsBack() {
        val two = listOf(mk(140, aac2, 130613, clen = 3_400_000), mk(251, opus, 151105, clen = 3_900_000))
        val first = StreamPick.pickAudio(two)!!
        assertEquals(251, first.itag)
        assertEquals(3_900_000L, first.clen)
        assertEquals("https://example/140", StreamPick.pickAudio(two, pin = Pin(140, 3_400_000))!!.url)
        assertEquals("https://example/251", StreamPick.pickAudio(two, maxKbps = 64, pin = Pin(251, 3_900_000))!!.url)
        val gone = StreamPick.pickAudio(two, pin = Pin(251, 1234))!!
        assertEquals("https://example/251", gone.url)
        assertEquals(3_900_000L, gone.clen)
        assertEquals(251, StreamPick.pickAudio(two, pin = Pin(999))!!.itag)
    }

    @Test fun noRenditionsIsNull() = assertNull(StreamPick.pickAudio(emptyList()))

    @Test fun urlIsReusedUntilShortlyBeforeItsExpiry() {
        val now = 1_700_000_000_000L
        fun at(s: Long) = (now + s * 1000) / 1000
        assertEquals(6 * 3600_000L - 5 * 60_000L, StreamPick.streamTtlMs("https://rr1.googlevideo.com/videoplayback?expire=${at(6 * 3600)}&itag=251", now))
        assertEquals(3600_000L - 5 * 60_000L, StreamPick.streamTtlMs("https://rr1.googlevideo.com/videoplayback/expire/${at(3600)}/itag/251", now))
        assertEquals(0L, StreamPick.streamTtlMs("https://x/videoplayback?expire=${at(60)}", now))
        assertEquals(6 * 3600_000L, StreamPick.streamTtlMs("https://x/videoplayback?expire=${at(30 * 3600)}", now))
        assertEquals(10 * 60_000L, StreamPick.streamTtlMs("https://pipedproxy.example/audio.m4a", now))
    }
}
