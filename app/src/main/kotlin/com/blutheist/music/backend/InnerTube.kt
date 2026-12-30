package com.blutheist.music.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Search filter chips and their params (ytm.ts SEARCH_FILTER_PARAMS; the same byte strings the mobile app pins). */
object SearchFilters {
    val PARAMS: Map<String, String?> = mapOf(
        "all" to null,
        "songs" to "EgWKAQIIAWoKEAkQChAFEAMQBA==",
        "videos" to "EgWKAQIQAWoKEAkQChAFEAMQBA==",
        "albums" to "EgWKAQIYAWoKEAkQChAFEAMQBA==",
        "artists" to "EgWKAQIgAWoKEAkQChAFEAMQBA==",
        "playlists" to "EgWKAQIoAWoKEAkQChAFEAMQBA==",
        "podcasts" to "EgWKAQJQAWoKEAkQChAFEAMQBA==",
    )
}

class InnerTubeException(message: String, val status: Int = 0, cause: Throwable? = null) : IOException(message, cause)

/**
 * Raw YouTube Music (InnerTube, WEB_REMIX client) requests — the Kotlin counterpart of the `callX` helpers in ytm.ts.
 *
 * Every call returns the response body as TEXT: it goes straight to the Rust parsers ([YtmParser]) without being
 * decoded on the JVM first, which keeps big browse pages off the Kotlin heap.
 *
 * The session (client version + visitor id) is bootstrapped once from the music.youtube.com page, lazily, and
 * refreshed once when YouTube rejects it (401/403). If the bootstrap page cannot be read, pinned fallback values are used.
 */
