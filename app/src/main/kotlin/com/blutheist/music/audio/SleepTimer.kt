package com.blutheist.music.audio

import android.os.SystemClock
import com.blutheist.music.data.LocalStop
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.RoomStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Sleep timer (src/lib/sleepTimer.ts): stop the music after a while, or when the song that's playing ends. The last 10 seconds
 * fade out (the controller multiplies its volume by [State.level]) and then playback pauses. "End of this song" also stops a
 * crossfade, repeat or AutoPlay from carrying on. Nothing is saved. Runs on the main thread.
 */
class SleepTimer(
    private val scope: CoroutineScope,
    private val player: PlayerStore,
    private val room: RoomStore,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    data class State(
        /** [clock] time when the timer runs out; null when off or in end-of-song mode */
        val endsAt: Long? = null,
        val endOfSong: Boolean = false,
        /** 1 normally, gliding to 0 over the final fade */
        val level: Double = 1.0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var ticker: Job? = null

    fun start(minutes: Double) {
        val m = Math.min(MAX_MINUTES.toDouble(), Math.max(1.0, Math.floor(minutes + 0.5)))
        stopTicker()
        _state.value = State(endsAt = clock() + (m * 60_000).toLong())
        startTicker()
    }

    fun startEndOfSong() {
        stopTicker()
        _state.value = State(endOfSong = true)
        startTicker()
    }

    fun cancel() {
        stopTicker()
        _state.value = State()
    }

    private fun startTicker() { ticker = scope.launch { while (true) { delay(250); tick() } } }
    private fun stopTicker() { ticker?.cancel(); ticker = null }

    private fun tick() {
        val s = _state.value
        var level = 1.0
        if (s.endsAt != null) {
            val left = s.endsAt - clock()
            if (left <= 0) {
                stopTicker()
                // In a room only this phone stops; the room plays on.
                room.stopHere(LocalStop.UntilPlay) { player.setPlaying(false) }
                _state.value = _state.value.copy(endsAt = null)
                // Full volume again once the pause has glided out.
                scope.launch { delay(500); _state.value = _state.value.copy(level = 1.0) }
                return
            }
            level = fadeLevel(left)
        } else if (s.endOfSong) {
            val p = player.state.value
            if (p.duration > 0) level = fadeLevel(((p.duration - p.position) * 1000).toLong())
        }
        if (level != s.level) _state.value = _state.value.copy(level = level)
    }

    companion object {
        const val FADE_MS = 10_000L
        const val MAX_MINUTES = 12 * 60

        /** Volume multiplier with [remainingMs] left before the music stops. */
        fun fadeLevel(remainingMs: Long): Double = Math.min(1.0, Math.max(0.0, remainingMs.toDouble() / FADE_MS))

        /** What's left on the timer: "4:05" or "1:02:03". */
        fun formatLeft(ms: Long): String {
            val total = Math.max(0L, Math.ceil(ms / 1000.0).toLong())
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = (total % 60).toString().padStart(2, '0')
            return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
        }

        /** Minutes typed into "Custom": "90", "1:30" or "1h 30m". Null when it isn't a time. */
        fun parseMinutes(input: String): Int? {
            val t = input.trim().lowercase()
            Regex("""^(\d{1,2}):(\d{2})$""").find(t)?.let { return it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
            if (Regex("""^\d{1,4}$""").matches(t)) return t.toInt()
            val hm = Regex("""^(?:(\d{1,2})\s*h)?\s*(?:(\d{1,3})\s*m(?:in)?)?$""").find(t)
            if (hm != null && (hm.groupValues[1].isNotEmpty() || hm.groupValues[2].isNotEmpty())) {
                return (hm.groupValues[1].toIntOrNull() ?: 0) * 60 + (hm.groupValues[2].toIntOrNull() ?: 0)
            }
            return null
        }
    }
}
