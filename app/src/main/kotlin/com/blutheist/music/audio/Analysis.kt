package com.blutheist.music.audio

import com.blutheist.music.backend.Track

/** A beat grid over a stretch of a song: tempo and the time of the beat the stretch is measured at. */
data class BeatGrid(val bpm: Double, val at: Double)

/** What a song's one analysis finds (src/lib/analysis.ts `TrackAnalysis`). Seconds are on the song's own clock. */
data class TrackAnalysis(
    /** leading silence */
    val head: Double,
    /** trailing silence */
    val tail: Double,
    /** integrated loudness (BS.1770, gated); null when silent or unmeasurable */
    val lufs: Double?,
    /** first musical onset */
    val onset: Double?,
    /** beat grid over ~15 s after [head]; `at` = first beat at/after head */
    val intro: BeatGrid?,
    /** beat grid over ~15 s before the end of sound; `at` = last beat before the end of sound */
    val outro: BeatGrid?,
)

/** The song analysis the controller asks for (Skip silence, Automix, loudness measuring). Step 4-3b-2b supplies the real one. */
interface TrackAnalyser {
    /** The analysis if it already ran, else null (never starts one). */
    fun peek(id: String): TrackAnalysis?
    /** The song's analysis (one download, one decode, shared); null when it failed or was dropped. */
    suspend fun analyse(track: Track): TrackAnalysis?
}
