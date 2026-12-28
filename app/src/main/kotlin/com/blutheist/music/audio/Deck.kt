package com.blutheist.music.audio

import com.blutheist.music.util.runQuietly
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * One deck as the playback controller sees it: the audio element's state and events, over the native [AudioEngine]
 * (port of `NativeDeck` in src/mobile/nativeAudio.ts, member for member, so lib/audio.ts ports on top of it unchanged).
 * Everything runs on the main thread. Times are seconds, like an audio element's.
 */
class Deck(val id: Int, private val engine: AudioEngine) {
    class Err(val code: Int, val message: String)

    /** Receives the element events: loadedmetadata, durationchange, canplay, waiting, playing, pause, seeked, ended, timeupdate, progress, error, emptied. */
    var onEvent: ((String) -> Unit)? = null
    var onAdvance: ((String) -> Unit)? = null
    var onRunwayLost: (() -> Unit)? = null

    var error: Err? = null; private set
    var paused = true; private set
    var ended = false; private set
    var readyState = 0; private set
    /** the next song is prepared on this deck (it is the standby deck) */
    var chained = false; private set

    private val main = Handler(Looper.getMainLooper())
    private var _src = ""
    private var gen = 0
    private var pos = 0.0
    private var posAt = 0.0
    private var dur = Double.NaN
    private var buf = 0.0
    private var rate = 1.0
    private var vol = 1.0
    private var sentVol = -1.0
    private var volAt = 0.0
    private var volPending: Runnable? = null
    private var native = false
    private var cmdAt = 0.0
    private val rwUrls = LinkedHashMap<String, String>()

    private fun now(): Double = SystemClock.elapsedRealtime().toDouble()
    private fun emit(type: String) { onEvent?.invoke(type) }

    var src: String
        get() = _src
        set(url) {
            _src = url
            resetState()
            if (url.isEmpty()) {
                runQuietly { engine.clear(id, gen) }
                return
            }
            try { engine.load(id, url, 0, gen) } catch (e: Exception) { fail(e) }
            flushVolume(true)
        }

    /** `removeAttribute("src")` */
    fun removeSrc() { _src = "" }

    /** `load()`: re-requests the same source from the same second (or clears when there is none). */
    fun reload() {
        if (_src.isEmpty()) {
            resetState()
            runQuietly { engine.clear(id, gen) }
            emit("emptied")
            return
        }
        val at = Math.round(currentTime * 1000)
        resetState()
        pos = at / 1000.0
        try { engine.load(id, _src, at, gen) } catch (e: Exception) { fail(e) }
    }

    /** Starts (with the native glide). Throws when there is no source; returns false when the engine could not start. */
    fun play(): Boolean {
        if (_src.isEmpty()) throw IllegalStateException("no source")
        paused = false
        ended = false
        cmdAt = now()
        return engine.play(id, GLIDE_MS)
    }

    fun pause() {
        if (paused) return
        paused = true
        cmdAt = now()
        posAt = 0.0
        runQuietly { engine.pause(id, GLIDE_MS) }
    }

    var currentTime: Double
        get() {
            if (native && !paused && posAt != 0.0) {
                val t = pos + ((now() - posAt) / 1000.0) * rate
                return if (dur.isFinite()) minOf(t, dur) else t
            }
            return pos
        }
        set(sec) {
            if (!sec.isFinite() || sec < 0) return
            pos = sec
            posAt = now()
            ended = false
            runQuietly { engine.seek(id, Math.round(sec * 1000)) }
        }

    val duration: Double get() = dur
    /** seconds buffered from the start (the original reports one range 0..buf) */
    val bufferedEnd: Double get() = buf
    val playbackRate: Double get() = rate

    fun setPlaybackRate(r: Double) {
        if (r == rate) return
        rate = r
        runQuietly { engine.setSpeed(r.toFloat()) }
    }

    var volume: Double
        get() = vol
        set(v) { vol = v.coerceIn(0.0, 1.0); flushVolume(false) }

    /** Prepares [url] as the next song (paused, silent) to start the moment this deck's neighbour ends. */
    fun chainSrc(url: String, volume: Double) {
        _src = url
        resetState()
        val ok = try { engine.chainNext(id, url, gen, volume.toFloat()) } catch (_: Exception) { false }
        if (!ok) { _src = ""; resetState() }
    }

    fun chainStartNow(): Boolean = engine.chainStart()

