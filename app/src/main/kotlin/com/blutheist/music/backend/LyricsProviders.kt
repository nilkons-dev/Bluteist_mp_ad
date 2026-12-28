package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The playing track, as the lyric providers need it. [duration] is seconds, 0 when unknown. */
@Serializable data class LyricQuery(val id: String, val title: String, val artist: String, val album: String? = null, val duration: Double = 0.0)

@Serializable private data class KugouArg(val title: String, val artist: String, val duration: Double, val mustName: Boolean, val length: Double? = null)

/**
 * Pure provider logic (Rust, ported 1:1 from lyrics.ts and checked against the original): what a provider's answer
 * means and which of several hits is the playing recording. The network calls live in the provider clients.
 */
object LyricsProviders {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun lines(op: Int, input: String, arg: String = ""): List<LyricLine>? =
        try { json.decodeFromString<List<LyricLine>?>(NativeBridge.providerOp(op, input, arg)) } catch (_: Exception) { null }

    private fun result(op: Int, input: String, arg: String = ""): ProviderResult? =
        try { json.decodeFromString<ProviderResult?>(NativeBridge.providerOp(op, input, arg)) } catch (_: Exception) { null }

    /** LyricsPlus (YouLy+) JSON → word-timed lines. */
    fun plus(responseJson: String): List<LyricLine> = lines(0, responseJson).orEmpty()

    /** PaxSenix's structured word-timed JSON, wherever it sits in the payload. */
    fun paxStructured(payloadJson: String): List<LyricLine> = lines(1, payloadJson).orEmpty()

    /**
     * A downloaded KuGou LRC: credits cut, "pure music" notices refused, and a file that names another recording refused.
     * [mustName]: a file that names nothing is refused too. [lengthSec]: the candidate's own length, when known.
     */
    fun kugou(lrc: String, q: LyricQuery, mustName: Boolean, lengthSec: Double? = null): List<LyricLine>? =
        lines(2, lrc, json.encodeToString(KugouArg(q.title, q.artist, q.duration, mustName, lengthSec)))

    /** Of LRCLIB's `/api/search` hits, the synced one that names the playing recording and runs closest to its length. */
    fun lrclibSearchHit(resultsJson: String, q: LyricQuery): ProviderResult? =
        result(3, resultsJson, json.encodeToString(q))

    /** One LRCLIB record (`/api/get`) as a provider answer: synced when it has ≥3 timed lines, else its plain text. */
    fun lrclibRecord(recordJson: String): ProviderResult? = result(4, recordJson)

    private fun raw(op: Int, input: String, arg: String = ""): String =
        try { NativeBridge.providerOp(op, input, arg) } catch (_: Exception) { "null" }

    private fun obj(op: Int, input: String, arg: String = ""): JsonObject? =
        try { json.parseToJsonElement(raw(op, input, arg)).let { if (it is JsonNull) null else it.jsonObject } } catch (_: Exception) { null }

    private fun text(op: Int, input: String, arg: String = ""): String? =
        try { json.parseToJsonElement(raw(op, input, arg)).let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull } } catch (_: Exception) { null }

    /** `https://lrc.red/s/{ISRC}.ttml` for a well-formed ISRC, else null. */
    fun lrcRedDocument(isrc: String?): String? = if (isrc == null) null else text(5, isrc)

    /** Of lrc.red's search hits (`hits` array JSON), the one that surely is the playing recording. */
    fun pickLrcRedHit(hitsJson: String, q: LyricQuery): JsonObject? = obj(6, hitsJson, json.encodeToString(q))

    /** Of BiniLyrics' `results` rows (array JSON), the row that IS the playing recording. */
    fun pickLrcRedRow(rowsJson: String, q: LyricQuery): JsonObject? = obj(7, rowsJson, json.encodeToString(q))

    /** How well a Musixmatch track (`{trackName, artistName, trackLength}`) matches. */
    fun mxScore(trackJson: String, title: String, artist: String, seconds: Double): Double =
        text(8, trackJson, buildJsonObject { put("title", title); put("artist", artist); put("seconds", seconds) }.toString())?.toDoubleOrNull() ?: 0.0

    /** Musixmatch rich-sync JSON → word-timed lines. */
    fun musixmatchRichSync(body: String): List<LyricLine> = lines(9, body).orEmpty()

    /** Musixmatch `mxm` subtitle JSON → LRC text (line-sync fallback), null when empty. */
    fun musixmatchSubtitleToLrc(body: String): String? = text(10, body)

    fun geniusCleanQuery(s: String): String = text(11, s) ?: s.trim()

    /** URL of the Genius hit (`[{url,path,title,artistNames}]`) that is the playing song, or null. */
    fun geniusBestMatch(candidatesJson: String, title: String, artist: String, q: LyricQuery): String? =
        text(12, candidatesJson, json.encodeToString(GeniusArg(title, artist, q.title, q.artist, q.duration)))

    /** Lyric container text of a Genius page (joined by the caller) without the site's furniture; null when nothing is left. */
    fun geniusCleanText(joined: String): String? = text(13, joined)

    /**
     * Portato's body after the checks its file needs: `{"plain":…}`, `{"lines":[…]}` with QQ's opening name line and credits
     * removed, or null when this form of the credit must be skipped (the file names another recording or outlasts the track).
     */
    fun portato(body: String, q: LyricQuery): ProviderPayload? = try {
        val o = obj(18, body, json.encodeToString(q))
        o?.let { json.decodeFromString<ProviderPayload>(it.toString()) }
    } catch (_: Exception) { null }

    /** A local file's own lyrics tag when it is timed LRC. */
    fun embeddedLrc(raw: String): ProviderResult? = try {
        obj(14, raw)?.let { o ->
            ProviderResult(o["source"]!!.jsonPrimitive.content, o["wordSynced"]!!.jsonPrimitive.content.toBoolean(),
                json.decodeFromString(o["synced"].toString()))
        }
    } catch (_: Exception) { null }
}

@Serializable private data class GeniusArg(val title: String, val artist: String, val qTitle: String, val qArtist: String, val duration: Double)