class InnerTube(
    private val http: OkHttpClient = defaultClient(),
    private val country: String = Market.fromDevice(),
    private val language: String = Market.displayLanguage(),
    private val baseUrl: String = "https://music.youtube.com",
    /** The cookie header of a signed-in session; only the library client has one. Search and playback stay anonymous. */
    private val cookie: (() -> String?)? = null,
) {
    private class Session(
        val clientVersion: String, val visitorData: String?, val apiKey: String,
        /** which of the signed-in accounts, and its brand channel */
        val authUser: String? = null, val pageId: String? = null,
    )

    private val lock = Mutex()
    @Volatile private var session: Session? = null

    // ---- endpoints (ytm.ts callSearch / callSearchContinuation / callSearchSuggestions / callBrowse / callBrowseContinuation) ----

    suspend fun search(query: String, params: String? = null): String = call("search", buildJsonObject {
        put("query", query)
        if (!params.isNullOrEmpty()) put("params", params)
    })

    suspend fun searchContinuation(token: String): String = call("search", buildJsonObject { put("continuation", token) })

    suspend fun searchSuggestions(query: String): String = call("music/get_search_suggestions", buildJsonObject { put("input", query) })

    suspend fun browse(browseId: String, params: String? = null): String = call("browse", buildJsonObject {
        put("browseId", browseId)
        if (!params.isNullOrEmpty()) put("params", params)
    })

    suspend fun browseContinuation(token: String): String = call("browse", buildJsonObject { put("continuation", token) })

    /** The watch queue of one video (credits lookup): no radio flags. */
    suspend fun nextForCredits(videoId: String): String = call("next", buildJsonObject {
        put("videoId", videoId)
        put("playlistId", "RDAMVM$videoId")
    })

    /** The watch queue of one video as the Lyrics tab sees it (its tab carries the browse id of the words). */
    suspend fun nextForLyrics(videoId: String): String = call("next", buildJsonObject { put("videoId", videoId) })

    /** Timed captions of one video (`get_transcript`; the params are a one-field protobuf holding the id). */
    suspend fun transcript(videoId: String): String {
        val raw = byteArrayOf(10, videoId.length.toByte()) + videoId.toByteArray(Charsets.US_ASCII)
        return call("get_transcript", buildJsonObject { put("params", android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)) })
    }

    /** One page of a song's radio (music.service getRadio): first page, or the page behind [token]. */
    suspend fun radio(videoId: String, token: String? = null): String = call("next", buildJsonObject {
        put("videoId", videoId)
        put("playlistId", "RDAMVM$videoId")
        put("enablePersistentPlaylistPanel", true)
        put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        put("watchEndpointMusicSupportedConfigs", buildJsonObject {
            put("watchEndpointMusicConfig", buildJsonObject {
                put("hasPersistentPlaylistPanel", true)
                put("musicVideoType", "MUSIC_VIDEO_TYPE_ATV")
            })
        })
        if (!token.isNullOrEmpty()) put("continuation", token)
    })

    /** The player's queue for any list (a pasted Mix), optionally starting at [videoId]. */
    suspend fun queue(playlistId: String, videoId: String? = null, token: String? = null): String = call("next", buildJsonObject {
        if (videoId != null) put("videoId", videoId)
        put("playlistId", playlistId)
        put("enablePersistentPlaylistPanel", true)
        put("isAudioOnly", true)
        put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        if (!token.isNullOrEmpty()) put("continuation", token)
    })

    /** The signed-in account's menu (its name). */
    suspend fun accountMenu(): String = call("account/account_menu", buildJsonObject { })

    /** Visitor id of the current session (the PO token is minted against it), bootstrapping if needed. */
    suspend fun visitorData(): String? = ensureSession().visitorData

    // ---- plumbing ----

    /** Two attempts, 600 ms apart, on network errors and 5xx (ytm music-service withRetry); 4xx is final except one session refresh. */
    private suspend fun call(endpoint: String, payload: JsonObject): String {
        var refreshed = false
        var lastError: Throwable? = null
        var attempt = 0
        while (attempt < ATTEMPTS) {
            val s = ensureSession()
            try {
                return post(endpoint, payload, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InnerTubeException) {
                lastError = e
                if ((e.status == 401 || e.status == 403) && !refreshed) {
                    refreshed = true
                    invalidate(s)
                    continue // a fresh session, same attempt
                }
                if (e.status in 400..499 && e.status != 429) throw e
            } catch (e: IOException) {
                lastError = e
            }
            attempt++
            if (attempt < ATTEMPTS) delay(RETRY_DELAY_MS)
        }
        throw lastError ?: InnerTubeException("request failed: $endpoint")
    }

    private suspend fun post(endpoint: String, payload: JsonObject, s: Session): String {
        val body = buildJsonObject {
            put("context", context(s))
            payload.forEach { (k, v) -> put(k, v) }
        }
        val url = "$baseUrl/youtubei/v1/$endpoint".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
            .addQueryParameter("key", s.apiKey)
            .build()
        val builder = Request.Builder().url(url)
            .post(Json.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON))
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", language)
            .header("Origin", baseUrl)
            .header("Referer", "$baseUrl/")
            .header("X-YouTube-Client-Name", CLIENT_ID)
            .header("X-YouTube-Client-Version", s.clientVersion)
        s.visitorData?.let { builder.header("X-Goog-Visitor-Id", it) }
        cookie?.invoke()?.let { signed ->
            YtmAuth.authorization(signed, System.currentTimeMillis() / 1000)?.let { auth ->
                builder.header("Cookie", signed)
                    .header("Authorization", auth)
                    .header("X-Origin", YtmAuth.ORIGIN)
                    .header("X-Goog-AuthUser", s.authUser ?: "0")
                s.pageId?.let { builder.header("X-Goog-PageId", it) }
            }
        }
        return execute(builder.build()) { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw InnerTubeException("HTTP ${r.code} on $endpoint", r.code)
            text
        }
    }

    private fun context(s: Session): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", CLIENT_NAME)
            put("clientVersion", s.clientVersion)
            put("hl", language)
            put("gl", country)
            put("platform", "DESKTOP")
            put("userAgent", USER_AGENT)
            s.visitorData?.let { put("visitorData", it) }
        })
        put("user", buildJsonObject { put("lockedSafetyMode", false) })
        put("request", buildJsonObject { put("useSsl", true) })
    }

    private suspend fun ensureSession(): Session {
        session?.let { return it }
        return lock.withLock {
            session ?: bootstrap().also { session = it }
        }
    }

    /** Forget the session so the next call builds a fresh one (visitor id included): the retry after a failed stream request. */
    suspend fun resetSession() = lock.withLock { session = null }

    /** Builds the session ahead of time (`warmSession`): a good one is reused, one built without a visitor id (offline) is redone. */
    suspend fun warm() {
        if (session != null && session?.visitorData == null) resetSession()
        ensureSession()
    }

    private suspend fun invalidate(stale: Session) = lock.withLock { if (session === stale) session = null }

    /** Reads `ytcfg` off the music.youtube.com home page; any failure falls back to pinned values (a session without visitor id still works). */
    private suspend fun bootstrap(): Session {
        val html = try {
            val page = Request.Builder().url("$baseUrl/").header("User-Agent", USER_AGENT).header("Accept-Language", language)
            cookie?.invoke()?.let { page.header("Cookie", it) }
            execute(page.build()) { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
        return parseSession(html)
    }

    private fun parseSession(html: String): Session {
        fun grab(key: String): String? =
            Regex("\"" + key + "\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1)
        return Session(
            clientVersion = grab("INNERTUBE_CONTEXT_CLIENT_VERSION")?.takeIf { VERSION.matches(it) } ?: FALLBACK_VERSION,
            visitorData = grab("VISITOR_DATA")?.let { unescape(it) },
            apiKey = grab("INNERTUBE_API_KEY")?.takeIf { KEY.matches(it) } ?: FALLBACK_KEY,
            authUser = grab("SESSION_INDEX")?.takeIf { it.all(Char::isDigit) },
            pageId = grab("DELEGATED_SESSION_ID")?.takeIf { it.all(Char::isDigit) },
        )
    }

    /** ytcfg embeds `=`-style escapes (visitor ids end in `%3D`/`=`). */
    private fun unescape(v: String): String =
        Regex("\\\\u([0-9a-fA-F]{4})").replace(v) { it.groupValues[1].toInt(16).toChar().toString() }

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            cont.resume(read(it))
                        } catch (e: Throwable) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }
                    }
                }
            })
        }

    companion object {
        const val CLIENT_NAME = "WEB_REMIX"
        const val CLIENT_ID = "67"
        const val FALLBACK_VERSION = "1.20241216.01.00"
        // Public web key of the YouTube Music web client (also shipped in its page source).
        const val FALLBACK_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 600L
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val VERSION = Regex("^[0-9]+\\.[0-9]{8}\\.[0-9.]+$")
        private val KEY = Regex("^[A-Za-z0-9_-]{30,60}$")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
