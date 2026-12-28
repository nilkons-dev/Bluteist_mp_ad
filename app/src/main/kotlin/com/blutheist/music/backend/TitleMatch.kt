package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Title / artist cleaning and recording-name matching (Rust, verified against the original TypeScript by ~3,400 golden cases). */
object TitleMatch {
    fun cleanTitle(t: String) = NativeBridge.titleOp(0, t)
    /** Title for provider queries: parentheticals stripped too. */
    fun queryTitle(t: String) = NativeBridge.titleOp(1, t)
    /** The title as a catalogue files it. */
    fun searchTitle(t: String) = NativeBridge.titleOp(2, t)
    fun searchArtist(a: String) = NativeBridge.titleOp(3, a)
    fun plainWords(s: String) = NativeBridge.titleOp(4, s)
    /** Whether the credit names at least one artist (`artistNames(x).length > 0` in the original). */
    fun hasArtistNames(a: String): Boolean = NativeBridge.titleOp(6, a) == "true"

    fun creditForms(a: String): List<String> =
        try { Json.decodeFromString(ListSerializer(String.serializer()), NativeBridge.titleOp(5, a)) } catch (_: Exception) { listOf(searchArtist(a)) }

    fun namesRecording(
        name: String, artist: String, queryTitle: String, queryArtist: String,
        queryDurationSec: Double = 0.0, entryLengthSec: Double = Double.NaN, plainText: Boolean = false,
    ) = NativeBridge.namesRecording(name, artist, queryTitle, queryArtist, queryDurationSec, entryLengthSec, plainText)

    fun withinTolerance(recordSec: Double, playingSec: Double): Boolean {
        if (recordSec == 0.0 || recordSec.isNaN() || playingSec == 0.0 || playingSec.isNaN()) return true
        return Math.abs(recordSec - playingSec) <= maxOf(12.0, playingSec * 0.08)
    }

    /** Whether two titles are the same recording by name, version words included. */
    fun sameRecordingName(a: String, b: String): Boolean =
        try { NativeBridge.providerOp(15, a, b) == "true" } catch (_: Exception) { false }

    /** Apple's search wants no "(Official Video)"-style brackets. */
    fun appleClean(s: String): String =
        try { Json.decodeFromString(String.serializer(), NativeBridge.providerOp(16, s, "")) } catch (_: Exception) { s.trim() }

    /** KuGou's keyword without bracketed asides. */
    fun kugouStripParen(s: String): String =
        try { Json.decodeFromString(String.serializer(), NativeBridge.providerOp(17, s, "")) } catch (_: Exception) { s }
}
