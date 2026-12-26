package com.blutheist.music.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One answered byte range: its bytes, the file's total size (0 = unknown) and the Content-Type the server named. */
class Chunk(val bytes: ByteArray, val total: Long, val mime: String)

/**
 * The song is fetched as many small ranged requests, several at once, and handed to the player in order (serveChunked of the
 * original stream proxy). One long connection is throttled by the server and a stall in it stalls the song; a window of short
 * requests uses the whole link, starts playing after the first 256 KiB, and a failed piece is simply asked for again.
 */
class RangedFetcher(
    http: OkHttpClient,
    initial: ResolvedStream,
    /** A fresh resolution of the same file, for a URL that expired (HTTP 403). */
    private val reresolve: suspend () -> ResolvedStream,
) {
    private val http = http.newBuilder().callTimeout(CHUNK_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    @Volatile var stream: ResolvedStream = initial
        private set

    /** Bytes `a..b` (inclusive). Three tries; an expired URL is re-resolved once; any other failure waits 200 ms × try. */
    suspend fun get(a: Long, b: Long): Chunk {
        var last: Exception = IOException("chunk failed")
        for (attempt in 0 until ATTEMPTS) {
            try {
                val request = Request.Builder().url(stream.url).header("User-Agent", LyricsNet.BROWSER_UA).header("Range", "bytes=$a-$b").build()
                var expired = false
                val chunk = http.newCall(request).awaitResponse().use { r ->
                    if (r.code == 403 && attempt < ATTEMPTS - 1) {
                        expired = true
                        null
                    } else {
                        if (r.code != 206 && !(r.code == 200 && a == 0L)) throw IOException("HTTP ${r.code}")
                        val bytes = r.body?.bytes() ?: ByteArray(0)
                        val range = r.header("Content-Range")
                        val total = if (range != null) CONTENT_RANGE_TOTAL.find(range)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        else if (r.code == 200) bytes.size.toLong() else 0L
                        Chunk(bytes, total, r.header("Content-Type").orEmpty())
                    }
                }
                if (chunk != null) return chunk
                if (expired) {
                    stream = reresolve() // an expired URL: one fresh resolution
                    continue
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                delay(200L * (attempt + 1))
            }
        }
        throw last
    }

    companion object {
        const val ATTEMPTS = 3
        const val CHUNK_TIMEOUT_MS = 30_000L
        private val CONTENT_RANGE_TOTAL = Regex("/(\\d+)$")
    }
}

/**
 * The ordered, pre-fetching stream of one request's bytes `start..end` (inclusive): the first piece is already in hand, up to
 * [ahead] pieces of [chunkBytes] are in flight, and [next] hands them over in order.
 */
class ChunkWindow(
    private val scope: CoroutineScope,
    private val fetcher: RangedFetcher,
    first: ByteArray,
    start: Long,
    private val end: Long,
    private val ahead: Int = CHUNK_AHEAD,
    private val chunkBytes: Long = CHUNK_BYTES,
) {
    private val jobs = ArrayDeque<Deferred<ByteArray>>()
    private var nextStart: Long

    init {
        val used = first.copyOfRange(0, minOf(first.size.toLong(), end - start + 1).toInt())
        jobs.addLast(CompletableDeferredOf(used))
        nextStart = start + used.size
    }

    private fun launch() {
        while (jobs.size < ahead && nextStart <= end) {
            val a = nextStart
            val b = minOf(end, a + chunkBytes - 1)
            nextStart = b + 1
            jobs.addLast(scope.async { fetcher.get(a, b).bytes })
        }
    }

    /** The next piece in order, or null when the whole range has been handed over. Throws if a piece could not be fetched. */
    suspend fun next(): ByteArray? {
        launch()
        val job = jobs.removeFirstOrNull() ?: return null
        launch()
        return job.await()
    }

    fun cancel() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    private fun CompletableDeferredOf(value: ByteArray): Deferred<ByteArray> =
        kotlinx.coroutines.CompletableDeferred<ByteArray>().also { it.complete(value) }

    companion object {
        const val FIRST_CHUNK_BYTES = 262_144L
        const val CHUNK_BYTES = 1_048_576L
        const val CHUNK_AHEAD = 4
    }
}
