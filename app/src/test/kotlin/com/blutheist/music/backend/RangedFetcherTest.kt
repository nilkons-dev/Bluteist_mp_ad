package com.blutheist.music.backend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RangedFetcherTest {
    private lateinit var server: MockWebServer
    private val file = ByteArray(5_000) { (it * 31 % 251).toByte() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun start() { server = MockWebServer() }
    @After fun stop() { server.shutdown(); scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel() }

    private fun serveRanges(expiredPath: String? = null, counter: AtomicInteger? = null) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                counter?.incrementAndGet()
                if (expiredPath != null && request.path == expiredPath) return MockResponse().setResponseCode(403)
                val m = Regex("bytes=(\\d+)-(\\d*)").find(request.getHeader("Range") ?: "") ?: return MockResponse().setResponseCode(400)
                val a = m.groupValues[1].toInt()
                val b = minOf(m.groupValues[2].ifEmpty { "${file.size - 1}" }.toInt(), file.size - 1)
                if (a >= file.size) return MockResponse().setResponseCode(416)
                return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${file.size}").setHeader("Content-Type", "audio/webm")
                    .setBody(Buffer().write(file, a, b - a + 1))
            }
        }
    }

    private fun stream(path: String) = ResolvedStream(server.url(path).toString(), "audio/webm", null, 251, file.size.toLong())

    @Test fun getsARangeAndReadsTheTotal() = runBlocking {
        serveRanges()
        val f = RangedFetcher(OkHttpClient(), stream("/a")) { stream("/a") }
        val c = f.get(100, 199)
        assertArrayEquals(file.copyOfRange(100, 200), c.bytes)
        assertEquals(file.size.toLong(), c.total)
        assertEquals("audio/webm", c.mime)
    }

    @Test fun anExpiredUrlIsResolvedAgainOnce() = runBlocking {
        serveRanges(expiredPath = "/old")
        val resolved = AtomicInteger()
        val f = RangedFetcher(OkHttpClient(), stream("/old")) { resolved.incrementAndGet(); stream("/new") }
        val c = f.get(0, 99)
        assertArrayEquals(file.copyOfRange(0, 100), c.bytes)
        assertEquals(1, resolved.get())
        assertTrue(f.stream.url.endsWith("/new"))
    }

    @Test fun windowDeliversTheWholeRangeInOrder() = runBlocking {
        serveRanges()
        val f = RangedFetcher(OkHttpClient(), stream("/a")) { stream("/a") }
        val first = f.get(1000, 1255)
        val w = ChunkWindow(scope, f, first.bytes, 1000, 4_999, ahead = 3, chunkBytes = 700)
        val out = java.io.ByteArrayOutputStream()
        while (true) out.write(w.next() ?: break)
        assertArrayEquals(file.copyOfRange(1000, 5000), out.toByteArray())
    }

    @Test fun windowStopsAtTheRequestedEnd() = runBlocking {
        serveRanges()
        val f = RangedFetcher(OkHttpClient(), stream("/a")) { stream("/a") }
        val first = f.get(0, 255)
        val w = ChunkWindow(scope, f, first.bytes, 0, 999, ahead = 2, chunkBytes = 300)
        val out = java.io.ByteArrayOutputStream()
        while (true) out.write(w.next() ?: break)
        assertArrayEquals(file.copyOfRange(0, 1000), out.toByteArray())
    }

    @Test fun aPersistentFailureSurfaces() = runBlocking {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500) }
        val f = RangedFetcher(OkHttpClient(), stream("/a")) { stream("/a") }
        try { f.get(0, 10); throw AssertionError("expected failure") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("500")) }
    }
}
