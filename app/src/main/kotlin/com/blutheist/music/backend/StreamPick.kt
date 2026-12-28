package com.blutheist.music.backend

import kotlin.math.min

/** One audio rendition of a video (an adaptive audio-only format), however the extractor names its fields. */
data class Rendition(
    val itag: Int,
    val mime: String,
    /** YouTube's peak bitrate, bits per second */
    val bitrate: Int,
    val averageBitrate: Int? = null,
    val contentLength: Long? = null,
    /** "stable volume" copy */
    val isDrc: Boolean = false,
    /** false for a dubbed copy */
    val isOriginal: Boolean? = null,
    val url: String,
    val absoluteLoudnessLkfs: Double? = null,
    val loudnessDb: Double? = null,
)

data class PickedAudio(
    val url: String,
    val mime: String,
    val lufs: Double?,
    /** Which file this is. Re-resolving asks for the same one, so a seek's byte ranges keep coming from the file the player opened. */
    val itag: Int? = null,
    val clen: Long? = null,
)

data class Pin(val itag: Int?, val clen: Long? = null)

/** Audio rendition selection — the pure half of stream resolution (electron/audio-format.ts). */
object StreamPick {
    /**
     * YouTube's music ladder: 141 256k AAC-LC · 251 ~160k Opus · 140 128k AAC-LC · 250 ~95k Opus · 249 ~50k Opus · 139 48k HE-AAC.
     * Opus 251 beats AAC 140 on both bitrate and codec efficiency. Known itags rank first; unknown formats fall back to bitrate.
     */
    private val ITAG_RANK = mapOf(141 to 6, 251 to 5, 140 to 4, 250 to 3, 249 to 2, 139 to 1)

    fun audioScore(f: Rendition): Double = (ITAG_RANK[f.itag] ?: 0) * 1e9 + f.bitrate

    /**
     * Integrated loudness in LUFS: the absolute LKFS when YouTube reports it, else `loudnessDb − 14` (the attenuation its own
     * player applies to reach −14 LUFS).
     */
    fun formatLufs(absolute: Double?, loudnessDb: Double?): Double? {
        if (absolute != null && absolute.isFinite()) return absolute
        if (loudnessDb != null && loudnessDb.isFinite()) return loudnessDb - 14
        return null
    }

    fun pickAudio(renditions: List<Rendition>, maxKbps: Int? = null, mp4Only: Boolean = false, pin: Pin? = null): PickedAudio? {
        var candidates = renditions
        if (candidates.isEmpty()) return null
        // "Stable volume" (DRC) and dubbed copies reuse the plain track's itags, so ranking alone could flip between them.
        val plain = candidates.filter { !it.isDrc && it.isOriginal != false }
        if (plain.isNotEmpty()) candidates = plain
        candidates = candidates.sortedByDescending { audioScore(it) }
        // The file the player already opened wins outright.
        val pinned = pin?.itag?.takeIf { it != 0 }?.let { itag ->
            candidates.firstOrNull { it.itag == itag && (pin.clen == null || it.contentLength == null || it.contentLength == pin.clen) }
        }
        if (pinned != null) candidates = listOf(pinned)
        // Quality ceiling: best rendition at/below the cap; if only higher ones exist, take the best rather than refusing.
        // The average bitrate decides when present: "128 kbps" AAC reports a ~130k peak.
        if (pinned == null && maxKbps != null && maxKbps > 0) {
            val capped = candidates.filter { ((it.averageBitrate ?: it.bitrate) / 1000.0) <= maxKbps * 1.1 }
            if (capped.isNotEmpty()) candidates = capped
        }
        // Downloads want an AAC `.m4a`, the most portable file; with no mp4 rendition the best available is taken instead.
        if (pinned == null && mp4Only) {
            val mp4s = candidates.filter { it.mime.contains("mp4") }
            if (mp4s.isNotEmpty()) candidates = mp4s
        }
        val preferred = candidates.first()
        if (preferred.url.isEmpty()) return null
        return PickedAudio(
            preferred.url, preferred.mime.ifEmpty { "audio/mp4" }, formatLufs(preferred.absoluteLoudnessLkfs, preferred.loudnessDb),
            preferred.itag.takeIf { it > 0 }, preferred.contentLength?.takeIf { it > 0 },
        )
    }

    private val EXPIRE = Regex("[?&/]expire[=/](\\d{9,11})")

    /**
     * How long a resolved googlevideo URL may be reused: until a little before its own `expire` (they live about 6 h), else
     * 10 minutes. The margin also covers a fast local clock; a slow one just earns a 403, which re-resolving heals.
     */
    fun streamTtlMs(url: String, now: Long): Long {
        val expire = EXPIRE.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return 10 * 60_000L
        if (expire == 0L) return 10 * 60_000L
        return min(6 * 3_600_000L, maxOf(0L, expire * 1000 - now - 5 * 60_000L))
    }
}
