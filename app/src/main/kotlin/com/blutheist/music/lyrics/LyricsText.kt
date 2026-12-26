package com.blutheist.music.lyrics

import com.blutheist.music.backend.JsSpace
import kotlin.math.abs
import kotlin.math.floor

/** lib/lyricsLines.ts, lib/lyricsPhrases.ts and the pure part of lib/lyricsOffset.ts (all small, so Kotlin, not Rust). */
object LyricsText {
    private val LABEL = Regex("^\\[[^\\]]*\\]$")

    /** `visibleLyricLines`: drops the credit / backing-vocal head and [label] lines; gap markers stay. */
    fun <T> visibleLines(synced: List<T>, text: (T) -> String, time: (T) -> Double, gap: (T) -> Boolean): List<T> {
        val first = synced.indexOfFirst { l ->
            val t = JsSpace.trim(text(l))
            !gap(l) && text(l).isNotEmpty() && !t.startsWith("[") && !t.startsWith("(") && time(l) > 0
        }
        val head = if (first < 0) synced.size else first
        return synced.filterIndexed { i, l -> gap(l) || (text(l).isNotEmpty() && i >= head && !LABEL.matches(JsSpace.trim(text(l)))) }
    }

    /** One press of [ or ]: this much earlier or later. */
    const val NUDGE_STEP = 0.25
    private const val NUDGE_LIMIT_SEC = 10.0
    private const val NUDGE_KEEP = 500

    /** `nextNudges`: a song's nudge after one more step (0 drops it); the oldest entries go past the cap. */
    fun nextNudges(nudges: Map<String, Double>, id: String, delta: Double): Map<String, Double> {
        val sum = minOf(NUDGE_LIMIT_SEC, maxOf(-NUDGE_LIMIT_SEC, (nudges[id] ?: 0.0) + delta))
        val value = floor(sum * 100 + 0.5) / 100
        val kept = nudges.entries.filter { it.key != id }.map { it.key to it.value }
        val all = if (value == 0.0) kept else kept + (id to value)
        return all.takeLast(NUDGE_KEEP).toMap()
    }

    /** "0.25 s later", "1 s earlier", or "In sync". Positive = lyrics later. */
    fun describeShift(seconds: Double): String {
        if (seconds == 0.0 || seconds.isNaN()) return "In sync"
        val n = floor(abs(seconds) * 100 + 0.5) / 100
        val shown = if (n == floor(n)) n.toLong().toString() else n.toString()
        return "$shown s ${if (seconds > 0) "later" else "earlier"}"
    }

    /** Shown while a lookup is in flight. Pick once per track (`random()`), then hold it. */
    val LOADING_LINES: List<String> = listOf(
  "Getting the lyrics",
  "Finding the words",
  "Fetching the verses",
  "Lyrics are loading",
  "Checking the lyric sheet",
  "Searching the songbook",
  "Lining up the lyrics",
  "Words are on the way",
  "Checking the archives",
  "Finding the right words",
  "Lyrics are coming together",
  "Almost found the words",
    )

    /** Shown by the player strip while the song builds toward its first sung line. */
    val INTRO_LINES: List<String> = listOf(
  "The beat is landing",
  "The song is starting",
  "Warming up",
  "Setting the mood",
  "Bass first, words later",
  "Wait for it",
  "Feel that build",
  "Just the groove for now",
  "The hook is on the way",
  "Let it breathe",
  "Cue the vocals",
  "First notes in",
    )
}
