package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class LyricWord(val start: Double, val end: Double, val text: String)

/** Same shape as SyncedLyricLine in the WebView build. All times are seconds. */
@Serializable data class LyricLine(
    val time: Double,
    val text: String,
    val words: List<LyricWord>? = null,
    val end: Double? = null,
    val gap: Boolean? = null,
    /** Background vocals sung under this line, with their own timing. */
    val bg: LyricBg? = null,
    /** The provider's romanized reading of a non-Latin line. */
    val roman: String? = null,
)

@Serializable data class LyricBg(val text: String, val words: List<LyricWord>? = null)

/** A provider's answer: synced [lines] (with instrumental gaps) or, when nothing was timed, only [plainText]. */
@Serializable data class ProviderResult(
    val source: String,
    val wordSynced: Boolean,
    val lines: List<LyricLine>,
    val plainText: String? = null,
)

/** What an unknown provider payload turned out to be: timed [lines], or untimed [plain] text. */
@Serializable data class ProviderPayload(val lines: List<LyricLine>? = null, val plain: String? = null)

/** LRC parsing runs in Rust (ported 1:1, verified against the original TypeScript by golden tests). */
object LyricsParser {
    private val json = Json { ignoreUnknownKeys = true }
    private fun parse(raw: String, mode: Int): List<LyricLine> =
        try { json.decodeFromString<List<LyricLine>>(NativeBridge.parseLyrics(raw, mode)) } catch (_: Exception) { emptyList() }

    fun lrc(raw: String) = parse(raw, 0)
    fun enhancedLrc(raw: String) = parse(raw, 1)
    fun karaoke(raw: String) = parse(raw, 2)
    fun looksLikeKaraoke(raw: String): Boolean = try { NativeBridge.parseLyrics(raw, 3) == "true" } catch (_: Exception) { false }

    private fun op(op: Int, input: String, arg: String = ""): String =
        try { NativeBridge.lyricsOp(op, input, arg) } catch (_: Exception) { "null" }

    /** Apple-style word-timed TTML. */
    fun ttml(raw: String): List<LyricLine> =
        try { json.decodeFromString<List<LyricLine>>(op(0, raw)) } catch (_: Exception) { emptyList() }

    /** Any provider payload: JSON wrappers, code fences, escaped TTML, karaoke, (enhanced) LRC or plain text. Null when unusable. */
    fun providerAny(raw: String): ProviderPayload? =
        try { json.decodeFromString<ProviderPayload?>(op(1, raw)) } catch (_: Exception) { null }

    /** Shapes parsed lines into a provider answer, adding instrumental-gap markers; null when empty. */
    fun toResult(source: String, lines: List<LyricLine>): ProviderResult? =
        try { json.decodeFromString<ProviderResult?>(op(2, json.encodeToString(lines), source)) } catch (_: Exception) { null }
}
