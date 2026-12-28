package com.blutheist.music.audio

import android.content.Context
import com.blutheist.music.backend.LocalLibrary
import com.blutheist.music.backend.LyricsNet
import com.blutheist.music.backend.StreamResolver
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.awaitResponse
import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.util.LogFailures
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The song's shared analysis (src/lib/analysis.ts `analyseTrack`): one download, one decode (22.05 kHz; 11.025 kHz past 10 min),
 * the measuring in Rust. One runs at a time; only the newest [MAX_WAITING] requests wait (older ones resolve null). Failures are
 * not cached, so a later request retries. The downloaded file goes to the cache dir and is deleted right after the decode.
 */
/**
 * The scheduling half of `analyseTrack`: a cache (LRU), shared jobs, one running at a time, only the newest [MAX_WAITING] waiting.
 * Pure Kotlin so it is unit-tested; [run] does the actual download + decode + measuring.
 */
class AnalysisQueue(
    private val run: suspend (Track) -> TrackAnalysis?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + LogFailures),
) : TrackAnalyser {
    private class Job(val track: Track) { val result = CompletableDeferred<TrackAnalysis?>() }

    private val lock = Any()
    private val results = object : LinkedHashMap<String, TrackAnalysis>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackAnalysis>?) = size > MAX_CACHE
    }
    private val jobs = HashMap<String, Job>()
    private val waiting = ArrayList<Job>()
    private var draining = false

    override fun peek(id: String): TrackAnalysis? = synchronized(lock) { results[id] }

    override suspend fun analyse(track: Track): TrackAnalysis? {
        val job: Job
        synchronized(lock) {
            results[track.id]?.let { return it }
            // Only with a known length: the decode is held in memory, and hour-long mixes would cost hundreds of MB.
            if (track.duration !in 10..20 * 60) return null
            val live = jobs[track.id]
            if (live != null) {
                // Asked again: it counts as new, so it outlives older waiting requests.
                if (waiting.remove(live)) waiting.add(live)
                job = live
            } else {
                job = Job(track)
                jobs[track.id] = job
                waiting.add(job)
                while (waiting.size > MAX_WAITING) settle(waiting.removeAt(0), null)
            }
        }
        drain()
        return job.result.await()
    }

    private fun settle(job: Job, result: TrackAnalysis?) {
        synchronized(lock) {
            if (jobs[job.track.id] === job) jobs.remove(job.track.id)
            if (result != null) results[job.track.id] = result
        }
        job.result.complete(result)
    }

    private fun drain() {
        synchronized(lock) {
            if (draining) return
            draining = true
        }
        scope.launch {
            try {
                while (true) {
                    val job = synchronized(lock) { if (waiting.isEmpty()) null else waiting.removeAt(0) } ?: break
                    val r = try { run(job.track) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } // best-effort
                    settle(job, r)
                }
            } finally {
                synchronized(lock) { draining = false }
                // A request that arrived between the last check and the flag reset must not be stranded.
                if (synchronized(lock) { waiting.isNotEmpty() }) drain()
            }
        }
    }

    companion object {
        const val MAX_WAITING = 3
        const val MAX_CACHE = 400
    }
}

/** The real analyser: download (or open the local file), decode, measure in Rust, behind an [AnalysisQueue]. */
class MediaAnalyser(
    private val context: Context,
    private val http: OkHttpClient,
    private val resolver: StreamResolver,
    private val localLibrary: LocalLibrary,
    private val streamKbps: () -> Int?,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + LogFailures),
    /** A downloaded song is decoded from its file, not fetched again. */
    private val downloadedPath: (String) -> String? = { null },
) : TrackAnalyser {
    private val queue = AnalysisQueue(::run, scope)
    override fun peek(id: String) = queue.peek(id)
    override suspend fun analyse(track: Track) = queue.analyse(track)

    private suspend fun run(track: Track): TrackAnalysis? {
        val rate = if (track.duration > 600) 11025 else 22050
        val temp = File(File(context.cacheDir, "analysis").apply { mkdirs() }, UUID.randomUUID().toString())
        try {
            val path = sourceFile(track, temp) ?: return null
            val pcm = withContext(Dispatchers.Default) { PcmDecoder.decode(context, path, rate, track.duration) } ?: return null
            val out = withContext(Dispatchers.Default) { NativeBridge.analyse(pcm.left.bytes, pcm.right?.bytes, pcm.frames, pcm.rate) } ?: return null
            return fromNative(out)
        } finally {
            temp.delete()
        }
    }

    /** The file to decode: a local song in place, a stream downloaded (ranged, like the player's) into [temp]. */
    private suspend fun sourceFile(track: Track, temp: File): String? {
        if (track.id.startsWith("local:")) {
            val path = localLibrary.localStreamPath(track.id) ?: return null
            if (path.startsWith("/") && File(path).length() > MAX_BYTES) return null
            return path
        }
        downloadedPath(track.id)?.let { return it }
        val stream = try { resolver.resolve(track.id, false, streamKbps(), true) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val request = Request.Builder().url(stream.url).header("User-Agent", LyricsNet.BROWSER_UA).header("Range", "bytes=0-").build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).awaitResponse().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null) return@use null
                // Give up before downloading: the whole file is decoded in memory.
                if (body.contentLength() > MAX_BYTES) return@use null
                var size = 0L
                temp.outputStream().use { o ->
                    body.byteStream().use { i ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = i.read(buf)
                            if (n < 0) break
                            size += n
                            if (size > MAX_BYTES) return@use null // ...and while downloading, when no length (or a wrong one) was announced
                            o.write(buf, 0, n)
                        }
                    }
                }
                temp.absolutePath
            }
        }
    }

    companion object {
        const val MAX_BYTES = 150L * 1024 * 1024

        /** NativeBridge.analyse's array (NaN = none) as a [TrackAnalysis]. */
        fun fromNative(a: DoubleArray): TrackAnalysis {
            fun n(v: Double) = if (v.isNaN()) null else v
            fun grid(bpm: Double, at: Double) = if (bpm.isNaN() || at.isNaN()) null else BeatGrid(bpm, at)
            return TrackAnalysis(a[0], a[1], n(a[2]), n(a[3]), grid(a[4], a[5]), grid(a[6], a[7]))
        }
    }
}