    fun runwaySet(current: String, gain: Double, items: List<RunwayItem>): RunwayResult {
        for (it in items) rwUrls[it.id] = it.url
        if (rwUrls.size > 40) {
            val keep = items.map { it.id }.toSet()
            rwUrls.keys.toList().forEach { k -> if (k !in keep) rwUrls.remove(k) }
        }
        return try { engine.runwaySet(id, current, gain, items) } catch (e: Exception) { RunwayResult(false, e.message ?: e.toString()) }
    }

    fun runwayClear() { runQuietly { engine.runwayClear(id) } }

    /** Moves the native player to its next listed song; the id of the song now playing, or null. */
    fun runwaySkip(): String? {
        val mid = try { engine.runwaySkip(id) } catch (_: Exception) { null }
        if (mid.isNullOrEmpty()) return null
        adopt(mid, false)
        return mid
    }

    private fun adopt(mid: String, started: Boolean) {
        _src = rwUrls[mid] ?: _src
        ended = false
        if (started) { paused = false; native = true }
        pos = 0.0
        posAt = now()
        dur = Double.NaN
        cmdAt = now()
    }

    /** The prepared song started playing and was adopted as the session player: it is no longer "prepared". */
    fun clearChained() { chained = false }

    /** Drops a prepared song that already started (the listener moved on while the swap was in flight). */
    fun dropStartedChain() { chained = true; dropChain() }

    /** The prepared next song is no longer wanted. */
    fun dropChain() {
        val started = chained
        _src = ""
        resetState()
        runQuietly { engine.chainCancel(id, gen, started) }
    }

    private fun resetState() {
        chained = false
        gen++
        paused = true
        ended = false
        readyState = 0
        pos = 0.0
        posAt = 0.0
        dur = Double.NaN
        buf = 0.0
        native = false
        error = null
    }

    /** Sends the volume to the player, at most every 50 ms (a fade would flood it otherwise). */
    private fun flushVolume(force: Boolean) {
        val send = Runnable {
            volPending = null
            if (Math.abs(vol - sentVol) < 0.003 && !force) return@Runnable
            sentVol = vol
            volAt = now()
            runQuietly { engine.setVolume(id, vol.toFloat()) }
        }
        val wait = volAt + 50 - now()
        if (force || wait <= 0) {
            volPending?.let { main.removeCallbacks(it) }
            volPending = null
            send.run()
        } else if (volPending == null) {
            volPending = send
            main.postDelayed(send, wait.toLong().coerceAtLeast(1))
        }
    }

    private fun fail(e: Throwable) {
        error = Err(4, e.message ?: e.toString())
        emit("error")
    }

    /** An engine event for this deck. */
    fun onNative(e: AudioEvent) {
        if (e.gen != gen) return
        if (e.dur > 0) dur = e.dur / 1000.0
        if (e.pos >= 0) { pos = e.pos / 1000.0; posAt = now() }
        if (e.buf >= 0) buf = e.buf / 1000.0
        when (e.type) {
            "loadedmetadata" -> {
                readyState = maxOf(readyState, 1)
                emit("loadedmetadata"); emit("durationchange")
            }
            "canplay" -> { readyState = 4; emit("canplay") }
            "waiting" -> { readyState = 2; emit("waiting") }
            "playing" -> {
                native = true
                readyState = 4
                if (!paused) emit("playing")
                else if (now() - cmdAt > 800) { paused = false; emit("playing") }
            }
            "advanced" -> {
                val mid = e.mid
                if (!mid.isNullOrEmpty()) {
                    adopt(mid, true)
                    if (e.dur > 0) dur = e.dur / 1000.0
                    readyState = 4
                    onAdvance?.invoke(mid)
                }
            }
            "runwaylost" -> onRunwayLost?.invoke()
            "chained" -> {
                chained = true; paused = false; ended = false; native = true; readyState = 4
                cmdAt = now()
            }
            "pause" -> {
                native = false
                if (!paused) { paused = true; emit("pause") } // stopped by the system / notification, not by the controller
            }
            "seeked" -> emit("seeked")
            "ended" -> { native = false; ended = true; paused = true; emit("ended") }
            "tick" -> { emit("timeupdate"); emit("progress") }
            "error" -> {
                native = false
                error = Err(e.code ?: 4, e.message ?: "playback error")
                emit("error")
            }
        }
    }

    companion object { const val GLIDE_MS = 150 }
}
