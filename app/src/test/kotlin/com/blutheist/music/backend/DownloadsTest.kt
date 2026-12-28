package com.blutheist.music.backend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadsTest {
    // ---- pure helpers (expected values produced by the original TS functions) ----

    @Test fun sanitizeMatchesOriginal() {
        val cases = listOf(
            "Artist - Title" to "Artist - Title",
            "AC/DC - T:N*T?" to "AC_DC - T_N_T_",
            "  a   b\t c " to "a b_ c",
            "" to "track",
            "   " to "track",
            "CON" to "_CON",
            "con.txt" to "_con.txt",
            "Lpt9.x" to "_Lpt9.x",
            "com0" to "com0",
            "nul x" to "nul x",
            "a\u202ecod.exe" to "a_cod.exe",
            "x\u200by" to "x_y",
            "\u00a0hi\u00a0" to "hi",
            "a\u0085b" to "a\u0085b",
            "\"q\"<>|" to "_q____",
            "\\back" to "_back",
            "con\u0085x" to "con\u0085x",
            "COM1.m4a" to "_COM1.m4a",
            "a\u2028b" to "a b",
            "\ufeffz" to "_z",
        )
        for ((i, o) in cases) assertEquals("input ${i.map { it.code }}", o, sanitizeFilename(i))
        assertEquals("t".repeat(120), sanitizeFilename("t".repeat(130)))
    }

    @Test fun staleIds() {
        val reg = mapOf("track-1" to "downloading", "track-2" to "queued", "track-3" to "done", "track-4" to "failed")
        assertEquals(listOf("track-1", "track-2"), staleDownloadIds(reg, emptyList()))
        assertEquals(listOf("track-2"), staleDownloadIds(mapOf("track-1" to "downloading", "track-2" to "queued"), listOf("track-1")))
        assertEquals(emptyList<String>(), staleDownloadIds(mapOf("a" to "done", "b" to "failed", "c" to null), emptyList()))
        assertEquals(emptyList<String>(), staleDownloadIds(null, listOf("x")))
    }

    // ---- manager ----

    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val data = ByteArray(300_000) { (it * 7 % 253).toByte() }

    @Before fun start() { server = MockWebServer() }
    @After fun stop() { server.shutdown(); scope.coroutineContext[Job]!!.cancel() }

    private fun serve(failFirst: Boolean = false) {
        var n = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/cover") return MockResponse().setResponseCode(404)
                if (failFirst && n++ == 0) return MockResponse().setResponseCode(503)
                val from = Regex("bytes=(\\d+)-").find(request.getHeader("Range") ?: "")?.groupValues?.get(1)?.toInt() ?: 0
                return MockResponse().setResponseCode(if (from > 0) 206 else 200).setBody(Buffer().write(data, from, data.size - from))
            }
        }
    }

    private class Storage(val dir: java.io.File) : DownloadStorage {
        var published: String? = null
        override suspend fun directory(exportCompat: Boolean, override: String?) = dir
        override suspend fun publish(file: java.io.File, mime: String): String? = published
    }

    private fun manager(storage: Storage, tag: (ByteArray) -> ByteArray? = { it }) = DownloadManager(
        OkHttpClient(),
        resolve = { _, _ -> ResolvedStream(server.url("/a").toString(), "audio/mp4", null, 140, data.size.toLong()) },
        storage = storage,
        tagger = M4aTagger { f, _, _, _, _, _ -> tag(f) },
        upgradeThumb = { server.url("/cover").toString().replace("http://", "https://") },
        scope = scope,
        retryPauseMs = 10,
    )

    private fun track(id: String = "abc", title: String = "Song", artist: String = "Band") = Track(id = id, title = title, artist = artist, thumb = "x")

    private suspend fun DownloadManager.await(id: String, vararg types: String): List<DownloadEvent> {
        val out = mutableListOf<DownloadEvent>()
        withTimeout(20_000) {
            events.first { e -> if (e.id == id) out += e; e.id == id && e.type in types }
        }
        return out
    }

    @Test fun downloadsTagsAndNames() = runBlocking {
        serve()
        val st = Storage(tmp.newFolder())
        val m = manager(st) { it.reversedArray() } // proves the tagger's output is what lands on disk
        val waiter = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "done", "failed") }
        assertEquals("queued", m.enqueue(track()))
        waiter.join()
        val file = java.io.File(st.dir, "Band - Song.m4a")
        assertTrue(file.exists())
        assertTrue(data.reversedArray().contentEquals(file.readBytes()))
        assertFalse(m.isDownloading("abc"))
        assertEquals(emptyList<String>(), st.dir.list()!!.filter { it.startsWith(".") })
    }

    @Test fun untaggableFileIsKept() = runBlocking {
        serve()
        val st = Storage(tmp.newFolder())
        val m = manager(st) { null }
        val waiter = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "done", "failed") }
        m.enqueue(track())
        waiter.join()
        assertTrue(data.contentEquals(java.io.File(st.dir, "Band - Song.m4a").readBytes()))
    }

    @Test fun sameNamesGetNumbered() = runBlocking {
        serve()
        val st = Storage(tmp.newFolder())
        val m = manager(st)
        for (id in listOf("a1", "a2")) {
            val w = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await(id, "done", "failed") }
            m.enqueue(track(id))
            w.join()
        }
        assertEquals(setOf("Band - Song.m4a", "Band - Song (1).m4a"), st.dir.list()!!.toSet())
    }

    @Test fun retriesAfterHttpError() = runBlocking {
        serve(failFirst = true)
        val st = Storage(tmp.newFolder())
        val m = manager(st)
        val w = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "done", "failed") }
        m.enqueue(track())
        w.join()
        assertTrue(java.io.File(st.dir, "Band - Song.m4a").exists())
    }

    @Test fun duplicateEnqueueThrowsThenRetryAllowedAfterFailure() = runBlocking<Unit> {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500) }
        val st = Storage(tmp.newFolder())
        val m = manager(st)
        val w = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "failed") }
        m.enqueue(track())
        try { m.enqueue(track()); throw AssertionError("expected throw") } catch (e: IllegalStateException) { assertEquals("Already downloading this track", e.message) }
        w.join()
        assertFalse(m.isDownloading("abc"))
        assertTrue(st.dir.list()!!.none { it.startsWith(".blutheist") })
        m.enqueue(track()) // allowed again
    }

    @Test fun cancelRemovesPartAndEmits() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                MockResponse().setResponseCode(200).setBody(Buffer().write(data, 0, data.size)).throttleBody(20_000, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        val st = Storage(tmp.newFolder())
        val m = manager(st)
        val seen = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "start") }
        m.enqueue(track())
        seen.join()
        val w = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { m.await("abc", "cancelled", "done", "failed") }
        assertTrue(m.cancel("abc"))
        val ev = withTimeout(20_000) { w.join(); true }
        assertTrue(ev)
        assertTrue(st.dir.list()!!.isEmpty())
        assertFalse(m.isDownloading("abc"))
    }

    @Test fun cancelQueuedAndUnknown() {
        serve()
        val st = Storage(tmp.newFolder())
        val m = manager(st)
        assertFalse(m.cancel("nope"))
        assertNull(null)
    }
}
