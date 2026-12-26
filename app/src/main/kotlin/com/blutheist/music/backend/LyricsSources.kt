package com.blutheist.music.backend

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * The network side of the lyric providers (ported from electron/lyrics.ts). What a provider's answer MEANS lives in Rust
 * ([LyricsProviders], [LyricsParser], [TitleMatch]); this class decides which requests to send and in what order.
 * Every `fetchX` returns null when the provider has nothing for the playing recording.
 */
class LyricsSources(private val net: LyricsNet = LyricsNet()) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String?): JsonElement? = body?.let { try { json.parseToJsonElement(it) } catch (_: Exception) { null } }
    private fun result(source: String, lines: List<LyricLine>): ProviderResult? = LyricsParser.toResult(source, lines)

    // ------------------------------------------------------------------ LRCLIB

    private suspend fun lrclibGet(path: String): String? = net.getText("https://lrclib.net/api$path", 7000)

    suspend fun fetchLrclib(q: LyricQuery): ProviderResult? {
        val artist = TitleMatch.searchArtist(q.artist)
        val stripped = TitleMatch.queryTitle(q.title)
        if (stripped.isEmpty()) return null
        val enc = JsText::encodeUriComponent
        // The rendition the upload names is queried first: "(Sped Up)" is a real catalogue entry often enough.
        val full = JsText.trim(TitleMatch.cleanTitle(q.title))
        val titles = if (full.isNotEmpty() && !full.equals(stripped, ignoreCase = true)) listOf(full, stripped) else listOf(stripped)

        var plainOnly: ProviderResult? = null
        for (title in titles) {
            if (artist.isNotEmpty() && q.duration > 0) {
                val album = if (q.album.isNullOrEmpty()) "" else "&album_name=${enc(TitleMatch.cleanTitle(q.album))}"
                val body = lrclibGet("/get?artist_name=${enc(artist)}&track_name=${enc(title)}$album&duration=${JsText.round(q.duration).toLong()}")
                val rec = parse(body) as? JsonObject
                // Asked with the stripped title, /get answers with the plain song for a version upload.
                val exact = if (rec != null && TitleMatch.namesRecording(
                        rec.str("trackName"), rec.str("artistName"), q.title, q.artist, q.duration,
                        rec["duration"].let { d -> if (d is JsonPrimitive) (d.doubleOrNull ?: d.content.toDoubleOrNull() ?: Double.NaN) else Double.NaN },
                    )
                ) LyricsProviders.lrclibRecord(rec.toString()) else null
                // The exact match takes synced lyrics only: a plain-only record can have a synced sibling the searches find.
                if (exact != null && exact.lines.isNotEmpty()) return exact
                plainOnly = plainOnly ?: exact
            }
            if (artist.isNotEmpty()) {
                val hit = lrclibGet("/search?track_name=${enc(title)}&artist_name=${enc(artist)}")?.let { LyricsProviders.lrclibSearchHit(it, q) }
                if (hit != null) return hit
            }
        }
        val qResults = lrclibGet("/search?q=${enc("$artist $stripped".trim())}")
        return qResults?.let { LyricsProviders.lrclibSearchHit(it, q) } ?: plainOnly
    }

    // ------------------------------------------------------------------ KuGou

    private class KuCandidate(val id: String, val accessKey: String, val song: String, val duration: Double)

    private suspend fun kugouDownload(id: String, accessKey: String): String? {
        val body = net.getText(
            "https://lyrics.kugou.com/download?" + JsText.query("fmt" to "lrc", "charset" to "utf8", "client" to "pc", "ver" to "1", "id" to id, "accesskey" to accessKey)
        ) ?: return null
        val content = (parse(body) as? JsonObject)?.get("content") as? JsonPrimitive ?: return null
        if (!content.isString) return null
        return try {
            // Node's base64 decoder accepts the URL-safe alphabet and stray whitespace; so does this.
            String(Base64.decode(content.content.replace('-', '+').replace('_', '/'), Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun kugouSearchLyrics(hash: String?, keyword: String?, seconds: Long): List<KuCandidate> {
        val params = mutableListOf("ver" to "1", "man" to "yes", "client" to "pc")
        if (!hash.isNullOrEmpty()) {
            params += "hash" to hash
        } else {
            if (keyword.isNullOrEmpty()) return emptyList()
            params += "keyword" to keyword
            if (seconds > 0) params += "duration" to (seconds * 1000).toString()
        }
        val body = net.getText("https://lyrics.kugou.com/search?" + JsText.query(*params.toTypedArray())) ?: return emptyList()
        val candidates = ((parse(body) as? JsonObject)?.get("candidates") as? JsonArray) ?: return emptyList()
        return candidates.mapNotNull { c ->
            val o = c as? JsonObject
            val d = o?.get("duration").jsNumberOrZero()
            val id = o?.get("id").jsString()
            val key = o?.get("accesskey").jsString()
            if (id.isEmpty() || key.isEmpty()) null
            // Milliseconds, like the duration it was asked with.
            else KuCandidate(id, key, o?.get("song").jsString(), if (d > 10000) d / 1000 else d)
        }
    }

    suspend fun fetchKuGou(q: LyricQuery): ProviderResult? {
        val keyword = listOf(
            listOf(TitleMatch.kugouStripParen(TitleMatch.searchTitle(q.title)), TitleMatch.kugouStripParen(TitleMatch.searchArtist(q.artist))).filter { it.isNotEmpty() }.joinToString(" - "),
            if (q.album.isNullOrEmpty()) "" else TitleMatch.cleanTitle(q.album),
        ).filter { it.isNotEmpty() }.joinToString(" ")
        val seconds = JsText.round(q.duration).toLong()

        // Path 1: hash chain, restricted to songs that name the playing recording and run within tolerance of it.
        if (seconds > 0) {
            val songBody = net.getText(
                "https://mobileservice.kugou.com/api/v3/search/song?" +
                    JsText.query("version" to "9108", "plat" to "0", "pagesize" to "8", "showtype" to "0", "keyword" to keyword)
            )
            if (songBody != null) {
                try {
                    val info = (((parse(songBody) as? JsonObject)?.get("data") as? JsonObject)?.get("info") as? JsonArray) ?: JsonArray(emptyList())
                    class Row(val hash: String, val duration: Double?, val songname: String)
                    val rows = info.mapNotNull { it as? JsonObject }
                        .map { i -> Row(i.str("hash"), (i["duration"] as? JsonPrimitive)?.doubleOrNull, i.str("songname")) to i.str("singername") }
                        .filter { (r, singer) ->
                            r.hash.isNotEmpty() &&
                                abs((r.duration ?: -1.0) - seconds) <= KUGOU_TOLERANCE &&
                                TitleMatch.namesRecording(r.songname, singer, q.title, q.artist, q.duration, r.duration ?: Double.NaN)
                        }
                        .map { it.first }
                        .sortedBy { abs((it.duration ?: 0.0) - seconds) }
                    for (row in rows) {
                        // The lyric files filed under a song's hash can be for its other cuts too.
                        val candidate = kugouSearchLyrics(row.hash, null, 0).firstOrNull { c -> c.song.isEmpty() || TitleMatch.sameRecordingName(c.song, row.songname) } ?: continue
                        val lrc = kugouDownload(candidate.id, candidate.accessKey)
                        val length = if (candidate.duration != 0.0) candidate.duration else row.duration
                        val lines = lrc?.let { LyricsProviders.kugou(it, q, false, length) }
                        if (lines != null) return result("KuGou", lines)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // fall through to the keyword path
                }
            }
        }

        // Path 2: keyword search fallback, scored by runtime proximity. Nothing here has been checked against the
        // playing recording, so the file has to name it.
        val candidates = kugouSearchLyrics(null, keyword, seconds)
        if (candidates.isNotEmpty()) {
            var pool = candidates
            if (seconds > 0) {
                val near = pool.filter { TitleMatch.withinTolerance(it.duration, seconds.toDouble()) }
                if (near.isNotEmpty()) pool = near
            }
            pool = pool.sortedBy { abs((if (it.duration != 0.0) it.duration else 1e9) - seconds) }
            for (candidate in pool.take(3)) {
                val lrc = kugouDownload(candidate.id, candidate.accessKey)
                val lines = lrc?.let { LyricsProviders.kugou(it, q, true, candidate.duration) }
                if (lines != null) return result("KuGou", lines)
            }
        }
        return null
    }

    // ------------------------------------------------------------------ LyricsPlus

    private val plusBenched = ConcurrentHashMap<String, Long>()
    @Volatile private var plusLastGood: String? = null

    private suspend fun fetchLyricsPlusOne(host: String, q: LyricQuery, isrc: String?): List<LyricLine>? {
        // One question: catalogue name with its version words, the length, the album and — once lrc.red has named it — the ISRC.
        val params = mutableListOf("title" to TitleMatch.searchTitle(q.title), "artist" to TitleMatch.searchArtist(q.artist))
        if (q.duration > 0) params += "duration" to JsText.round(q.duration).toLong().toString()
        if (!q.album.isNullOrEmpty()) params += "album" to TitleMatch.cleanTitle(q.album)
        if (!isrc.isNullOrEmpty()) params += "isrc" to isrc
        val body = net.getText("$host/v2/lyrics/get?" + JsText.query(*params.toTypedArray()), 6000, emptyMap(),
            onUnreachable = { plusBenched[host] = System.currentTimeMillis() + LYRICSPLUS_BENCH_MS }) ?: return null
        val root = parse(body) as? JsonObject ?: return null
        // The backend breaks ties on length, which can land on a remix or a translated version; its metadata says which it sent.
        val meta = root["metadata"] as? JsonObject
        val metaTitle = (meta?.get("title") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (!metaTitle.isNullOrEmpty() && !TitleMatch.namesRecording(metaTitle, meta?.str("artist") ?: "", q.title, q.artist)) return null
        return LyricsProviders.plus(body).ifEmpty { null }
    }

    /** All mirrors are asked at once; the first to answer with something usable wins the moment it lands. */
    suspend fun fetchLyricsPlus(q: LyricQuery, isrc: String? = null): ProviderResult? {
        val now = System.currentTimeMillis()
        val awake = PLUS_MIRRORS.filter { (plusBenched[it] ?: 0L) <= now }
        val pool = awake.ifEmpty { PLUS_MIRRORS }
        val last = plusLastGood
        val hosts = if (last != null && last in pool) listOf(last) + pool.filter { it != last } else pool
        return coroutineScope {
            val answers = Channel<Pair<String, List<LyricLine>?>>(hosts.size)
            val jobs = hosts.map { host ->
                launch {
                    val lines = try { fetchLyricsPlusOne(host, q, isrc) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    answers.send(host to lines)
                }
            }
            var remaining = hosts.size
            var won: ProviderResult? = null
            while (remaining > 0 && won == null) {
                val (host, lines) = answers.receive()
                remaining -= 1
                if (lines != null) {
                    plusLastGood = host
                    won = result("LyricsPlus", lines)
                }
            }
            jobs.forEach { it.cancel() }
            won
        }
    }

    // ------------------------------------------------------------------ PaxSenix (Apple Music catalogue + lyrics proxy)

    @Volatile private var appleToken: String? = null

    private suspend fun scrapeAppleToken(): String? {
        val home = net.getText("https://music.apple.com/us/new", 8000, mapOf("User-Agent" to LyricsNet.BROWSER_UA, "Accept" to "text/html")) ?: return null
        val scriptPath = Regex("/assets/index~[^\"]+\\.js").find(home)?.value ?: return null
        val script = net.getText("https://music.apple.com$scriptPath", 8000, mapOf("User-Agent" to LyricsNet.BROWSER_UA, "Accept" to "*/*")) ?: return null
        return Regex("eyJ[A-Za-z0-9_-]+\\.eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").find(script)?.value
    }

    private suspend fun getAppleToken(): String? {
        appleToken?.let { return it }
        return scrapeAppleToken().also { appleToken = it }
    }

    private class AppleCandidate(val id: String, val name: String, val artist: String, val durationSec: Long?)

    private suspend fun appleSearch(query: String, token: String): List<AppleCandidate>? {
        val url = "https://amp-api.music.apple.com/v1/catalog/us/search?term=${JsText.encodeUriComponent(query)}&types=songs&limit=10&l=en-US"
        val body = net.getText(url, 7000, mapOf(
            "Authorization" to "Bearer $token", "Origin" to "https://music.apple.com",
            "Referer" to "https://music.apple.com/", "User-Agent" to LyricsNet.BROWSER_UA,
        )) ?: return null
        val data = ((((parse(body) as? JsonObject)?.get("results") as? JsonObject)?.get("songs") as? JsonObject)?.get("data") as? JsonArray) ?: return null
        return data.map { t ->
            val attrs = (t as? JsonObject)?.get("attributes") as? JsonObject
            val ms = attrs?.get("durationInMillis").jsNumberOrZero()
            AppleCandidate(
                (t as? JsonObject)?.get("id").jsString(), attrs.let { it?.str("name") ?: "" }, attrs?.str("artistName") ?: "",
                if (ms != 0.0) JsText.round(ms / 1000).toLong() else null,
            )
        }
    }

    /** `null` = the host never answered (do not try the next release); empty answer = it answered without lyrics. */
    private class PaxAnswer(val unreachable: Boolean, val result: ProviderResult?)

    private suspend fun paxSenixLyrics(id: String): PaxAnswer {
        var unreachable = false
        val body = net.getText("https://lyrics.paxsenix.org/apple-music/lyrics?id=${JsText.encodeUriComponent(id)}&ttml=true", 8000, emptyMap(), onUnreachable = { unreachable = true })
        if (body == null) return PaxAnswer(unreachable, null)
        val root = parse(body) as? JsonObject ?: return PaxAnswer(false, null)
        val structured = LyricsProviders.paxStructured(body)
        if (structured.isNotEmpty()) return PaxAnswer(false, result("PaxSenix", structured))
        // ttml=true makes `content` the TTML document itself; older responses carried it as `ttmlContent`.
        for (key in listOf("ttmlContent", "content")) {
            val ttml = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            if (JsText.trim(ttml).isNotEmpty() && TT_TAG.containsMatchIn(ttml)) {
                val lines = LyricsParser.ttml(ttml)
                if (lines.isNotEmpty()) return PaxAnswer(false, result("PaxSenix", lines))
            }
        }
        for (key in listOf("elrcMultiPerson", "elrc")) {
            val elrc = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            if (JsText.trim(elrc).isNotEmpty()) {
                val lines = LyricsParser.enhancedLrc(elrc)
                if (lines.isNotEmpty()) return PaxAnswer(false, result("PaxSenix", lines))
            }
        }
        return PaxAnswer(false, null)
    }

    suspend fun fetchPaxSenix(q: LyricQuery): ProviderResult? {
        val stripped = TitleMatch.queryTitle(q.title)
        val artist = TitleMatch.appleClean(TitleMatch.searchArtist(q.artist))
        if (stripped.isEmpty()) return null
        // Apple indexes the actual edits, so the rendition the upload names is queried before the stripped title.
        val full = TitleMatch.searchTitle(q.title)
        val titles = if (full.isNotEmpty() && !full.equals(stripped, ignoreCase = true)) listOf(full, stripped) else listOf(stripped)

        var token = getAppleToken() ?: return null
        suspend fun searchOnce(title: String): List<AppleCandidate>? {
            val query = listOf(title, artist).filter { it.isNotEmpty() }.joinToString(" ")
            var results = appleSearch(query, token)
            if (results == null) {
                // Apple said no — the token went stale. Mint a fresh one, once.
                appleToken = null
                token = getAppleToken() ?: return null
                results = appleSearch(query, token)
            }
            return results
        }

        fun delta(t: AppleCandidate): Double = if (q.duration <= 0 || t.durationSec == null) 99999.0 else abs(t.durationSec - q.duration)

        var pool: List<AppleCandidate> = emptyList()
        for (title in titles) {
            val named = searchOnce(title)?.filter { t ->
                t.id.isNotEmpty() && TitleMatch.namesRecording(t.name, t.artist, q.title, q.artist, q.duration, t.durationSec?.toDouble() ?: Double.NaN)
            } ?: emptyList()
            pool = named.sortedBy { delta(it) }
            if (pool.isNotEmpty()) break
        }
        if (pool.isEmpty()) return null
        // The same recording is listed under several releases and the proxy has lyrics for some only: releases of the
        // same length as the first get a turn (a 404 or a busy 503 gives the next one its turn; silence stops the search).
        val first = pool[0]
        val same = pool.filter { t -> t === first || (t.durationSec != null && first.durationSec != null && abs(t.durationSec - first.durationSec) <= LRCRED_TOLERANCE_SEC) }
        for (candidate in same.take(3)) {
            val answer = paxSenixLyrics(candidate.id)
            if (answer.unreachable) return null
            if (answer.result != null) return answer.result
        }
        return null
    }

    // ------------------------------------------------------------------ BetterLyrics

    suspend fun fetchBetterLyrics(q: LyricQuery): ProviderResult? {
        // Asked with the catalogue name and its version words at the upload's length, under each form of the credit.
        // The document names nothing to check, so a looser retry could only bring back another recording.
        for (credit in TitleMatch.creditForms(q.artist)) {
            val params = mutableListOf("s" to TitleMatch.searchTitle(q.title), "a" to credit)
            if (q.duration > 0) params += "d" to JsText.round(q.duration).toLong().toString()
            if (!q.album.isNullOrEmpty()) params += "al" to TitleMatch.cleanTitle(q.album)
            val body = net.getText("https://lyrics-api.boidu.dev/getLyrics?" + JsText.query(*params.toTypedArray())) ?: continue
            val ttml = ((parse(body) as? JsonObject)?.get("ttml") as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (!ttml.isNullOrEmpty()) result("BetterLyrics", LyricsParser.ttml(ttml))?.let { return it }
        }
        return null
    }

    private companion object {
        const val KUGOU_TOLERANCE = 8.0
        const val LRCRED_TOLERANCE_SEC = 3.0
        const val LYRICSPLUS_BENCH_MS = 10 * 60_000L
        val TT_TAG = Regex("<tt[\\s>]", RegexOption.IGNORE_CASE)
        val PLUS_MIRRORS = listOf(
            "https://lyricsplus.prjktla.my.id", "https://lyricsplus.atomix.one", "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.workers.dev", "https://lyricsplus-seven.vercel.app", "https://lyrics-plus-backend.vercel.app",
        )
    }
}
