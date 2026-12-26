package com.blutheist.music.backend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class StreamResolverTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()

    private fun info(itag: Int, url: String, clen: Long = 1000) =
        PlayerInfo(VideoInfoLike(title = "t"), listOf(Rendition(itag, "audio/webm; codecs=\"opus\"", 150000, contentLength = clen, url = url)))

    private class FakeApi(val answer: suspend (String, StreamClient) -> PlayerInfo?) : PlayerApi {
        val calls = ConcurrentHashMap<String, AtomicInteger>()
        val resets = AtomicInteger()
        override suspend fun player(videoId: String, client: StreamClient): PlayerInfo? {
            calls.getOrPut(client.name) { AtomicInteger() }.incrementAndGet()
            return answer(videoId, client)
        }
        override suspend fun resetSession() { resets.incrementAndGet() }
    }

    private fun resolver(api: PlayerApi, probe: suspend (String) -> Boolean = { true }, piped: suspend (String) -> String? = { null }, now: () -> Long = System::currentTimeMillis) =
        StreamResolver(api, probe, piped, scope, now)

    @Test fun fastestClientWinsTheRace() = runBlocking {
        val api = FakeApi { _, c -> if (c == StreamClient.VISIONOS) { delay(400); info(251, "https://v/slow") } else info(251, "https://v/${c.name}") }
        val r = resolver(api).resolve("abcdefghijk")
        assertTrue(r.url, r.url == "https://v/IOS" || r.url == "https://v/ANDROID_VR")
    }

    @Test fun clientWhoseUrlFailsTheProbeIsSkipped() = runBlocking {
        val api = FakeApi { _, c -> info(251, "https://v/${c.name}") }
        val r = resolver(api, probe = { it != "https://v/VISIONOS" && it != "https://v/IOS" }).resolve("abcdefghijk")
        assertEquals("https://v/ANDROID_VR", r.url)
    }

    @Test fun answersAreCachedAndSharedInFlight() = runBlocking {
        val api = FakeApi { _, c -> delay(50); info(251, "https://v/${c.name}") }
        val res = resolver(api)
        val x = async { res.resolve("abcdefghijk") }
        val y = async { res.resolve("abcdefghijk") }
        val (a, b) = listOf(x.await(), y.await())
        assertEquals(a, b)
        val callsBefore = api.calls.values.sumOf { it.get() }
        res.resolve("abcdefghijk")
        assertEquals(callsBefore, api.calls.values.sumOf { it.get() })
        assertEquals(a, res.cached("abcdefghijk"))
    }

    @Test fun refreshAsksForTheSameFileAgain() = runBlocking {
        val gen = AtomicInteger()
        val api = FakeApi { _, _ ->
            val n = gen.incrementAndGet()
            // The first answer offers 251 and 140 (251 wins); later ones also offer the higher-ranked 141, which a refresh must ignore.
            val extra = if (n <= 3) Rendition(140, "audio/mp4", 130000, contentLength = 222, url = "https://v/140-$n")
                        else Rendition(141, "audio/mp4", 256000, contentLength = 333, url = "https://v/141-$n")
            PlayerInfo(VideoInfoLike(title = "t"), listOf(Rendition(251, "audio/webm", 150000, contentLength = 111, url = "https://v/251-$n"), extra))
        }
        val res = resolver(api)
        val first = res.resolve("abcdefghijk")
        assertEquals(251, first.itag)
        val again = res.resolve("abcdefghijk", refresh = true)
        assertEquals(251, again.itag)
        assertEquals(111L, again.clen)
        assertTrue(first.url != again.url)
    }

    @Test fun retryStreamForgetsTheSongAndMovesOnToTheNextClient() = runBlocking {
        val api = FakeApi { _, c -> info(251, "https://v/${c.name}") }
        val res = resolver(api)
        res.resolve("abcdefghijk")
        assertTrue(res.cached("abcdefghijk") != null)
        res.retryStream("abcdefghijk")
        assertNull(res.cached("abcdefghijk"))
    }

    @Test fun everyClientFailingResetsTheSessionOnceThenUsesPiped() = runBlocking {
        val api = FakeApi { _, _ -> null }
        val r = resolver(api, piped = { "https://piped/audio" }).resolve("abcdefghijk")
        assertEquals("https://piped/audio", r.url)
        assertEquals("audio/mp4", r.mime)
        assertNull(r.lufs)
        assertEquals(1, api.resets.get())
        assertEquals(2, api.calls["VISIONOS"]!!.get()) // once per round
    }

    @Test fun nothingWorkingIsAnError() = runBlocking {
        val api = FakeApi { _, _ -> null }
        try {
            resolver(api).resolve("abcdefghijk")
            fail("expected an error")
        } catch (e: IOException) {
            assertTrue(e.message!!.isNotEmpty())
        }
    }

    @Test fun expiredEntriesAreResolvedAgain() = runBlocking {
        var t = 1_700_000_000_000L
        val api = FakeApi { _, c -> info(251, "https://v/${c.name}") }
        val res = resolver(api, now = { t })
        res.resolve("abcdefghijk")
        val calls = api.calls.values.sumOf { it.get() }
        t += 11 * 60_000L // past the 10-minute default lifetime of a URL without an expiry
        res.resolve("abcdefghijk")
        assertTrue(api.calls.values.sumOf { it.get() } > calls)
    }

    @Test fun warmingResolvesAheadAndSkipsBadIds() = runBlocking {
        val api = FakeApi { _, c -> info(251, "https://v/${c.name}") }
        val res = resolver(api)
        res.warmStreams(listOf("abcdefghijk", "not-an-id", "bcdefghijkl"))
        repeat(50) { if (res.cached("abcdefghijk") == null || res.cached("bcdefghijkl") == null) delay(100) }
        assertTrue(res.cached("abcdefghijk") != null)
        assertTrue(res.cached("bcdefghijkl") != null)
        assertNull(res.cached("not-an-id"))
    }
}
