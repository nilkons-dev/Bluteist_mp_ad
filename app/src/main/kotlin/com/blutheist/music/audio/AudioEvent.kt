package com.blutheist.music.audio

/**
 * One event from a deck, identical in shape to the "audio" events of the WebView build.
 * type: loadedmetadata, canplay, waiting, playing, pause, ended, seeked, error, tick (every 250 ms while playing),
 *       chained, advanced, runwaylost.  pos / dur / buf are milliseconds (dur is -1 until known).
 */
data class AudioEvent(
    val id: Int,
    val gen: Int,
    val type: String,
    val pos: Long = 0,
    val dur: Long = -1,
    val buf: Long = 0,
    val code: Int? = null,
    val message: String? = null,
    val mid: String? = null,
    val from: Int? = null,
)

/** A queued song of the runway (the songs after the current one that the player moves through by itself). */
data class RunwayItem(
    val id: String,
    val url: String,
    val vol: Float = 1f,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val art: String = "",
    /** seconds, 0 when unknown */
    val dur: Double = 0.0,
)

data class RunwayResult(val ok: Boolean, val why: String? = null, val native: String? = null)

/** What the lock screen / notification shows. */
data class NowPlaying(
    val title: String,
    val artist: String,
    val album: String,
    val art: String,
    val durationMs: Long,
)
