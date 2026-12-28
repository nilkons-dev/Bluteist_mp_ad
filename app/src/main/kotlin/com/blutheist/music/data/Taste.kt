package com.blutheist.music.data

import com.blutheist.music.backend.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow

/** The part of src/lib/recs/taste.ts the stores need (the rest arrives with the recommendation engine). */
const val DAY_MS = 86_400_000L

@Serializable enum class ListenOutcome { @SerialName("done") DONE, @SerialName("part") PART, @SerialName("skip") SKIP }

@Serializable
data class JournalEntry(
    /** the song as it played, trimmed to what replaying it needs */
    val track: Track,
    /** when the listen ended (ms) — the moment its outcome was known */
    val at: Long,
    /** seconds actually heard */
    val heard: Int,
    val out: ListenOutcome,
)

/** 1 now, 0.5 one half-life ago, fading toward 0. */
fun fade(ageMs: Double, halfLifeMs: Double): Double = if (ageMs <= 0) 1.0 else 0.5.pow(ageMs / halfLifeMs)

fun artistKeyOf(name: String): String = name.trim().lowercase()

/** Did the listener walk away from this track? Conservative: known duration, a few seconds heard, an early exit. */
fun isEarlyExit(playedSec: Double, durationSec: Double): Boolean {
    if (playedSec < 4) return false
    if (!(durationSec > 30)) return false
    val exitWindow = min(durationSec * 0.4, 120.0)
    return playedSec < exitWindow && playedSec < durationSec * 0.9
}

/** How a listen ended; null for a click-through too short to mean anything. */
fun outcomeOf(heardSec: Double, durationSec: Double): ListenOutcome? {
    if (!(heardSec >= 4)) return null
    if (isEarlyExit(heardSec, durationSec)) return ListenOutcome.SKIP
    // Crossfades and trimmed silences end songs early: 70% heard is a finish. Unknown length: two minutes.
    val full = if (durationSec > 30) heardSec >= durationSec * 0.7 else heardSec >= 120
    return if (full) ListenOutcome.DONE else ListenOutcome.PART
}

@Serializable data class Faded(val n: Double, val at: Long)

fun fadedCount(entry: Faded?, now: Long, halfLifeMs: Double): Double = if (entry != null) entry.n * fade((now - entry.at).toDouble(), halfLifeMs) else 0.0

internal fun jsRound(x: Double): Long = floor(x + 0.5).toLong()
