package com.blutheist.music.backend

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** What the player's lyrics view is given: either timed [synced] lines or untimed [plain] text. */
data class FetchedLyrics(val source: String, val wordSynced: Boolean, val synced: List<LyricLine>?, val plain: String?)

/** Helpers that need the YouTube session, supplied by the caller. */
class FetchLyricsHelpers(
    /** Plain lyrics from YT Music's own Lyrics tab, ranked as a source of its own. */
    val ytMusicPlain: (suspend (videoId: String) -> String?)? = null,
    /** Timed captions for the exact playing video, via the YouTube session. */
    val ytTranscript: (suspend (videoId: String) -> List<LyricLine>?)? = null,
)

/**
 * The remaining lyric providers (lrc.red, BiniLyrics, Portato, Unison, YouTube, Musixmatch, Genius) and the orchestrator
 * that asks them all and takes the answers in priority order — a port of the second half of electron/lyrics.ts.
 */
class LyricsEngine(
    private val net: LyricsNet = LyricsNet(),
    private val sources: LyricsSources = LyricsSources(net),
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String?): JsonElement? = body?.let { try { json.parseToJsonElement(it) } catch (_: Exception) { null } }
    private fun result(source: String, lines: List<LyricLine>): ProviderResult? = LyricsParser.toResult(source, lines)
    private fun obj(el: JsonElement?): JsonObject? = el as? JsonObject
    private fun truthy(el: JsonElement?): Boolean {
        val p = el as? JsonPrimitive ?: return el != null && el !is kotlinx.serialization.json.JsonNull
        if (p.isString) return p.content.isNotEmpty()
        return p.booleanOrNull ?: (p.content.toDoubleOrNull()?.let { it != 0.0 && !it.isNaN() } ?: false)
    }

    // ------------------------------------------------------------ documents shared by lrc.red and BiniLyrics

    /** One lookup's document fetches — lrc.red and BiniLyrics want the very same file, so it is fetched once. */
    private inner class SharedDocuments(private val scope: CoroutineScope) {
        private val inFlight = HashMap<String, Deferred<String?>>()
        fun get(url: String): Deferred<String?> = synchronized(inFlight) {
            inFlight.getOrPut(url) { scope.async { net.getText(url, 7000, mapOf("Accept" to "*/*")) } }
        }
    }

    private suspend fun ttmlAnswer(source: String, url: String?, docs: SharedDocuments): ProviderResult? {
        if (url.isNullOrEmpty()) return null
        val ttml = docs.get(url).await()
        return if (!ttml.isNullOrEmpty()) result(source, LyricsParser.ttml(ttml)) else null
    }

    // ------------------------------------------------------------ BiniLyrics identify step

    private class RecordingHit(val isrc: String?, val lyricsUrl: String?)

    private val isrcCache = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > ISRC_CACHE_MAX
    }
    private fun cachedIsrc(id: String): String? = if (id.isEmpty()) null else synchronized(isrcCache) { isrcCache[id] }
    private fun rememberIsrc(id: String, isrc: String) {
        if (id.isEmpty() || isrc.isEmpty()) return
        synchronized(isrcCache) { isrcCache[id] = isrc }
    }

    private suspend fun biniSearch(params: List<Pair<String, String>>): String {
        val body = net.getText("$BINI?" + JsText.query(*params.toTypedArray())) ?: return "[]"
        return ((parse(body) as? JsonObject)?.get("results") as? JsonArray)?.toString() ?: "[]"
    }

    private class Identified(val hit: Deferred<RecordingHit?>, val full: Deferred<RecordingHit?>)

    /**
     * Which recording this is, before anybody is asked for words. `hit` is capped at [IDENTIFY_TIMEOUT_MS]; `full` is the same
     * search uncapped, for BiniLyrics' own answer.
     */
    private fun identifyRecording(scope: CoroutineScope, q: LyricQuery): Identified {
        cachedIsrc(q.id)?.let { cached ->
            val known = CompletableDeferred<RecordingHit?>(RecordingHit(cached, null))
            return Identified(known, known)
        }
        val full = scope.async {
            try {
                val params = mutableListOf("track" to TitleMatch.searchTitle(q.title))
                val artist = TitleMatch.searchArtist(q.artist)
                if (artist.isNotEmpty()) params += "artist" to artist
                if (!q.album.isNullOrEmpty()) params += "album" to TitleMatch.cleanTitle(q.album)
                if (q.duration > 0) params += "duration" to JsText.round(q.duration).toLong().toString()
                val row = LyricsProviders.pickLrcRedRow(biniSearch(params), q)
                val isrc = row?.get("isrc").jsString()
                if (row == null || isrc.isEmpty()) null
                else {
                    // A pick made on title and length alone is a guess: used for this play, never remembered for the next one.
                    if (q.id.isNotEmpty() && TitleMatch.hasArtistNames(q.artist)) rememberIsrc(q.id, isrc)
                    RecordingHit(isrc, row["lyricsUrl"].jsString().ifEmpty { null })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val hit = scope.async { withTimeoutOrNull(IDENTIFY_TIMEOUT_MS) { full.await() } }
        return Identified(hit, full)
    }

    private suspend fun lrcRedSearch(q: LyricQuery): String {
        val term = listOf(TitleMatch.searchTitle(q.title), TitleMatch.searchArtist(q.artist)).filter { it.isNotEmpty() }.joinToString(" ")
        val body = net.getText("$LRCRED/search.json?" + JsText.query("q" to term)) ?: return "[]"
        return ((parse(body) as? JsonObject)?.get("hits") as? JsonArray)?.toString() ?: "[]"
    }

    private suspend fun fetchLrcRed(q: LyricQuery, recording: Deferred<RecordingHit?>, docs: SharedDocuments): ProviderResult? = coroutineScope {
        suspend fun search(): String? = LyricsProviders.lrcRedDocument(LyricsProviders.pickLrcRedHit(lrcRedSearch(q), q)?.get("isrc").jsString().ifEmpty { null })
        val identified = async { LyricsProviders.lrcRedDocument(recording.await()?.isrc) }
        // The identify step's recording goes first and lrc.red's own search only when it named none. The search starts alongside,
        // so a miss costs no extra round trip, but it never goes first: one song released in four languages ties every test.
        val searched = if (q.id.isNotEmpty() && cachedIsrc(q.id) != null) null else async { search() }
        val doc = identified.await() ?: searched?.await()
        ttmlAnswer("lrc.red", doc, docs)?.let { return@coroutineScope it }
        // A recording lrc.red has no document for is often filed under a sibling release's code.
        val again = searched ?: async { search() }
        val other = listOf(identified.await(), again.await()).firstOrNull { !it.isNullOrEmpty() && it != doc }
        if (other != null) ttmlAnswer("lrc.red", other, docs) else null
    }

    private suspend fun fetchBini(recording: Deferred<RecordingHit?>, docs: SharedDocuments): ProviderResult? {
        val hit = recording.await()
        var url = hit?.lyricsUrl
        // A remembered recording carries no document address: ask for it by ISRC. Nothing else is worth sending.
        if (url == null && !hit?.isrc.isNullOrEmpty()) {
            val isrc = hit!!.isrc!!
            val rows = parse(biniSearch(listOf("isrc" to isrc))) as? JsonArray
            url = rows?.firstOrNull { (it as? JsonObject)?.get("isrc").jsString() == isrc }?.let { (it as JsonObject)["lyricsUrl"].jsString() }?.ifEmpty { null }
        }
        return ttmlAnswer("BiniLyrics", url, docs)
    }

    // ------------------------------------------------------------ Portato

    @Volatile private var portatoKeyGated = false

    private suspend fun fetchPortato(q: LyricQuery): ProviderResult? {
        for (credit in TitleMatch.creditForms(q.artist)) {
            if (portatoKeyGated) return null
            val params = mutableListOf("s" to TitleMatch.searchTitle(q.title), "a" to credit)
            if (q.duration > 0) params += "d" to JsText.round(q.duration).toLong().toString()
            if (!q.album.isNullOrEmpty()) params += "al" to TitleMatch.cleanTitle(q.album)
            val body = net.getText("https://lyrics-api.boidu.dev/qq/getLyrics?" + JsText.query(*params.toTypedArray())) ?: continue
            if (API_KEY_REQUIRED.containsMatchIn(body)) {
                portatoKeyGated = true
                return null
            }
            val payload = LyricsProviders.portato(body, q) ?: continue
            payload.plain?.let { return ProviderResult("Portato", false, emptyList(), it) }
            val lines = payload.lines ?: continue
            result("Portato", lines)?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------ Unison

    private suspend fun fetchUnison(q: LyricQuery): ProviderResult? {
        val artist = TitleMatch.searchArtist(q.artist)
        // The endpoint 400s on an empty artist rather than searching song-only.
        if (artist.isEmpty()) return null
        val params = mutableListOf("song" to TitleMatch.searchTitle(q.title), "artist" to artist)
        if (!q.album.isNullOrEmpty()) params += "album" to TitleMatch.cleanTitle(q.album)
        if (q.duration > 0) params += "duration" to JsText.round(q.duration).toLong().toString()
        val body = net.getText("https://unison.boidu.dev/lyrics?" + JsText.query(*params.toTypedArray())) ?: return null
        val root = parse(body) as? JsonObject ?: return null
        if ((root["success"] as? JsonPrimitive)?.booleanOrNull != true) return null
        val entry = (root["data"] as? JsonObject) ?: JsonObject(emptyMap())
        // Contributed for a song by name: it must name the playing recording, version words and all — unless made for this very video.
        val song = (entry["song"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val videoId = (entry["videoId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (videoId != q.id && song.isNotEmpty() && !TitleMatch.namesRecording(song, entry.str("artist"), q.title, q.artist, q.duration)) return null
        val text = (entry["lyrics"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        if (JsText.trim(text).isEmpty()) return null
        fun plain(): ProviderResult? {
            val joined = text.split(Regex("\r?\n")).map { JsText.trim(it) }.filter { it.isNotEmpty() }.joinToString("\n")
            return if (joined.isNotEmpty()) ProviderResult("Unison", false, emptyList(), joined) else null
        }
        // A TTML document nobody can read is no answer — never its markup shown as text.
        if (entry.str("format").lowercase() == "ttml") return result("Unison", LyricsParser.ttml(text))
        if (entry.str("syncType").lowercase() == "plain") return plain()
        val enhanced = LyricsParser.enhancedLrc(text)
        if (enhanced.isNotEmpty()) return result("Unison", enhanced)
        val lrc = LyricsParser.lrc(text)
        if (lrc.isNotEmpty()) return result("Unison", lrc)
        return plain()
    }

    // ------------------------------------------------------------ YouTube captions + YT Music

    private suspend fun fetchYouTubeTranscript(q: LyricQuery, fn: (suspend (String) -> List<LyricLine>?)?): ProviderResult? {
        if (fn == null || q.id.isEmpty() || q.id.contains(':')) return null
        val lines = fn(q.id)
        return if (!lines.isNullOrEmpty()) result("YouTube Captions", lines) else null
    }

    private suspend fun fetchYouTubeMusic(q: LyricQuery, fn: (suspend (String) -> String?)?): ProviderResult? {
        if (fn == null || q.id.isEmpty() || q.id.contains(':')) return null
        val text = fn(q.id)
        return if (text != null && JsText.trim(text).isNotEmpty()) ProviderResult("YouTube Music", false, emptyList(), text) else null
    }

    // ------------------------------------------------------------ Musixmatch

    @Volatile private var mxSecret: String? = null
    @Volatile private var mxToken: String? = null
    @Volatile private var mxBlocked = false
    private val mxGuid = UUID.randomUUID().toString()

    /** Signs `<url><UTC yyyyMMdd>` with HMAC-SHA256, matching the web client. */
    private fun mxSign(url: String, secret: String): String {
        val normalized = url.replace("%20", "+").replace(" ", "+")
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")) }
        val signature = Base64.encodeToString(mac.doFinal((normalized + fmt.format(Date())).toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return "$normalized&signature=${JsText.encodeUriComponent(signature)}&signature_protocol=sha256"
    }

    private suspend fun mxBrowserGet(url: String, accept: String): String? = net.getText(
        url, 8000,
        mapOf("User-Agent" to LyricsNet.BROWSER_UA, "Accept" to accept, "Accept-Language" to "en-US,en;q=0.9", "Cookie" to "mxm_bab=AB"),
    )

    /** Reads the rotating signing key from the JavaScript linked by the web client. */
    private suspend fun mxGetSecret(): String {
        mxSecret?.let { return it }
        try {
            val page = mxBrowserGet("https://www.musixmatch.com/search", "text/html,application/xhtml+xml")
            val script = page?.let { MX_SCRIPT.find(it)?.groupValues?.get(1) }
            if (script != null) {
                val scriptUrl = URI("https://www.musixmatch.com").resolve(script).toString()
                val js = mxBrowserGet(scriptUrl, "*/*")
                val encoded = js?.let { MX_ENCODED.find(it)?.groupValues?.get(1) }
                if (encoded != null) {
                    val secret = String(Base64.decode(encoded.reversed(), Base64.DEFAULT), Charsets.UTF_8)
                    if (JsText.trim(secret).isNotEmpty()) {
                        mxSecret = secret
                        return secret
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // fall through to the baked-in key
        }
        mxSecret = MX_FALLBACK_SECRET
        return MX_FALLBACK_SECRET
    }

    private suspend fun mxGetToken(secret: String): String? {
        mxToken?.let { return it }
        if (mxBlocked) return null
        val url = "$MX_BASE/token.get?" + JsText.query("app_id" to MX_APP_ID, "guid" to mxGuid, "format" to "json")
        val body = net.getText(
            mxSign(url, secret), 8000, mapOf("User-Agent" to LyricsNet.BROWSER_UA, "Accept-Language" to "en-US,en;q=0.9"),
            onHttpError = { status -> if (status == 403) mxBlocked = true },
        ) ?: return null
        val message = (parse(body) as? JsonObject)?.get("message") as? JsonObject ?: return null
        val code = (((message["header"] as? JsonObject)?.get("status_code")) as? JsonPrimitive)?.content
        val token = ((message["body"] as? JsonObject)?.get("user_token") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (code == "200" && !token.isNullOrEmpty()) {
            mxToken = token
            return token
        }
        return null
    }

    /** Musixmatch reports an expired token inside a successful HTTP response. */
    private fun mxLooksUnauthorized(body: String): Boolean {
        val code = ((((parse(body) as? JsonObject)?.get("message") as? JsonObject)?.get("header") as? JsonObject)?.get("status_code") as? JsonPrimitive)?.content
        return code == "401" || code == "402"
    }

    private suspend fun mxSignedGet(buildUrl: (String) -> String): String? {
        val headers = mapOf("User-Agent" to LyricsNet.BROWSER_UA, "Accept-Language" to "en-US,en;q=0.9")
        val secret = mxGetSecret()
        val token = mxGetToken(secret) ?: return null
        val first = net.getText(mxSign(buildUrl(token), secret), 8000, headers)
        if (first != null && !mxLooksUnauthorized(first)) return first
        mxToken = null
        mxSecret = null
        val freshSecret = mxGetSecret()
        val freshToken = mxGetToken(freshSecret) ?: return null
        val second = net.getText(mxSign(buildUrl(freshToken), freshSecret), 8000, headers)
        return if (second != null && !mxLooksUnauthorized(second)) second else null
    }

    private class MxTrack(val id: String, val name: String, val artist: String, val length: Double?, val hasSubtitles: Boolean, val hasRichsync: Boolean) {
        fun scoreJson(): String = buildJsonObject {
            put("trackName", name); put("artistName", artist)
            if (length != null) put("trackLength", length) else put("trackLength", kotlinx.serialization.json.JsonNull)
        }.toString()
    }

    private suspend fun fetchMusixmatch(q: LyricQuery): ProviderResult? {
        val artist = TitleMatch.searchArtist(q.artist)
        val seconds = JsText.round(q.duration)
        val stripped = TitleMatch.queryTitle(q.title)
        val full = JsText.trim(TitleMatch.cleanTitle(q.title))
        val titles = if (full.isNotEmpty() && !full.equals(stripped, ignoreCase = true)) listOf(full, stripped) else listOf(stripped)

        var best: MxTrack? = null
        for (title in titles) {
            val body = mxSignedGet { token ->
                "$MX_BASE/track.search?" + JsText.query(
                    "app_id" to MX_APP_ID, "format" to "json", "q_track" to title, "q_artist" to artist, "f_has_lyrics" to "1",
                    "s_track_rating" to "desc", "quorum_factor" to "1", "page_size" to "10", "page" to "1", "usertoken" to token,
                )
            } ?: continue
            try {
                val list = ((((parse(body) as? JsonObject)?.get("message") as? JsonObject)?.get("body") as? JsonObject)?.get("track_list") as? JsonArray) ?: JsonArray(emptyList())
                for (wrapper in list) {
                    val t = obj(obj(wrapper)?.get("track")) ?: continue
                    if (!truthy(t["track_id"])) continue
                    val lengthEl = t["track_length"]
                    val candidate = MxTrack(
                        t.str("track_id"), t.str("track_name"), t.str("artist_name"),
                        if (lengthEl is JsonPrimitive && !lengthEl.isString) lengthEl.content.toDoubleOrNull() else null,
                        truthy(t["has_subtitles"]), truthy(t["has_richsync"]),
                    )
                    // The score only ranks real matches; it never makes one.
                    if (!TitleMatch.namesRecording(candidate.name, candidate.artist, q.title, q.artist, q.duration, candidate.length ?: Double.NaN)) continue
                    val current = best
                    if (current == null ||
                        LyricsProviders.mxScore(candidate.scoreJson(), title, artist, seconds) > LyricsProviders.mxScore(current.scoreJson(), title, artist, seconds)
                    ) best = candidate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // try the next title variant
            }
            if (best != null) break
        }
        val track = best ?: return null

        // The subtitle endpoint is line-timed by design: prefer the rich-sync tier so syllable data is not flattened.
        if (track.hasRichsync) {
            val body = mxSignedGet { token ->
                "$MX_BASE/track.richsync.get?" + JsText.query("app_id" to MX_APP_ID, "format" to "json", "track_id" to track.id, "usertoken" to token)
            }
            if (body != null) {
                val richsync = ((((((parse(body) as? JsonObject)?.get("message") as? JsonObject)?.get("body") as? JsonObject)?.get("richsync") as? JsonObject)?.get("richsync_body")) as? JsonPrimitive)
                    ?.takeIf { it.isString }?.content
                if (richsync != null && JsText.trim(richsync).isNotEmpty()) {
                    val lines = LyricsProviders.musixmatchRichSync(richsync)
                    if (lines.any { !it.words.isNullOrEmpty() }) return result("Musixmatch", lines)
                }
            }
        }
        if (track.hasSubtitles) {
            val body = mxSignedGet { token ->
                "$MX_BASE/track.subtitle.get?" + JsText.query("app_id" to MX_APP_ID, "format" to "json", "track_id" to track.id, "subtitle_format" to "mxm", "usertoken" to token)
            }
            if (body != null) {
                val subtitle = ((((((parse(body) as? JsonObject)?.get("message") as? JsonObject)?.get("body") as? JsonObject)?.get("subtitle") as? JsonObject)?.get("subtitle_body")) as? JsonPrimitive)
                    ?.takeIf { it.isString }?.content
                if (subtitle != null && JsText.trim(subtitle).isNotEmpty()) {
                    val lrc = LyricsProviders.musixmatchSubtitleToLrc(subtitle)
                    if (lrc != null) {
                        val lines = LyricsParser.lrc(lrc)
                        if (lines.isNotEmpty()) return result("Musixmatch", lines)
                    }
                }
            }
        }
        return null
    }

    // ------------------------------------------------------------ Genius

    /** The lyric containers of a Genius page as text, furniture removed (Jsoup stands in for jsdom). */
    private fun geniusExtractLyrics(html: String): String? {
        val doc = Jsoup.parse(html)
        var containers = doc.select("div[data-lyrics-container=true]")
        if (containers.isEmpty()) containers = doc.select("div.lyrics")
        if (containers.isEmpty()) return null
        val parts = ArrayList<String>()
        for (container in containers) {
            container.select("[data-exclude-from-selection=true], .LyricsHeader__Container, .SongBioPreview__Container, .InreadAd__Container, button, script, style")
                .forEach { it.remove() }
            container.select("br").forEach { it.replaceWith(TextNode("\n")) }
            container.select("p").forEach { p: Element -> p.before(TextNode("\n")) }
            val text = container.wholeText()
            if (JsText.trim(text).isNotEmpty()) parts += text
        }
        return LyricsProviders.geniusCleanText(parts.joinToString("\n"))
    }

    private suspend fun fetchGenius(q: LyricQuery): ProviderResult? {
        val artist = TitleMatch.searchArtist(q.artist)
        val title = TitleMatch.queryTitle(q.title)
        if (title.isEmpty()) return null
        val cleanTitle2 = LyricsProviders.geniusCleanQuery(title)
        class Attempt(val query: String, val title: String, val artist: String)
        val attempts = ArrayList<Attempt>()
        fun push(query: String, t: String, a: String) {
            val trimmed = JsText.trim(query)
            if (trimmed.isNotEmpty() && attempts.none { it.query == trimmed }) attempts += Attempt(trimmed, t, a)
        }
        if (artist.isNotEmpty()) {
            push("$artist $title", title, artist)
            if (!cleanTitle2.equals(title, ignoreCase = true)) push("$artist $cleanTitle2", cleanTitle2, artist)
        }
        push(cleanTitle2.ifEmpty { title }, cleanTitle2.ifEmpty { title }, artist)

        // The User-Agent deliberately claims nothing: Genius sits behind Cloudflare, which challenges a browser-claiming agent.
        val headers = mapOf(
            "User-Agent" to GENIUS_AGENT,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,application/json,*/*;q=0.8",
            "Accept-Language" to "en-US,en;q=0.9",
        )
        var songUrl: String? = null
        for (attempt in attempts) {
            val body = net.getText("https://genius.com/api/search/multi?q=${JsText.encodeUriComponent(attempt.query)}", 8000, headers) ?: continue
            try {
                val sections = (((parse(body) as? JsonObject)?.get("response") as? JsonObject)?.get("sections") as? JsonArray) ?: continue
                val songSection = sections.firstOrNull { (it as? JsonObject)?.get("type").jsString() == "song" } as? JsonObject
                val hits = (songSection?.get("hits") as? JsonArray) ?: JsonArray(emptyList())
                val candidates = JsonArray(hits.mapNotNull { h ->
                    val r = ((h as? JsonObject)?.get("result")) as? JsonObject ?: return@mapNotNull null
                    buildJsonObject {
                        r["url"]?.let { put("url", it) }
                        r["path"]?.let { put("path", it) }
                        r["title"]?.let { put("title", it) }
                        r["artist_names"]?.let { put("artistNames", it) }
                    }
                })
                val best = LyricsProviders.geniusBestMatch(candidates.toString(), attempt.title, attempt.artist, q)
                if (best != null) {
                    songUrl = best
                    break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // next attempt
            }
        }
        val url = songUrl ?: return null
        val html = net.getText(url, 9000, headers) ?: return null
        val text = geniusExtractLyrics(html)
        return if (text != null) ProviderResult("Genius", false, emptyList(), text) else null
    }

    // ------------------------------------------------------------ priority order + fetchLyrics

    class Pick(val pick: ProviderResult?, val settled: Map<Int, ProviderResult?>)

    /**
     * Take the sources' answers in priority order. Every source but the lazy ones is asked at once, and their answers are awaited
     * one at a time in order, so a lower source finishing first never beats one still pending above it. A word-timed answer wins
     * outright; with [prioritizeWordSync] off so does any timed answer. Otherwise the first answer is kept as the fallback and the
     * rest of the list is searched for word timing. A lazy source (Genius) is only asked when nothing above it answered.
     */
    suspend fun takeInPriorityOrder(
        starts: List<suspend () -> ProviderResult?>,
        lazy: List<Boolean>,
        prioritizeWordSync: Boolean,
        ceilingMs: Long = SWEEP_CEILING_MS,
    ): Pick = coroutineScope {
        // a source that has nothing answers null, which a ConcurrentHashMap refuses to hold
        val settled = java.util.Collections.synchronizedMap(HashMap<Int, ProviderResult?>())
        val racing = arrayOfNulls<Deferred<ProviderResult?>>(starts.size)
        fun begin(i: Int): Deferred<ProviderResult?> = async {
            val r = try { starts[i]() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            settled[i] = r
            r
        }
        starts.indices.forEach { i -> if (!lazy[i]) racing[i] = begin(i) }
        val deadline = System.currentTimeMillis() + ceilingMs
        var fallback: ProviderResult? = null
        var picked: ProviderResult? = null
        var done = false
        for (i in starts.indices) {
            if (lazy[i] && fallback != null) continue
            val job = racing[i] ?: begin(i).also { racing[i] = it }
            // A lazy source runs whenever nothing answered, however late that is; the others are waited on up to the ceiling,
            // but an answer that has already landed always counts.
            val found = when {
                lazy[i] || job.isCompleted -> job.await()
                else -> withTimeoutOrNull(maxOf(0L, deadline - System.currentTimeMillis())) { job.await() }
            } ?: continue
            if (found.wordSynced || (!prioritizeWordSync && found.lines.isNotEmpty())) {
                picked = found
                done = true
                break
            }
            if (fallback == null) fallback = found
        }
        // The sources still running are of no use once the pick is made.
        currentCoroutineContext().job.cancelChildren()
        Pick(if (done) picked else fallback, synchronized(settled) { settled.toMap() })
    }

    suspend fun fetchLyrics(q: LyricQuery, prioritizeWordSync: Boolean, helpers: FetchLyricsHelpers = FetchLyricsHelpers()): FetchedLyrics? = coroutineScope {
        // Which recording is this? Settled before the sources that can name it are asked: lrc.red fetches that recording's
        // document, and LyricsPlus asks for it by ISRC. The rest don't wait for it.
        val recording = identifyRecording(this, q)
        val knownIsrc = cachedIsrc(q.id)
        val docs = SharedDocuments(this)

        val starts: List<suspend () -> ProviderResult?> = listOf(
            { fetchLrcRed(q, recording.hit, docs) },
            { fetchBini(recording.full, docs) },
            { sources.fetchBetterLyrics(q) },
            { fetchPortato(q) },
            { sources.fetchPaxSenix(q) },
            { sources.fetchLyricsPlus(q, recording.hit.await()?.isrc ?: knownIsrc) },
            { fetchUnison(q) },
            { fetchYouTubeTranscript(q, helpers.ytTranscript) },
            { fetchYouTubeMusic(q, helpers.ytMusicPlain) },
            { sources.fetchKuGou(q) },
            { sources.fetchLrclib(q) },
            { fetchMusixmatch(q) },
            { fetchGenius(q) },
        )
        val taken = takeInPriorityOrder(starts, PROVIDER_LAZY, prioritizeWordSync).pick
        // Identify and document fetches still in flight are of no use now; without this the scope would wait for them.
        currentCoroutineContext().job.cancelChildren()
        when {
            taken == null -> null
            !taken.plainText.isNullOrEmpty() -> FetchedLyrics(taken.source, false, null, taken.plainText)
            else -> FetchedLyrics(taken.source, taken.wordSynced, taken.lines, null)
        }
    }

    private companion object {
        const val BINI = "https://lyrics-api.binimum.org/"
        const val LRCRED = "https://lrc.red"
        const val IDENTIFY_TIMEOUT_MS = 2500L
        const val ISRC_CACHE_MAX = 500
        const val SWEEP_CEILING_MS = 12_000L
        const val GENIUS_AGENT = "Blutheist"
        const val MX_BASE = "https://apic.musixmatch.com/ws/1.1"
        const val MX_APP_ID = "mobile-app-v1.0"
        const val MX_FALLBACK_SECRET = "f09016176ba43a1cfd1031fbd6b3d26c"
        val API_KEY_REQUIRED = Regex("API key required", RegexOption.IGNORE_CASE)
        val MX_SCRIPT = Regex("src=[\"']([^\"']*/_next/static/chunks/pages/_app-[^\"']+\\.js)[\"']", RegexOption.IGNORE_CASE)
        val MX_ENCODED = Regex("from\\(\\s*[\"']([^\"']+)[\"']\\s*\\.split")

        /** lrc.red, BiniLyrics, BetterLyrics, Portato, PaxSenix, LyricsPlus, Unison, YouTube Captions, YouTube Music, KuGou, LRCLIB, Musixmatch, Genius (lazy). */
        val PROVIDER_LAZY = listOf(false, false, false, false, false, false, false, false, false, false, false, false, true)
    }
}
