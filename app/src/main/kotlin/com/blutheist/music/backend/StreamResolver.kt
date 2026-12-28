package com.blutheist.music.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One playable stream: its URL, container, loudness and which file it is (see [PickedAudio]). */
data class ResolvedStream(val url: String, val mime: String, val lufs: Double?, val itag: Int? = null, val clen: Long? = null)

/** Asks YouTube's player endpoint through one client; null when it did not answer usefully. */
interface PlayerApi {
    suspend fun player(videoId: String, client: StreamClient): PlayerInfo?
    /** Forget the session (visitor id) so the next question starts a new one. */
    suspend fun resetSession()
}

/**
 * Turns a video id into a playable audio URL (resolveStream of electron/music-service.ts).
 *
 * The first [raceClients] clients of the rotation are asked AT ONCE and the first to prove a playable URL wins; the others
 * follow one by one. When every client failed a fresh session (new visitor id) gets one more round, then Piped mirrors.
 * [scope] must have a SupervisorJob (a failed resolution is reported to its callers, not to the scope).
 * Results are cached until shortly before their own expiry; a refresh (the 403 self-heal) asks for the SAME file again, so a
 * seek's byte ranges keep coming from the file the player opened.
 */
class StreamResolver(
    private val api: PlayerApi,
    private val probe: suspend (String) -> Boolean,
    private val piped: suspend (String) -> String? = { null },
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val raceClients: Int = 3,
    private val log: (String) -> Unit = {},
) {
    private class Entry(val value: ResolvedStream, val expiresAt: Long)

    private val lock = Any()
    private val cache = LinkedHashMap<String, Entry>()
    private val inFlight = HashMap<String, Deferred<ResolvedStream>>()
    @Volatile private var preferredClientIdx = 0
    @Volatile private var foreground = 0

    private fun keyOf(id: String, maxKbps: Int?, mp4Only: Boolean) = "$id|${maxKbps ?: ""}|${if (mp4Only) "mp4" else ""}"

    /** The song the listener asked for: warming waits for these. */
    suspend fun resolve(videoId: String, refresh: Boolean = false, maxKbps: Int? = null, mp4Only: Boolean = false): ResolvedStream {
        synchronized(lock) { foreground += 1 }
        try {
            return resolveNow(videoId, refresh, maxKbps, mp4Only)
        } finally {
            synchronized(lock) { foreground -= 1 }
        }
    }

    /** A cached, still-valid answer without asking anybody (null = none). */
    fun cached(videoId: String, maxKbps: Int? = null, mp4Only: Boolean = false): ResolvedStream? = synchronized(lock) {
        cache[keyOf(videoId, maxKbps, mp4Only)]?.takeIf { clock() < it.expiresAt }?.value
    }

    private suspend fun resolveNow(videoId: String, refresh: Boolean, maxKbps: Int?, mp4Only: Boolean): ResolvedStream {
        val key = keyOf(videoId, maxKbps, mp4Only)
        var shared: Deferred<ResolvedStream>? = null
        var created: Deferred<ResolvedStream>? = null
        synchronized(lock) {
            if (!refresh) {
                cache[key]?.takeIf { clock() < it.expiresAt }?.let { return it.value }
                shared = inFlight[key]
            }
            if (shared == null) {
                // The previous answer (even an expired one) names the file to ask for again.
                val pin = cache[key]?.value?.let { Pin(it.itag, it.clen) }
                val run = scope.async(start = CoroutineStart.LAZY) { runResolution(videoId, key, maxKbps, mp4Only, pin) }
                run.invokeOnCompletion { synchronized(lock) { if (inFlight[key] === run) inFlight.remove(key) } }
                inFlight[key] = run
                created = run
            }
        }
        created?.start()
        return (shared ?: created)!!.await()
    }

    private fun store(key: String, value: ResolvedStream) = synchronized(lock) {
        val now = clock()
        cache.remove(key)
        cache[key] = Entry(value, now + StreamPick.streamTtlMs(value.url, now))
        while (cache.size > CACHE_MAX) cache.remove(cache.keys.first())
    }

    private suspend fun runResolution(videoId: String, key: String, maxKbps: Int?, mp4Only: Boolean, pin: Pin?): ResolvedStream {
        var lastError: Throwable? = null
        val clients = StreamClient.ROTATION

        // One client's whole attempt: info → pick a rendition → prove the URL plays. Throws when any step fails.
        suspend fun attempt(idx: Int): Pair<Int, ResolvedStream> {
            val client = clients[idx]
            val info = api.player(videoId, client) ?: throw IOException("no player answer for client ${client.name}")
            val picked = StreamPick.pickAudio(info.renditions, maxKbps, mp4Only, pin)
            log("stream ${client.name}: audio=${info.renditions.size} picked=${picked != null}")
            if (picked == null) throw IOException("no audio format for client ${client.name}")
            // Validate from the same network path the player will use; a bad URL moves us to the next client.
            if (!probe(picked.url)) throw IOException("stream rejected for client ${client.name}")
            return idx to ResolvedStream(picked.url, picked.mime, picked.lufs, picked.itag, picked.clen)
        }

        for (round in 0 until 2) {
            val start = preferredClientIdx
            val order = List(clients.size) { (start + it) % clients.size }
            val raceN = raceClients.coerceIn(1, order.size)
            if (raceN > 1) {
                val outcome = firstSuccess(order.take(raceN).map { idx -> suspend { attempt(idx) } })
                outcome.value?.let { (idx, value) ->
                    preferredClientIdx = idx
                    store(key, value)
                    return value
                }
                lastError = outcome.error ?: lastError
            }
            for (idx in order.drop(if (raceN > 1) raceN else 0)) {
                try {
                    val (won, value) = attempt(idx)
                    preferredClientIdx = won
                    store(key, value)
                    return value
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (round == 0) {
                log("all clients failed, rebuilding the session: ${lastError?.message}")
                api.resetSession()
            }
        }

        try {
            val url = piped(videoId)
            if (url != null) {
                // Piped mirrors don't report loudness; the player keeps its fallback.
                val value = ResolvedStream(url, "audio/mp4", null)
                store(key, value)
                return value
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
        }
        throw (lastError as? Exception) ?: IOException("Could not resolve a playable audio stream")
    }

    /** First attempt to finish without throwing; every other one is cancelled. [Outcome.error] = the first failure when all failed. */
    private class Outcome<T>(val value: T?, val error: Throwable?)

    private suspend fun <T> firstSuccess(attempts: List<suspend () -> T>): Outcome<T> = coroutineScope {
        val results = Channel<Result<T>>(attempts.size)
        val jobs = attempts.map { a ->
            launch {
                val r = try { Result.success(a()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
                results.send(r)
            }
        }
        var first: Throwable? = null
        var won: T? = null
        repeat(attempts.size) {
            if (won != null) return@repeat
            val r = results.receive()
            if (r.isSuccess) won = r.getOrNull() else if (first == null) first = r.exceptionOrNull()
        }
        jobs.forEach { it.cancel() }
        Outcome(won, if (won == null) first else null)
    }

    /** A fresh load after a playback error: forget this song's renditions (it may take the best one again) and start from the next client. */
    fun retryStream(videoId: String) {
        synchronized(lock) { cache.keys.removeAll { it.startsWith("$videoId|") } }
        preferredClientIdx = (preferredClientIdx + 1) % StreamClient.ROTATION.size
    }

    suspend fun resetSession() = api.resetSession()

    // ---- warming: resolve songs ahead of time so pressing play starts from a ready source ----

    private data class Warm(val id: String, val maxKbps: Int?)
    private val warmQueue = ArrayDeque<Warm>()
    private val warmQueued = HashSet<Warm>()
    private var warmRunning = 0

    /**
     * Songs are taken in the order given ("front" puts a new batch ahead of older ones), a few at a time, and never while a song
     * the listener asked for is still being resolved. Already-resolved songs cost nothing.
     */
    fun warmStreams(ids: List<String>, maxKbps: Int? = null, front: Boolean = false, concurrency: Int = 3) {
        val fresh = ArrayList<Warm>()
        synchronized(lock) {
            for (id in ids) {
                if (!YtVideo.VIDEO_ID.matches(id)) continue
                val w = Warm(id, maxKbps)
                if (w in warmQueued) continue
                if (cache[keyOf(id, maxKbps, false)]?.let { clock() < it.expiresAt } == true) continue
                warmQueued += w
                fresh += w
            }
            if (fresh.isEmpty()) return
            if (front) warmQueue.addAll(0, fresh) else warmQueue.addAll(fresh)
            while (warmQueue.size > WARM_QUEUE_MAX) warmQueued.remove(warmQueue.removeLast())
        }
        val limit = concurrency.coerceIn(1, 6)
        while (true) {
            synchronized(lock) {
                if (warmRunning >= limit || warmQueue.isEmpty()) return
                warmRunning += 1
            }
            scope.launch {
                try { warmLoop() } finally { synchronized(lock) { warmRunning -= 1 } }
            }
        }
    }

    private suspend fun warmLoop() {
        while (true) {
            val next = synchronized(lock) { warmQueue.removeFirstOrNull() } ?: return
            try {
                // A song being played comes first: wait (up to ~20 s) until no playback resolution is in flight.
                var waited = 0
                while (synchronized(lock) { foreground } > 0 && waited < 20_000) { delay(150); waited += 150 }
                resolveNow(next.id, false, next.maxKbps, false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // a song that cannot be resolved now is resolved when it is played
            } finally {
                synchronized(lock) { warmQueued.remove(next) }
            }
            delay(40) // a breath between songs for the engine's other work
        }
    }

    companion object {
        const val CACHE_MAX = 500
        const val WARM_QUEUE_MAX = 120
    }
}

/** The real [PlayerApi]: POSTs to YouTube's player endpoint as the chosen client. */
class OkHttpPlayerApi(
    http: OkHttpClient,
    private val innerTube: InnerTube,
    private val country: String = Market.fromDevice(),
    private val language: String = Market.displayLanguage(),
    private val poTokens: PoToken? = null,
) : PlayerApi {
    private val http = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()

    override suspend fun player(videoId: String, client: StreamClient): PlayerInfo? {
        val visitor = try { innerTube.visitorData() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        // Web clients carry a PO token; a failed mint continues without one (as the original does).
        val pot = if (client.needsPoToken && visitor != null && poTokens != null) {
            try { poTokens.get(visitor) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        } else null
        val builder = Request.Builder().url(StreamClient.PLAYER_URL)
            .post(client.body(videoId, visitor, country, language, pot).toRequestBody(jsonType))
        client.headers(visitor).forEach { (k, v) -> builder.header(k, v) }
        builder.header("Content-Type", "application/json")
        val body = http.newCall(builder.build()).awaitResponse().use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return null
        return PlayerResponse.parse(body)
    }

    override suspend fun resetSession() {
        poTokens?.invalidate()
        innerTube.resetSession()
    }
}

/** Proves a URL really streams: the same open-ended request the player makes, only the first chunk read. */
class UrlProbe(http: OkHttpClient) {
    private val http = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    suspend fun probe(url: String): Boolean {
        val request = Request.Builder().url(url).header("User-Agent", LyricsNet.BROWSER_UA).header("Range", "bytes=0-").build()
        return try {
            http.newCall(request).awaitResponse().use { r ->
                if (r.code != 206 && r.code != 200) return false
                withContext(Dispatchers.IO) {
                    val buf = ByteArray(8192)
                    (r.body?.byteStream()?.read(buf) ?: -1) > 0
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}

/** Last resort: public Piped mirrors that resolve a video to a stream URL. */
class PipedFallback(private val net: LyricsNet, private val probe: suspend (String) -> Boolean) {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    suspend fun urlFor(videoId: String): String? {
        for (base in INSTANCES) {
            try {
                val body = net.getText("$base/streams/$videoId", 12_000, mapOf("User-Agent" to LyricsNet.BROWSER_UA)) ?: continue
                val root = json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject ?: continue
                val audio = (root["audioStreams"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                    ?.filter { it["url"].jsString().isNotEmpty() }
                    ?.sortedByDescending { it["bitrate"].jsNumberOrZero() } ?: continue
                if (audio.isEmpty()) continue
                val pick = audio.firstOrNull { Regex("mp4|aac", RegexOption.IGNORE_CASE).containsMatchIn(it["mimeType"].jsString()) } ?: audio[0]
                val url = pick["url"].jsString()
                if (probe(url)) return url
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // next mirror
            }
        }
        return null
    }

    private companion object {
        val INSTANCES = listOf("https://pipedapi.kavin.rocks", "https://pipedapi.adminforge.de", "https://api.piped.private.coffee")
    }
}
