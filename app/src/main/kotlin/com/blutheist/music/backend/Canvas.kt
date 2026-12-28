package com.blutheist.music.backend

import com.blutheist.music.recs.Recs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class CanvasHit(val url: String, val source: String)

/**
 * Canvas — looping video artwork behind the player (electron/canvas.ts). Four sources are asked in a fixed order until one answers:
 * Apple Music's motion artwork (read with the anonymous token its web player uses), Tidal's video covers, the community index and,
 * for a listener who connected Spotify, Spotify's own Canvas. Every answer is checked against what was asked for; misses are cached.
 *
 * All matching, scoring and playlist reading is Rust (native/src/canvas.rs, golden-tested against the original); this class is
 * the network, the Apple token and the cache. Never throws.
 */
class Canvas(
    client: OkHttpClient,
    private val scope: CoroutineScope,
    /** The listener's market country (ISO alpha-2); Apple's motion artwork is per storefront. */
    private val country: () -> String = { "US" },
    /** Spotify's Canvas for a query, accepting a hit through [accept] (name, artists); null when Spotify isn't connected. */
    private val spotifyCanvas: suspend (query: String, accept: (name: String, artists: List<String>) -> Boolean) -> String? = { _, _ -> null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val COMMUNITY_MANIFEST = "https://vivimusicanvas.mkmdevilmi.workers.dev/canvas.json"
        const val COMMUNITY_TTL_MS = 30 * 60 * 1000L
        const val TIDAL_SEARCH = "https://api.tidal.com/v1/search"
        const val TIDAL_EMBED_TOKEN = "vNVdglQOjFJJGG2U"
        const val APPLE_CATALOG = "https://amp-api.music.apple.com/v1/catalog"
        const val APPLE_WEB_PLAYER = "https://music.apple.com/us/browse"
        const val APPLE_TOKEN_RETRY_MS = 30 * 60 * 1000L
        const val CACHE_MAX = 64
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val SCRIPT_PATH = Regex("""/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\.js""")
        private val JWT = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
    }

    private val http = client.newBuilder().retryOnConnectionFailure(true).build()

    private class Reply(val code: Int, val body: String?)

    /** One GET with its own whole-call timeout; transport failures read as no answer. */
    private suspend fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 8000): Reply? {
        val req = Request.Builder().url(url).header("User-Agent", UA).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val call = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(req)
        return try {
            call.awaitResponse().use { r -> Reply(r.code, if (r.isSuccessful) r.body?.string() else null) }
        } catch (e: CancellationException) { throw e } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 8000): String? = get(url, headers, timeoutMs)?.body

    private suspend fun fetchJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement? =
        fetchText(url, headers)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }

    /* ----------------------------- community ----------------------------- */

    private var communityEntries: JsonArray = JsonArray(emptyList())
    private var communityFetchedAt = 0L

    private suspend fun communityManifest(): JsonArray {
        val t = now()
        if (communityEntries.isNotEmpty() && t - communityFetchedAt < COMMUNITY_TTL_MS) return communityEntries
        val body = fetchJson(COMMUNITY_MANIFEST)
        if (body != null) communityEntries = Recs.canvasCommunityParse(body)
        communityFetchedAt = t // a miss serves what we have rather than dropping canvas
        return communityEntries
    }

    private suspend fun communityCanvas(title: String, artist: String, album: String?): CanvasHit? =
        Recs.canvasCommunityPick(communityManifest(), title, artist, album)?.let { CanvasHit(it, "community") }

    /* ------------------------------- tidal ------------------------------- */

    private suspend fun tidalGet(query: String, types: String): JsonArray? {
        val qs = "query=${URLEncoder.encode(query, "UTF-8")}&limit=10&types=$types&countryCode=US"
        val body = fetchJson("$TIDAL_SEARCH?$qs", mapOf("X-Tidal-Token" to TIDAL_EMBED_TOKEN)) as? JsonObject ?: return null
        val section = (body[if (types == "TRACKS") "tracks" else "albums"] as? JsonObject)?.get("items")
        return section as? JsonArray
    }

    private suspend fun tidalCanvas(title: String, artist: String, album: String?): CanvasHit? {
        // Album-level first when the release is known: the cover belongs to the album, and an album query can't settle on a wrong song.
        if (!album.isNullOrEmpty()) {
            val albums = tidalGet("$album $artist", "ALBUMS")
            Recs.canvasTidalAlbum(albums ?: JsonArray(emptyList()), album, artist)?.let { return CanvasHit(it, "tidal") }
        }
        val tracks = tidalGet("$artist $title", "TRACKS")
        return Recs.canvasTidalTrack(tracks ?: JsonArray(emptyList()), title, artist)?.let { CanvasHit(it, "tidal") }
    }

    /* ------------------------------- apple ------------------------------- */

    private class Token(val jwt: String, val expiresAt: Long)
    private var appleToken: Token? = null
    private var appleRetryAt = 0L
    private var appleReading: Deferred<String?>? = null
    private val appleRejected = HashSet<String>()
    private val lock = Any()

    /**
     * The read-only token Apple Music's web player mints for anonymous visitors: the player's page, its script bundle, the token
     * inside. Held until a minute before it expires; a failed read waits half an hour.
     */
    private suspend fun appleBearer(): String? {
        val reading: Deferred<String?>
        synchronized(lock) {
            val t = now()
            appleToken?.let { if (t < it.expiresAt - 60_000) return it.jwt }
            if (t < appleRetryAt) return null
            reading = appleReading ?: scope.async {
                try { readAppleToken() } finally { synchronized(lock) { appleReading = null } }
            }.also { appleReading = it }
        }
        return reading.await()
    }

    private suspend fun readAppleToken(): String? {
        val page = fetchText(APPLE_WEB_PLAYER)
        for (path in SCRIPT_PATH.findAll(page ?: "").map { it.value }.toSet()) {
            val script = fetchText("https://music.apple.com$path", timeoutMs = 20_000)
            val usable = JWT.findAll(script ?: "").map { it.value }.toSet()
                .filter { synchronized(lock) { it !in appleRejected } }
                .mapNotNull { jwt ->
                    val read = Recs.canvasJwt(jwt) ?: return@mapNotNull null
                    val exp = read["expiresAt"]!!.jsonPrimitive.content.toDouble().toLong()
                    if (exp > now()) Triple(jwt, exp, read["webPlayer"]!!.jsonPrimitive.content == "true") else null
                }
            val pick = usable.firstOrNull { it.third } ?: usable.firstOrNull()
            if (pick != null) {
                synchronized(lock) { appleToken = Token(pick.first, pick.second) }
                return pick.first
            }
        }
        synchronized(lock) { appleRetryAt = now() + APPLE_TOKEN_RETRY_MS }
        return null
    }

    /** A catalog read. A 401 means this isn't the token the catalog honours: it's struck off, and the next track reads again. */
    private suspend fun appleGet(url: String, bearer: String): JsonElement? {
        val r = get(url, mapOf("Authorization" to "Bearer $bearer", "Origin" to "https://music.apple.com", "Referer" to "https://music.apple.com/")) ?: return null
        if (r.code == 401) synchronized(lock) { appleRejected.add(bearer); if (appleToken?.jwt == bearer) appleToken = null }
        return r.body?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
    }

    private fun appleStorefront(): String = try {
        val c = country()
        if (Regex("^[A-Za-z]{2}$").matches(c)) c.lowercase() else "us"
    } catch (_: Throwable) { "us" }

    /** Apple serves motion artwork as HLS; this is the file inside, which a plain video player plays as it is. */
    private suspend fun appleMp4(masterUrl: String): String? {
        val master = fetchText(masterUrl) ?: return null
        val variant = Recs.canvasHlsVariant(master, masterUrl) ?: return null
        val media = fetchText(variant) ?: return null
        return Recs.canvasHlsSingle(media, variant)
    }

    private suspend fun appleCanvas(title: String, artist: String, album: String?): CanvasHit? {
        val bearer = appleBearer() ?: return null
        val store = appleStorefront()
        val term = Recs.canvasAppleTerm(title, artist, album)
        val qs = "term=${URLEncoder.encode(term, "UTF-8")}&types=songs&limit=10&extend=editorialVideo&include=albums"
        val songs = ((((appleGet("$APPLE_CATALOG/$store/search?$qs", bearer) as? JsonObject)?.get("results") as? JsonObject)
            ?.get("songs") as? JsonObject)?.get("data")) as? JsonArray ?: return null
        val tried = HashSet<String>()
        for (c in Recs.canvasAppleRank(songs, title, artist, album)) {
            val cand = c.jsonObject
            val masters: List<String> = if (cand["hasVideo"]!!.jsonPrimitive.content == "true") {
                cand["urls"]!!.jsonArray.map { it.jsonPrimitive.content }
            } else {
                val id = (cand["albumId"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                if (!tried.add(id)) continue
                val rec = (((appleGet("$APPLE_CATALOG/$store/albums/$id?extend=editorialVideo", bearer) as? JsonObject)
                    ?.get("data") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("attributes") as? JsonObject ?: continue
                if (Recs.canvasIsCompilation((rec["name"] as? JsonPrimitive)?.content ?: "")) continue
                Recs.canvasMotionUrls(rec["editorialVideo"])
            }
            for (m in masters) appleMp4(m)?.let { return CanvasHit(it, "apple") }
        }
        return null
    }

    /* ------------------------------- spotify ------------------------------ */

    private suspend fun spotifySource(title: String, artist: String, album: String?): CanvasHit? {
        val url = spotifyCanvas(listOfNotNull(title, artist, album?.takeIf { it.isNotEmpty() }).joinToString(" ")) { name, artists ->
            Recs.canvasIsMatch(name, artists, title, artist)
        }
        return if (url != null && Recs.canvasUrlOk(url)) CanvasHit(url, "spotify") else null
    }

    /* -------------------------------- cache ------------------------------- */

    private val cache = object : LinkedHashMap<String, CanvasHit?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CanvasHit?>?) = size > CACHE_MAX
    }
    private var inFlight: Pair<String, Deferred<CanvasHit?>>? = null

    private suspend fun <T> soft(block: suspend () -> T?): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** The canvas for a track, or null. Never throws; a local file has no catalogue identity worth searching on. */
    suspend fun canvasFor(rawTitle: String, rawArtist: String, rawAlbum: String? = null): CanvasHit? {
        val title = Recs.canvasCleaned(rawTitle)
        val artist = Recs.canvasCleaned(rawArtist)
        val album = rawAlbum?.takeIf { it.isNotEmpty() }?.let(Recs::canvasCleaned)
        val key = Recs.canvasKey(title, artist, album) ?: return null
        val job: Deferred<CanvasHit?>
        synchronized(lock) {
            if (cache.containsKey(key)) return cache[key]
            val cur = inFlight
            if (cur != null && cur.first == key) { job = cur.second } else {
                // like the original, a newer lookup replaces the in-flight slot (the older one still finishes and caches)
                job = scope.async {
                    val hit = soft { appleCanvas(title, artist, album) } ?: soft { tidalCanvas(title, artist, album) }
                        ?: soft { communityCanvas(title, artist, album) } ?: soft { spotifySource(title, artist, album) }
                    synchronized(lock) { cache[key] = hit; if (inFlight?.first == key) inFlight = null }
                    hit
                }
                inFlight = key to job
            }
        }
        return try { job.await() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
}
