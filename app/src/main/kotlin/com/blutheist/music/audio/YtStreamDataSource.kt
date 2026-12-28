package com.blutheist.music.audio

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.blutheist.music.backend.ChunkWindow
import com.blutheist.music.backend.LyricsNet
import com.blutheist.music.backend.RangedFetcher
import com.blutheist.music.backend.ResolvedStream
import com.blutheist.music.backend.StreamResolver
import com.blutheist.music.util.LogFailures
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Plays a YouTube song straight from googlevideo, replacing the original's loopback stream proxy. The player opens
 * `blutheist-yt://yt/<videoId>?kbps=<cap>&retry=<token>`; this resolves it to a stream URL, then reads the requested byte range
 * as a window of ranged requests (or, if that cannot start, as one stream). A seek simply opens a new range.
 *
 * A mid-song range must come from the file this URI served before — byte offsets mean nothing in another file. When the
 * rendition changed this fails, and the player reloads at its position on a fresh URI.
 */
@UnstableApi
class YtStreamDataSource(
    private val resolver: StreamResolver,
    private val http: OkHttpClient,
    private val served: MutableMap<String, String>,
) : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var scope: CoroutineScope? = null
    private var window: ChunkWindow? = null
    private var single: Response? = null
    private var singleBody: InputStream? = null
    private var pending: ByteArray = ByteArray(0)
    private var pendingPos = 0
    private var remaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        val u = dataSpec.uri
        uri = u
        transferInitializing(dataSpec)
        val id = u.lastPathSegment ?: throw IOException("no video id in $u")
        val kbps = u.getQueryParameter("kbps")?.toIntOrNull()?.takeIf { it > 0 }
        val position = dataSpec.position
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else dataSpec.length
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + LogFailures).also { this.scope = it }

        try {
            val stream = blocking { resolver.resolve(id, false, kbps) }
            remaining = tryOpenChunked(scope, u.toString(), id, kbps, stream, position, length)
                ?: openSingle(u.toString(), id, kbps, stream, position, length)
        } catch (e: IOException) {
            close()
            throw e
        }
        this.opened = true
        transferStarted(dataSpec)
        return remaining
    }

    /** The chunked path; null when it cannot take the request (nothing has been consumed yet). */
    private fun tryOpenChunked(scope: CoroutineScope, key: String, id: String, kbps: Int?, initial: ResolvedStream, start: Long, length: Long): Long? {
        val fetcher = RangedFetcher(http, initial) { resolver.resolve(id, true, kbps) }
        var end = if (length == Long.MAX_VALUE) Long.MAX_VALUE else start + length - 1
        var total = initial.clen ?: 0L
        val first = try {
            blocking { fetcher.get(start, minOf(end, start + ChunkWindow.FIRST_CHUNK_BYTES - 1)) }
        } catch (e: IOException) {
            return null
        } catch (e: RuntimeException) {
            return null
        }
        if (total == 0L) total = first.total
        if (total == 0L || first.bytes.isEmpty()) return null
        if (start >= total) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        end = minOf(end, total - 1)
        checkIdentity(key, start, fetcher.stream.itag, fetcher.stream.clen ?: total)
        window = ChunkWindow(scope, fetcher, first.bytes, start, end)
        return end - start + 1
    }

    /** One connection from `start` to the end of the range: the path for a server that will not answer ranged pieces. */
    private fun openSingle(key: String, id: String, kbps: Int?, initial: ResolvedStream, start: Long, length: Long): Long {
        var stream = initial
        fun request(s: ResolvedStream): Response {
            val range = if (length == Long.MAX_VALUE) "bytes=$start-" else "bytes=$start-${start + length - 1}"
            return http.newCall(Request.Builder().url(s.url).header("User-Agent", LyricsNet.BROWSER_UA).header("Range", range).build()).execute()
        }
        var response = request(stream)
        // Self-heal: a URL that just went bad gets one more resolution.
        if (response.code == 403) {
            response.close()
            stream = blocking { resolver.resolve(id, true, kbps) }
            response = request(stream)
        }
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw IOException("HTTP $code")
        }
        checkIdentity(key, start, stream.itag, stream.clen)
        single = response
        singleBody = response.body?.byteStream()
        val len = response.body?.contentLength() ?: -1L
        return if (len >= 0) len else C.LENGTH_UNSET.toLong()
    }

    private fun checkIdentity(key: String, start: Long, itag: Int?, clen: Long?) {
        val identity = "${itag ?: "?"}:${clen ?: "?"}"
        synchronized(served) {
            val before = served[key]
            if (start > 0 && before != null && before != identity) throw IOException("rendition changed mid-song, refusing the range")
            served[key] = identity
            while (served.size > SERVED_MAX) served.remove(served.keys.first())
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val body = singleBody
        val read: Int
        if (body != null) {
            val want = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), remaining).toInt()
            read = body.read(buffer, offset, want)
            if (read == -1) return C.RESULT_END_OF_INPUT
        } else {
            while (pendingPos >= pending.size) {
                val next = blocking { window?.next() } ?: return C.RESULT_END_OF_INPUT
                pending = next
                pendingPos = 0
            }
            read = minOf(length, pending.size - pendingPos)
            System.arraycopy(pending, pendingPos, buffer, offset, read)
            pendingPos += read
        }
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        window?.cancel()
        window = null
        singleBody = null
        single?.close()
        single = null
        scope?.cancel()
        scope = null
        pending = ByteArray(0)
        pendingPos = 0
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    /** Runs a suspend call on the loader thread; an interrupt (the player moved on) surfaces as an interrupted-IO error. */
    private fun <T> blocking(block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: InterruptedException) {
        throw InterruptedIOException()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw InterruptedIOException()
    }

    @UnstableApi
    class Factory(private val resolver: StreamResolver, private val http: OkHttpClient) : DataSource.Factory {
        private val served = LinkedHashMap<String, String>()
        override fun createDataSource(): DataSource = YtStreamDataSource(resolver, http, served)
    }

    companion object {
        const val SCHEME = "blutheist-yt"
        private const val SERVED_MAX = 500

        /** The URI the player opens for a song. [retry] gives a reload a fresh URI, so nothing cached under the failed one is reused. */
        fun uriFor(videoId: String, retry: Boolean = false, maxKbps: Int? = null): Uri {
            val b = Uri.Builder().scheme(SCHEME).authority("yt").appendPath(videoId)
            if (maxKbps != null && maxKbps > 0) b.appendQueryParameter("kbps", maxKbps.toString())
            if (retry) b.appendQueryParameter("retry", java.lang.Long.toString(System.currentTimeMillis(), 36))
            return b.build()
        }
    }
}
