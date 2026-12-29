/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Adapted for Blutheist on 29 December 2026 from LastWave (https://github.com/Clash-Projects/LastWave-Native),
 * Copyright (C) 2026 LastWave Authors.
 */
package com.blutheist.music.presence

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the decoder reports about the stream now playing. Unknown values stay 0 / false: nothing is guessed. */
data class AudioInfo(
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val lossless: Boolean = false,
    val atmos: Boolean = false,
)

/** One song as the card shows it. */
data class PresenceSong(
    /** YouTube video id, or null for a song that has none (a local file). */
    val videoId: String?,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    /** 0 = unknown: no progress bar. */
    val durationMs: Long,
    val positionMs: Long,
    /** The listener wants it playing (buffering counts). */
    val playing: Boolean,
    val audio: AudioInfo = AudioInfo(),
)

/**
 * The Discord "Listening to Blutheist" activity. Pure (no Android types), so it is unit-tested.
 *
 * ```
 *   Listening to Blutheist · Song title
 *   [art]  Song title
 *          Artist · Lossless · 24-bit · 96 kHz
 *          1:04 ▁▁▁▁ 3:47
 *   [ Listen On Blutheist ]  [ Get Blutheist ]
 * ```
 */
object DiscordPresence {
    /** Blutheist's own Discord application (same as the desktop app, electron/discord-rpc.ts). Public, not a secret. */
    const val APPLICATION_ID = "1573610942950809600"
    /**
     * The badge and the fallback cover, as a web address: the application's "logo" asset key works from the desktop app
     * but drew an empty black badge when sent from a phone. Moving or hiding this file breaks the badge.
     */
    const val LOGO_URL = "https://raw.githubusercontent.com/nilkons-dev/Bluteist_mp_ad/main/docs/logo.png"
    const val PROJECT_URL = "https://github.com/nilkons-dev/Bluteist_mp_ad"
    const val BUTTON_LISTEN = "Listen On Blutheist"
    const val BUTTON_GET = "Get Blutheist"

    const val MAX_FIELD = 120
    const val MAX_STATE = 125
    /** An unchanged card is pushed again at most this often; also the heartbeat. */
    const val PUSH_INTERVAL_MS = 15_000L
    /** Never push faster than this (the desktop app's gap): quick skips must not hit Discord's rate limit. */
    const val MIN_GAP_MS = 2_500L
    const val RETRY_INTERVAL_MS = 15_000L
    const val SEEK_TOLERANCE_MS = 3_000L
    /** How long an opted-in "Paused" card stays up. */
    const val PAUSED_CARD_TTL_MS = 10 * 60_000L
    private const val TYPE_LISTENING = 2

    fun clip(value: String, limit: Int = MAX_FIELD): String {
        val trimmed = value.trim()
        return if (trimmed.length > limit) trimmed.substring(0, limit - 1) + "..." else trimmed
    }

    /** Discord refuses a text field shorter than two characters. */
    private fun field(value: String): String = if (value.length >= 2) value else value.padEnd(2, '\u200B')

    fun activityName(title: String): String =
        if (title.isBlank()) "Blutheist" else "Blutheist \u00B7 " + clip(title)

    /** Artist and quality share one line: Discord on phones drops everything after a newline. */
    fun stateLine(artist: String, album: String?, quality: String): String {
        val head = artist.trim().ifEmpty { album?.trim()?.takeIf { it.isNotEmpty() } ?: "Blutheist" }
        return clip(if (quality.isEmpty()) head else "$head \u00B7 $quality", MAX_STATE)
    }

    fun qualityLine(audio: AudioInfo): String {
        val parts = mutableListOf<String>()
        val rateKhz = audio.sampleRateHz / 1000.0
        if (audio.lossless) parts += if (rateKhz > 48.0 || audio.bitDepth > 16) "Hi-Res Lossless" else "Lossless"
        if (audio.bitDepth > 0) parts += "${audio.bitDepth}-bit"
        if (rateKhz > 0.0) parts += rateLabel(rateKhz)
        if (audio.atmos) parts += "ATMOS"
        return parts.joinToString(" \u00B7 ")
    }

    fun rateLabel(rateKhz: Double): String {
        val rounded = rateKhz.roundToInt()
        return if (abs(rateKhz - rounded) < 0.05) "$rounded kHz" else String.format(Locale.US, "%.1f kHz", rateKhz)
    }

    /** Discord can only fetch a web picture (256 characters at most); anything else shows the logo. */
    fun largeImage(artworkUrl: String?): String {
        val art = artworkUrl?.trim().orEmpty()
        val web = art.startsWith("http://") || art.startsWith("https://")
        return if (web && art.length <= 256) art else LOGO_URL
    }

    /** A playing song always shows; a paused one only if opted in, after real playback, and for a limited time. */
    fun shouldShow(playing: Boolean, showWhenPaused: Boolean, pausedForMs: Long?): Boolean =
        playing || (showWhenPaused && pausedForMs != null && pausedForMs < PAUSED_CARD_TTL_MS)

    /** Everything visible that is not a position tick. */
    fun signature(song: PresenceSong): String = listOf(
        song.videoId.orEmpty(), song.title, song.artist, song.album.orEmpty(), song.artworkUrl.orEmpty(),
        song.playing.toString(), (song.durationMs / 1000L).toString(), qualityLine(song.audio),
    ).joinToString("|")

    fun buildActivity(song: PresenceSong, nowMs: Long): JsonObject {
        val title = clip(song.title)
        val album = song.album?.trim().orEmpty()
        val videoId = song.videoId?.trim().orEmpty()
        val quality = qualityLine(song.audio)
        val base = stateLine(song.artist, song.album, quality)
        val smallText = listOfNotNull("Blutheist", "Paused".takeIf { !song.playing }, quality.takeIf { it.isNotEmpty() })
            .joinToString(" \u00B7 ")

        return buildJsonObject {
            put("type", TYPE_LISTENING)
            put("name", activityName(title))
            put("details", field(title))
            put("state", field(if (song.playing) base else clip("Paused \u00B7 $base", MAX_STATE)))
            // A start/end pair: Discord moves the bar on its own clock.
            if (song.playing && song.durationMs > 0L) {
                val endMs = nowMs + (song.durationMs - song.positionMs.coerceIn(0L, song.durationMs))
                put("timestamps", buildJsonObject {
                    put("start", (endMs - song.durationMs) / 1000L)
                    put("end", endMs / 1000L)
                })
            }
            put("assets", buildJsonObject {
                put("large_image", largeImage(song.artworkUrl))
                put("large_text", field(if (album.isEmpty()) title else clip(album)))
                put("small_image", LOGO_URL)
                put("small_text", clip(smallText))
            })
            putJsonArray("buttons") {
                add(buildJsonObject {
                    put("label", BUTTON_LISTEN)
                    put("url", if (videoId.isEmpty()) PROJECT_URL else "https://www.youtube.com/watch?v=$videoId")
                })
                add(buildJsonObject {
                    put("label", BUTTON_GET)
                    put("url", PROJECT_URL)
                })
            }
            put("instance", true)
        }
    }

    /** The SET_ACTIVITY frame; a null [activity] hides the card. */
    fun frame(activity: JsonObject?, pid: Int, nonce: String): String = buildJsonObject {
        put("cmd", "SET_ACTIVITY")
        put("args", buildJsonObject {
            put("pid", pid)
            put("activity", activity ?: JsonNull)
        })
        put("nonce", nonce)
    }.toString()
}
