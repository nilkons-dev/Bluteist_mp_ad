package com.blutheist.music.backend

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Only the parts that never touch the Rust parsers (the JVM test has no native library): empty-query short-circuits,
 * duration batching and caching, link resolution order/fatal-stop, cache eviction. The parse paths are golden-tested in Rust.
 */
class MusicServiceTest {
    private class FakePlayers(val byClient: (StreamClient) -> PlayerInfo?) : PlayerApi {
        val calls = ArrayList<Pair<String, StreamClient>>()
        override suspend fun player(videoId: String, client: StreamClient): PlayerInfo? {
            synchronized(calls) { calls.add(videoId to client) }
            return byClient(client)
        }
        override suspend fun resetSession() {}
    }

    private fun info(title: String? = "Song", dur: Double? = 200.4, status: String? = "OK", reason: String? = null) =
        PlayerInfo(VideoInfoLike(title = title, author = "Artist - Topic", durationSec = dur, playabilityStatus = status, playabilityReason = reason), emptyList())

    private fun svc(players: PlayerApi) = MusicService(InnerTube(baseUrl = "http://127.0.0.1:1"), InnerTube(baseUrl = "http://127.0.0.1:1"), players, country = "US", retryDelayMs = 1)

    @Test fun emptyQueriesNeverTouchTheNetwork() = runBlocking {
        val s = svc(FakePlayers { null })
        assertEquals(0, s.searchPage("   ", "all").getValue("rows").jsonArray.size)
        assertEquals(0, s.getSuggestions("").getValue("items").jsonArray.size)
        assertEquals(0, s.searchAll(" ").getValue("songs").jsonArray.size)
    }

    @Test fun durationsAreRoundedCachedAndBounded() = runBlocking {
        val p = FakePlayers { info(dur = 200.5) }
        val s = svc(p)
        val ids = (1..70).map { "id%09d".format(it) }
        val first = s.enrichDurations(ids)
        assertEquals(60, first.size) // at most 60 uncached ids per call
        assertEquals(201, first.getValue(ids[0]))
        assertEquals(60, p.calls.size)
        s.enrichDurations(ids.take(60))
        assertEquals(60, p.calls.size) // cached
    }

    @Test fun linkTriesClientsInOrderAndStopsOnFatalReason() = runBlocking {
        val p = FakePlayers { c -> if (c == StreamClient.WEB) info() else info(title = null, status = "UNPLAYABLE", reason = "boom") }
        val t = svc(p).resolveVideo("abcdefghijk")
        assertEquals("Song", t.title)
        assertEquals(listOf(StreamClient.VISIONOS, StreamClient.IOS, StreamClient.WEB), p.calls.map { it.second })

        val fatal = FakePlayers { info(title = null, reason = "This video is private") }
        try { svc(fatal).resolveVideo("abcdefghijk"); fail() } catch (e: VideoUnavailableException) { assertEquals("This video is private", e.message) }
        assertEquals(1, fatal.calls.size)
    }

    @Test fun invalidLinkAndTotalFailure() = runBlocking {
        try { svc(FakePlayers { null }).resolveVideo("short"); fail() } catch (e: VideoUnavailableException) { assertEquals("That doesn't look like a valid song link.", e.message) }
        val p = FakePlayers { throw java.io.IOException("net") }
        try { svc(p).resolveVideo("abcdefghijk"); fail() } catch (e: VideoUnavailableException) {
            assertEquals("Couldn't load that video. Check your connection and the link, then try again.", e.message)
        }
        assertEquals(4, p.calls.size)
    }

    @Test fun localGainWithoutLibraryIsNull() = runBlocking {
        assertNull(svc(FakePlayers { null }).localGainDb("local:abc"))
        assertNull(svc(FakePlayers { null }).localGainDb("yt1"))
    }

    @Test fun evictionKeepsNewest() {
        val m = LinkedHashMap<String, Int>()
        for (i in 1..5) { m["k$i"] = i; evictOldest(m, 3) }
        assertEquals(listOf("k3", "k4", "k5"), m.keys.toList())
        assertTrue(m.size == 3)
    }

    @Test fun lyricsCacheMissesRetryAfterTenMinutes() = runBlocking {
        var now = 0L
        var calls = 0
        var answer: FetchedLyrics? = null
        val s = MusicService(InnerTube(baseUrl = "http://127.0.0.1:1"), InnerTube(baseUrl = "http://127.0.0.1:1"), FakePlayers { null }, country = "US",
            lyricSweep = { _, _ -> calls++; answer }, clock = { now })
        assertNull(s.getLyrics("abcdefghijk", "T", "Artist", null, 200.0))
        assertNull(s.getLyrics("abcdefghijk", "T", "Artist", null, 200.0))
        assertEquals(1, calls) // the miss is cached
        now = 10 * 60 * 1000L + 1
        answer = FetchedLyrics("src", true, listOf(LyricLine(1.0, "x")), null)
        assertEquals("src", s.getLyrics("abcdefghijk", "T", "Artist", null, 200.0)?.source)
        assertEquals(2, calls)
        s.getLyrics("abcdefghijk", "T", "Artist", null, 200.0)
        assertEquals(2, calls) // word-synced answers stay cached
        assertNull(s.getLyrics("", "T", "A", null, 1.0))
    }
}
