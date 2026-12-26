package com.blutheist.music.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Download manager — port of electron/downloads.ts. A real queue:
 *  - enqueue(): one door; a track already saved, queued or running is left alone
 *  - at most [MAX_CONCURRENT] transfers at once
 *  - bytes land in a hidden ".blutheist-<id>.part" that takes the song's name only when complete; a stall,
 *    an HTTP error or an early end resumes from the bytes on disk on a fresh URL (same rendition) or starts over
 *  - cancel() aborts a running transfer (partial removed) or dequeues
 *  - an M4A gets title/artist/album/cover written into it before it takes its name (untaggable files are kept untagged)
 *  - lifecycle + progress events stream out of [events]
 *
 * Android differences (deliberate, see HANDOFF): the folder comes from [DownloadStorage] (app-specific storage, no
 * MANAGE_EXTERNAL_STORAGE); "export compatible" publishes the finished file into the shared Music library via MediaStore.
 */
data class DownloadEvent(
    val type: String, // queued | start | progress | done | failed | cancelled
    val id: String,
    val downloaded: Long? = null,
    val total: Long? = null,
    val path: String? = null,
    val reason: String? = null,
)

data class DownloadSnapshot(val id: String, val phase: String, val downloaded: Long? = null, val total: Long? = null, val reason: String? = null)

/** Where finished downloads live. */
interface DownloadStorage {
    /** Directory for in-progress and finished files. */
    suspend fun directory(exportCompat: Boolean, override: String?): File

    /** Make a finished file visible to other apps; returns its new location (a content URI) or null when it stays where it is. */
    suspend fun publish(file: File, mime: String): String?
}

fun interface M4aTagger {
    fun tag(file: ByteArray, title: String, artist: String, album: String?, cover: ByteArray?, coverIsPng: Boolean): ByteArray?
}

/** Pure decision for boot-time reconciliation (src/lib/download-reconcile.ts): rows that claim queued/downloading but are not in the live queue. */
fun staleDownloadIds(statuses: Map<String, String?>?, liveIds: Iterable<String>): List<String> {
    val live = liveIds.toSet()
    return (statuses ?: emptyMap()).filter { (id, st) -> (st == "queued" || st == "downloading") && id !in live }.keys.toList()
}

/** `sanitizeFilename` of electron/downloads.ts, character for character. */
fun sanitizeFilename(name: String): String {
    val s = JsText.trim(
        FORBIDDEN.replace(name, "_").let { WS.replace(it, " ") },
    )
    val bounded = (s.ifEmpty { "track" }).take(120)
    return if (RESERVED.matches(bounded)) "_$bounded" else bounded
}

private val FORBIDDEN = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u200b-\\u200f\\u202a-\\u202e\\u2060-\\u206f\\ufeff]")
private val WS = Regex("[${JsText.JS_S}]+")
private val RESERVED = Regex("(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

class DownloadManager(
    http: OkHttpClient,
    private val resolve: suspend (id: String, maxKbps: Int?) -> ResolvedStream,
    private val storage: DownloadStorage,
    private val tagger: M4aTagger,
    private val upgradeThumb: (String) -> String,
    private val scope: CoroutineScope,
    private val retryPauseMs: Long = 1_500,
    private val log: (String) -> Unit = {},
) {
    companion object {
        const val MAX_CONCURRENT = 2
        const val STALL_MS = 20_000L
        const val ATTEMPTS = 4
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    private class Item(val track: Track, val dir: String?, val maxKbps: Int?, val exportCompat: Boolean)
    private sealed class St {
        object Queued : St()
        class Running(val downloaded: Long, val total: Long) : St()
        class Failed(val reason: String) : St()
    }

    private val transferHttp = http.newBuilder().readTimeout(STALL_MS, TimeUnit.MILLISECONDS).callTimeout(0, TimeUnit.MILLISECONDS).build()
    private val coverHttp = http.newBuilder().callTimeout(15_000, TimeUnit.MILLISECONDS).build()

    private val lock = Any()
    private val queue = ArrayDeque<Item>()
    private val state = LinkedHashMap<String, St>()
    private val jobs = HashMap<String, Job>()
    private val partials = HashSet<File>()
    private val workers = HashSet<Job>()
    private var active = 0
    private var resetTask: Deferred<Unit>? = null
    @Volatile private var quitting = false

    private val bus = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 512, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<DownloadEvent> = bus.asSharedFlow()

    private fun emit(e: DownloadEvent) { bus.tryEmit(e) }

    fun isDownloading(id: String): Boolean = synchronized(lock) { queue.any { it.track.id == id } || state.containsKey(id) }

    fun queueSnapshot(): List<DownloadSnapshot> = synchronized(lock) {
        buildList {
            for (q in queue) add(DownloadSnapshot(q.track.id, "queued"))
            for ((id, st) in state) when (st) {
                is St.Queued -> add(DownloadSnapshot(id, "queued"))
                is St.Running -> add(DownloadSnapshot(id, "running", st.downloaded, st.total))
                is St.Failed -> add(DownloadSnapshot(id, "failed", reason = st.reason))
            }
        }
    }

    /** Queue a track; throws when it is already saved, queued or running — the caller decides what that means for its UI. */
    fun enqueue(track: Track, dirOverride: String? = null, maxKbps: Int? = null, exportCompat: Boolean = false): String {
        synchronized(lock) {
            if (resetTask != null) throw IllegalStateException("Downloads reset in progress")
            if (queue.any { it.track.id == track.id } || state.containsKey(track.id)) throw IllegalStateException("Already downloading this track")
            queue.addLast(Item(track, dirOverride, maxKbps, exportCompat))
            state[track.id] = St.Queued
        }
        emit(DownloadEvent("queued", track.id))
        drain()
        return "queued"
    }

    fun cancel(id: String): Boolean {
        var job: Job? = null
        synchronized(lock) {
            val qi = queue.indexOfFirst { it.track.id == id }
            if (qi >= 0) {
                queue.removeAt(qi)
                state.remove(id)
            } else {
                job = jobs[id]
                if (job == null) return false
            }
        }
        val running = job
        if (running == null) { emit(DownloadEvent("cancelled", id)); return true }
        running.cancel() // the transfer's catch handles cleanup + event
        return true
    }

    /** Stop the queue and wait for partial-file cleanup; completed audio is retained. */
    suspend fun reset() {
        var existing: Deferred<Unit>? = null
        var queued: List<Item> = emptyList()
        var running: List<Job> = emptyList()
        var created: Deferred<Unit>? = null
        synchronized(lock) {
            existing = resetTask
            if (existing == null) {
                queued = queue.toList(); queue.clear()
                running = jobs.values.toList()
                val d = scope.async(start = CoroutineStart.LAZY) {
                    joinAll(*synchronized(lock) { workers.toList() }.toTypedArray())
                    synchronized(lock) { state.clear() }
                }
                resetTask = d
                created = d
            }
        }
        // Stop producers at once, before any awaited cleanup.
        running.forEach { it.cancel() }
        queued.forEach { emit(DownloadEvent("cancelled", it.track.id)) }
        val task = existing ?: created!!
        task.start()
        try { task.await() } finally { synchronized(lock) { if (resetTask === task) resetTask = null } }
    }

    /** The app is going away: stop every transfer and delete partial files now (no events; rows stay, offered again next launch). */
    fun abandon() {
        quitting = true
        val running: List<Job>
        val files: List<File>
        synchronized(lock) { queue.clear(); running = jobs.values.toList(); files = partials.toList() }
        running.forEach { it.cancel() }
        for (f in files) {
            try { f.delete(); File(f.path + ".tagging").delete() } catch (_: Exception) { /* best effort */ }
        }
    }

    private fun drain() {
        while (true) {
            var next: Item? = null
            var job: Job? = null
            synchronized(lock) {
                if (resetTask == null && active < MAX_CONCURRENT) {
                    next = queue.removeFirstOrNull()
                    if (next != null) {
                        active++
                        val item = next!!
                        val j = scope.launch(start = CoroutineStart.LAZY) { work(item) }
                        jobs[item.track.id] = j
                        workers.add(j)
                        job = j
                    }
                }
            }
            val item = next ?: return
            val j = job ?: return
            j.invokeOnCompletion { cause ->
                var never = false
                synchronized(lock) {
                    active--
                    jobs.remove(item.track.id)
                    workers.remove(j)
                    // Cancelled before its body ever ran (still "queued"): nobody else will report it.
                    if (cause is CancellationException && state[item.track.id] === St.Queued) { state.remove(item.track.id); never = true }
                }
                if (never && !quitting) emit(DownloadEvent("cancelled", item.track.id))
                drain()
            }
            j.start()
        }
    }

    private suspend fun work(next: Item) {
        try {
            runDownload(next)
        } catch (e: CancellationException) {
            // cancelled: runDownload already cleaned up and emitted
        } catch (e: Throwable) {
            val reason = e.message ?: e.toString()
            // Terminal for this attempt: drop our bookkeeping so isDownloading() is false and the track can be queued again at once.
            synchronized(lock) { state.remove(next.track.id) }
            emit(DownloadEvent("failed", next.track.id, reason = reason))
        }
    }

    // ---- one download ----

    private suspend fun runDownload(item: Item) {
        val track = item.track
        val id = track.id
        var part: File? = null
        try {
            val dir = storage.directory(item.exportCompat, item.dir)
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO) { dir.mkdirs() }
            currentCoroutineContext().ensureActive()

            // mp4/AAC rendition (the most portable container); a fresh URL, since an hours-old one may be tied to an old address.
            var stream = resolve(id, item.maxKbps)
            currentCoroutineContext().ensureActive()
            // Named by the track id, the part is this song's own: one left by a download the app was quit in the middle of is started over.
            val p = File(dir, ".blutheist-$id.part")
            part = p
            synchronized(lock) { partials.add(p) }
            emit(DownloadEvent("start", id))
            synchronized(lock) { state[id] = St.Running(0, 0) }

            var lastEmit = 0L
            val progress: (Long, Long) -> Unit = { downloaded: Long, total: Long ->
                val now = System.currentTimeMillis()
                if (now - lastEmit > 250) {
                    lastEmit = now
                    synchronized(lock) { state[id] = St.Running(downloaded, total) }
                    emit(DownloadEvent("progress", id, downloaded, total))
                }
            }
            var attempt = 1
            while (true) {
                try {
                    // Resume from what actually reached the disk.
                    val from = if (attempt == 1) 0L else withContext(Dispatchers.IO) { if (p.exists()) p.length() else 0L }
                    val (size, total) = transfer(stream.url, p, from, progress)
                    val expected = stream.clen?.takeIf { it > 0 } ?: total
                    if (expected > 0 && size < expected) throw IOException("download ended early")
                    break
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    if (attempt >= ATTEMPTS) throw e
                    log("download $id: ${e.message ?: e}; trying again")
                    delay(attempt * retryPauseMs)
                    // A fresh URL. The same file (rendition and length) resumes; another one starts over.
                    val nxt = resolve(id, item.maxKbps)
                    if (nxt.itag != stream.itag || nxt.clen != stream.clen) withContext(Dispatchers.IO) { if (p.exists()) FileOutputStream(p).close() }
                    stream = nxt
                    attempt++
                }
            }
            currentCoroutineContext().ensureActive()

            val webm = Regex("webm|opus", RegexOption.IGNORE_CASE).containsMatchIn(stream.mime)
            val ext = if (webm) ".webm" else ".m4a"
            // The song's details go into the file itself, so other players and phones show them.
            if (!webm) {
                try {
                    val cover = coverFor(track)
                    tagFile(p, track, cover)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    log("download $id: tags not written: ${e.message ?: e}")
                }
                currentCoroutineContext().ensureActive()
            }
            // From here the file is the user's: finish in one piece, a late cancel() must not leave half a result behind.
            // (Leaving a withContext that switches dispatcher throws if the job was cancelled meanwhile, hence NonCancellable.)
            withContext(NonCancellable) {
                val dest = withContext(Dispatchers.IO) { claimName(dir, sanitizeFilename("${track.artist} - ${track.title}") + ext) }
                try {
                    withContext(Dispatchers.IO) { renameOver(p, dest) } // replaces the empty file that claimed the name
                } catch (e: Throwable) {
                    withContext(Dispatchers.IO) { dest.delete() }
                    throw e
                }
                synchronized(lock) { partials.remove(p) }
                var where = dest.path
                if (item.exportCompat) {
                    // The shared library copy is the file the user keeps; when it can't be made the app copy stays (a download is never lost).
                    val uri = try { storage.publish(dest, if (webm) "audio/webm" else "audio/mp4") } catch (e: Throwable) { log("download $id: export failed: ${e.message ?: e}"); null }
                    if (uri != null) { withContext(Dispatchers.IO) { dest.delete() }; where = uri }
                }
                synchronized(lock) { state.remove(id) }
                emit(DownloadEvent("done", id, path = where))
            }
        } catch (e: Throwable) {
            // Remove the partial so no broken audio is left behind. Finished files are never touched.
            val cancelled = e is CancellationException || !currentCoroutineContext().isActive
            // One NonCancellable block for cleanup and report: a cancelled job would otherwise skip everything after the IO hop.
            withContext(NonCancellable) {
                part?.let { f ->
                    withContext(Dispatchers.IO) {
                        synchronized(lock) { partials.remove(f) }
                        f.delete(); File(f.path + ".tagging").delete()
                    }
                }
                if (cancelled) {
                    synchronized(lock) { state.remove(id) }
                    if (!quitting) emit(DownloadEvent("cancelled", id))
                }
            }
            if (cancelled) throw CancellationException("cancelled")
            throw e
        }
    }

    /** Run one blocking OkHttp request on the IO pool; cancelling the coroutine cancels the call. */
    private suspend fun <T> OkHttpClient.blocking(request: Request, block: (Response) -> T): T = coroutineScope {
        val call = newCall(request)
        val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) { call.execute().use(block) }
        } finally {
            guard.cancel()
        }
    }

    /** One request for the bytes from [from] on, written into [part]. Returns (bytes on disk, total length or 0). */
    private suspend fun transfer(url: String, part: File, from: Long, onBytes: (Long, Long) -> Unit): Pair<Long, Long> {
        val req = Request.Builder().url(url).header("User-Agent", UA).header("Range", "bytes=$from-").header("Accept-Encoding", "identity").build()
        return transferHttp.blocking(req) { res ->
            val body = res.body ?: throw IOException("HTTP ${res.code}: empty body")
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            // A server that ignores the range sends the whole file again: the part starts over.
            val start = if (res.code == 206) from else 0L
            val length = body.contentLength().coerceAtLeast(0)
            val total = if (length > 0) start + length else 0L
            var size = start
            FileOutputStream(part, start > 0).use { out ->
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        size += n
                        onBytes(size, total)
                    }
                }
            }
            size to total
        }
    }

    private class Cover(val data: ByteArray, val png: Boolean)

    /** The song's cover for its file: a large JPEG or PNG, else none (a WebP, a failed fetch, an oversized answer). */
    private suspend fun coverFor(track: Track): Cover? {
        val url = upgradeThumb(track.thumb)
        if (!url.startsWith("https://")) return null
        return try {
            coverHttp.blocking(Request.Builder().url(url).header("User-Agent", UA).build()) { res ->
                if (!res.isSuccessful) return@blocking null
                val data = res.body?.bytes() ?: return@blocking null
                if (data.size > 5 * 1024 * 1024) return@blocking null
                when {
                    data.size >= 2 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> Cover(data, false)
                    data.size >= 2 && data[0] == 0x89.toByte() && data[1] == 0x50.toByte() -> Cover(data, true)
                    else -> null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

    private suspend fun tagFile(part: File, track: Track, cover: Cover?) = withContext(Dispatchers.IO) {
        val src = part.readBytes()
        val tagged = tagger.tag(src, track.title, track.artist, track.album?.takeIf { it.isNotEmpty() }, cover?.data, cover?.png == true)
            ?: throw IOException("not a taggable MP4") // untagged file is kept
        val tmp = File(part.path + ".tagging")
        try {
            tmp.writeBytes(tagged)
            renameOver(tmp, part)
        } finally {
            tmp.delete()
        }
    }

    /** Claim a free name for a finished file by creating it exclusively, so two same-named downloads finishing together never take the same one. */
    private fun claimName(dir: File, base: String): File {
        val dot = base.lastIndexOf('.')
        val ext = if (dot > 0) base.substring(dot) else ""
        val stem = base.substring(0, base.length - ext.length)
        var n = 0
        while (true) {
            val candidate = File(dir, if (n == 0) base else "$stem ($n)$ext")
            if (candidate.createNewFile()) return candidate
            n++
        }
    }

    private fun renameOver(from: File, to: File) {
        if (!from.renameTo(to)) {
            // renameTo won't replace an existing file on some filesystems.
            to.delete()
            if (!from.renameTo(to)) throw IOException("could not rename ${from.name}")
        }
    }
}
