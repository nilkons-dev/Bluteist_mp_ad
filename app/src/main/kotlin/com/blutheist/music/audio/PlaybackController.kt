package com.blutheist.music.audio

import android.net.Uri
import android.os.SystemClock
import com.blutheist.music.backend.LocalLibrary
import com.blutheist.music.backend.Online
import com.blutheist.music.backend.StreamResolver
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.YtVideo
import com.blutheist.music.util.Artwork
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.JournalStore
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.ListeningStore
import com.blutheist.music.data.Stats
import com.blutheist.music.data.isEarlyExit
import com.blutheist.music.data.LocalStop
import com.blutheist.music.data.PlayerState
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.RepeatMode
import com.blutheist.music.data.RoomStore
import com.blutheist.music.data.SettingsStore
import com.blutheist.music.data.StreamQuality
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * The playback controller: lib/audio.ts, on the native player's two decks ([Deck]). The player store holds pure state; this class
 * owns every playback side effect: loading and starting songs (stream or local file), play/pause/seek, the level (loudness
 * leveling, volume, sleep fade), failure recovery with a rotated source, and the end of a song. Everything runs on the main
 * thread ([scope] must be main-confined), like the page it replaces, so no locking is needed.
 *
 * Built in steps (HANDOFF 4-3b-2): (a) this file's core; (b) analysis, Skip silence; (c) crossfade/blend; (d) gapless chain and
 * runway; (e) history/Stats, media-session extras, EQ.
 */
class PlaybackController(
    private val scope: CoroutineScope,
    private val engine: AudioEngine,
    private val player: PlayerStore,
    private val settings: SettingsStore,
    private val library: LibraryStore,
    private val room: RoomStore,
    private val sleep: SleepTimer,
    private val ui: UiStore,
    private val online: Online,
    private val resolver: StreamResolver,
    private val localLibrary: LocalLibrary,
    private val analyser: TrackAnalyser? = null,
    /** Listening telemetry sinks (null in tests): Stats buckets, skip signals, the Home algorithm's journal. */
    private val stats: Stats? = null,
    private val listening: ListeningStore? = null,
    private val journal: JournalStore? = null,
    /** True while a full data reset runs: telemetry is dropped then (main.ts `dataResetActive`). */
    private val resetActive: () -> Boolean = { false },
    private val now: () -> Double = { SystemClock.elapsedRealtime().toDouble() },
    /** The file address of an extracted local cover (by file name), for the lock screen. */
    private val localArtUri: (String) -> String? = { null },
    /** A downloaded song's file (path or content URI): it plays instead of the stream, offline too (stream-proxy.ts). */
    private val downloadedPath: (String) -> String? = { null },
) {
    private val decks = arrayOf(Deck(0, engine), Deck(1, engine))
    private var mainIdx = 0
    private var started = false

    private fun el(): Deck = decks[mainIdx]
    private fun standbyEl(): Deck = decks[1 - mainIdx]

    private var lastJsPlayCmd = 0.0
    private var loadedId: String? = null
    private var pendingSeek = 0.0
    private var retryCount = 0
    private var retriedAt = Double.NEGATIVE_INFINITY
    private var consecutiveFailures = 0
    private var localMissingToasted = false
    private var historyForId: String? = null
    /** Bumped by every load: a load whose source resolves after a newer one began leaves the deck to it. */
    private var loadSeq = 0
    private var loadJob: Job? = null

    // ---- transition state ----
    /** A running blend: the outgoing song keeps the main deck, the incoming one plays on the standby deck. Times are [now] ms. */
    private class Fade(val fromId: String, val toId: String, val to: Track, var startTs: Double, val durMs: Double, var pausedAt: Double? = null, var crossed: Boolean = false)
    private var fade: Fade? = null
    /** A blend being prepared (the next song loading, its plan waiting for its start) for this song. */
    private var armed: String? = null
    private val fadeToId: String? get() = fade?.toId
    private val armedToId: String? get() = armed
    private var settling = false
    /** The song an engine-driven advance is moving to: the store change it causes must not reload it. */
    private var advancingToId: String? = null
    private var fadeJob: Job? = null

    private fun playbackSettings(): PlaybackSettings {
        if (room.inRoom()) return PlaybackSettings(smartFade = false, skipSilence = false, crossfadeSeconds = 0.0, playbackSpeed = 1.0)
        val s = settings.state.value
        return PlaybackSettings(s.smartFade, s.skipSilence, s.crossfadeSeconds, if (s.playbackSpeed > 0) s.playbackSpeed else 1.0)
    }

    private data class PlaybackSettings(val smartFade: Boolean, val skipSilence: Boolean, val crossfadeSeconds: Double, val playbackSpeed: Double)

    // ============================ loudness ============================
    private val lufsBook = Loudness.Book()
    /** Songs whose loudness waits on a measurement: Piped streams (YouTube reported none) and local files without ReplayGain. */
    private val needsMeasuring = HashSet<String>()
    private class Glide(val from: Double, val at: Double)
    private val glides = HashMap<String, Glide>()
    private var glideJob: Job? = null

    private fun gainForTrack(trackId: String?): Double {
        val target = Loudness.target(settings.state.value.loudnessLevel) ?: return Loudness.MASTER_TRIM // leveling off
        val known = trackId?.let { lufsBook[it] }
        return Loudness.gainForLufs(known ?: Loudness.FALLBACK_LUFS, target) * Loudness.MASTER_TRIM
    }

    /** The level a song plays at now: its leveling gain, or part way along a glide to it. */
    private fun levelOf(trackId: String?): Double {
        val target = gainForTrack(trackId)
        val g = trackId?.let { glides[it] } ?: return target
        return Loudness.glided(g.from, target, now() - g.at)
    }

    private fun tickGlides() {
        val t = now()
        glides.entries.removeAll { t - it.value.at >= Loudness.LEVEL_GLIDE_MS }
        refreshVolumes()
        if (glides.isEmpty()) { glideJob?.cancel(); glideJob = null }
    }

    /** A song's loudness landed (YouTube's report, ReplayGain or a measurement): a song being heard glides to it. */
    private fun setLoudness(trackId: String, lufs: Double) {
        if (lufsBook[trackId] == lufs) { lufsBook.remember(trackId, lufs); return } // unchanged: it only moves up the LRU
        val st = player.state.value
        val current = st.queue.getOrNull(st.index)?.id == trackId
        val blending = fadeToId == trackId || fadeFromId() == trackId
        val from = levelOf(trackId)
        lufsBook.remember(trackId, lufs)
        // Heard already: a blend's decks, or the playing deck once it has played some of this song.
        val heard = blending || (current && st.playing && loadedId == trackId && el().currentTime > 0)
        if (heard && Math.abs(gainForTrack(trackId) - from) > 1e-4) {
            glides[trackId] = Glide(from, now())
            if (glideJob == null) glideJob = scope.launch { while (true) { delay(25); tickGlides() } }
        } else {
            glides.remove(trackId) // not heard: it takes the new level at once
        }
        if (current || blending) refreshVolumes()
    }

    private fun fadeFromId(): String? = fade?.fromId

    private fun streamKbps(): Int? = if (settings.state.value.streamingQuality == StreamQuality.LOW) 64 else null

    /** Reads a stream's loudness from its resolution (YouTube reports it) and caches the gain; best effort. */
    private fun fetchLoudness(track: Track) {
        // A downloaded file has no YouTube loudness value, so it is measured (the proxy answered `lufs: null`).
        if (downloadedPath(track.id) != null) {
            needsMeasuring.add(track.id)
            analyse(track)
            return
        }
        scope.launch {
            try {
                val stream = resolver.resolve(track.id, false, streamKbps())
                val lufs = stream.lufs
                if (lufs == null || !lufs.isFinite()) {
                    // A Piped stream: YouTube reported nothing, so measure it.
                    needsMeasuring.add(track.id)
                    analyse(track)
                } else {
                    needsMeasuring.remove(track.id)
                    setLoudness(track.id, lufs)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* metadata is best effort */ }
        }
    }

    /**
     * Pre-warm the next queue track: its loudness must be known before a crossfade starts, and its stream resolution warms up too,
     * so the transition itself never waits on a round trip.
     */
    private fun prefetchLoudness(track: Track?) {
        if (track == null) return
        if (startingSong) { whenSongStarted("loudness") { prefetchLoudness(track) }; return }
        analyse(track) // edges and beats ahead of a blend
        if (isLocal(track)) { levelLocal(track); return }
        // No cached shortcut: a replayed track knows its gain but its resolution has likely expired.
        fetchLoudness(track)
    }

    // ---- the tapped song gets the network first ----
    private var startingSong = false
    private var startingJob: Job? = null
    private val afterStart = LinkedHashMap<String, () -> Unit>()

    private fun beginStartingSong() {
        startingSong = true
        startingJob?.cancel()
        startingJob = scope.launch { delay(6000); endStartingSong() } // a slow start must not hold the preparation back forever
    }

    private fun endStartingSong() {
        startingJob?.cancel(); startingJob = null
        if (!startingSong) return
        startingSong = false
        val jobs = afterStart.values.toList()
        afterStart.clear()
        jobs.forEachIndexed { i, job -> scope.launch { delay(120L * i); try { job() } catch (_: Exception) { /* a failed preparation costs nothing */ } } }
        syncRunway()
    }

    /** Runs [fn] now, or right after the tapped song has started (the latest job per key wins). */
    fun whenSongStarted(key: String, fn: () -> Unit) { if (!startingSong) fn() else afterStart[key] = fn }

    /** A local file levels by its ReplayGain tag (reference ≈ -18 LUFS), else by a measurement. */
    private fun levelLocal(track: Track) {
        if (lufsBook.has(track.id)) return
        scope.launch {
            try {
                val gainDb = localLibrary.trackById(track.id)?.gainDb
                if (gainDb != null) { setLoudness(track.id, -18 - gainDb); return@launch }
                needsMeasuring.add(track.id)
                analyse(track)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /** A song's analysis, once, when something uses it: Skip silence and Automix its edges and beats, leveling its loudness. */
    private fun analyse(track: Track) {
        val s = playbackSettings()
        if (!s.smartFade && !s.skipSilence && track.id !in needsMeasuring) return
        // Measuring means decoding the WHOLE song (tens of MB, a long burst of CPU) right under the song that is playing; on a phone
        // that makes it stutter, so only Automix / Skip silence (which the listener asked for) may do it. STEP-b
        if (!s.smartFade && !s.skipSilence) return
        val an = analyser ?: return
        val duration = if (track.duration > 0) track.duration.toDouble() else if (loadedId == track.id && el().duration.isFinite()) el().duration else 0.0
        if (duration <= 0) return
        scope.launch {
            val a = try { an.analyse(track.copy(duration = Math.round(duration).toInt())) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (track.id in needsMeasuring) {
                needsMeasuring.remove(track.id)
                // A failed or dropped measurement isn't remembered: the fallback gain stays and the next play measures again.
                a?.lufs?.let { setLoudness(track.id, it) }
            }
            val edges = silenceEdges(track.id)
            val st = player.state.value
            if (edges == null || st.queue.getOrNull(st.index)?.id != track.id || loadedId != track.id) return@launch
            val a0 = el()
            // Trim the head only while the song has barely started.
            if (edges.head > 0.05 && a0.currentTime < Math.max(0.6, edges.head)) a0.currentTime = edges.head
            if (edges.tail > 0.05 && st.playing) armSilenceTail(edges.tail)
        }
    }

    /** A song's silent edges, when Skip silence wants them trimmed. */
    private fun silenceEdges(trackId: String?): TrackAnalysis? =
        if (trackId != null && playbackSettings().skipSilence) analyser?.peek(trackId) else null

    /** Seconds of silence the song's head holds (Skip silence), for the progress bar's start. */
    fun getHeadTrim(trackId: String): Double = silenceEdges(trackId)?.head ?: 0.0

    // ============================ volume ============================
    private fun userVolume(): Double { val s = player.state.value; return if (s.muted) 0.0 else s.volume }

    /** Pause/resume glides: the native player does the glide itself (on its own thread), so the page-side ramp only has to pause. */
    private fun startPpRamp(dir: Int) {
        if (dir == 0 && !player.state.value.playing) el().pause()
    }

    private fun stopPpRamp() { /* the native player owns the glide */ }

    /** Re-apply deck volumes for the current state (a blend's curve, or steady). */
    private fun refreshVolumes() {
        val f = fade
        if (f == null) { applyDeckVolumes(1.0, 0.0); return }
        // Same clock driveFade uses: while paused the blend holds its frozen point instead of drifting to the end of the curve.
        val theta = blendProgress(f) * (Math.PI / 2)
        applyDeckVolumes(Math.cos(theta), Math.sin(theta))
    }

    private fun blendProgress(f: Fade): Double = clamp01(((f.pausedAt ?: now()) - f.startTs) / f.durMs)

    private fun clamp01(x: Double) = Math.min(1.0, Math.max(0.0, x))

    /** Both decks' volumes from the user volume, the blend curve and each deck's own loudness level. */
    private fun applyDeckVolumes(mainGain: Double, standbyGain: Double) {
        if (!started) return
        val v = userVolume() * sleep.state.value.level
        val st = player.state.value
        val mainId = st.queue.getOrNull(st.index)?.id
        val mainLevel = levelOf(mainId)
        decks[mainIdx].volume = clamp01(v * mainGain * mainLevel)
        // The leveling level, not the volume slider or the sleep fade: headroom tied to those cancelled them out.
        applyHeadroom(clamp01(mainLevel))
        decks[1 - mainIdx].volume = clamp01(v * standbyGain * levelOf(fadeToId))
    }


    private fun applySpeed() {
        val rate = playbackSettings().playbackSpeed
        for (d in decks) d.setPlaybackRate(rate)
    }

    // ============================ boot ============================
    /** Starts the controller: decks, listeners, subscriptions. Call once after the stores are read ([engineBoot] loads the song). */
    fun start() {
        if (started) return
        started = true
        engine.setMain(0)
        applyDeckVolumes(1.0, 0.0)
        applySpeed()
        applyNativeEq()
        online.startWatching()
        scope.launch { online.reconnected.collect { reconnected() } }

        decks.forEachIndexed { i, d ->
            d.onEvent = { type -> onDeckEvent(i, d, type) }
            d.onAdvance = { mid -> if (i == mainIdx) adoptAdvance(mid) }
            d.onRunwayLost = { if (i == mainIdx) runwayLost() }
        }
        scope.launch { engine.events.collect { e -> decks.getOrNull(e.id)?.onNative(e) } }

        // the player store → side effects (zustand's subscribe: previous and next state)
        scope.launch {
            var prev = player.state.value
            player.state.collect { st -> val p = prev; prev = st; if (st !== p) onPlayerChange(st, p) }
        }
        scope.launch { var prev = settings.state.value; settings.state.collect { st ->
            val p = prev; prev = st
            applySpeed()
            if (st.loudnessLevel != p.loudnessLevel) { glides.clear(); refreshVolumes() }
            if (st.eqEnabled != p.eqEnabled || st.eqGains != p.eqGains) applyNativeEq()
        } }
        scope.launch { var prev = sleep.state.value; sleep.state.collect { st ->
            val p = prev; prev = st
            if (st.level != p.level) refreshVolumes()
            if (st.endOfSong && !p.endOfSong && (fadeToId != null || armedToId != null)) abortFade(false)
            syncRunway()
        } }
        scope.launch { var prev = room.view.value.state != null; room.view.collect { v ->
            val now = v.state != null
            if (now == prev) return@collect
            prev = now
            applySpeed()
            if (now && (fadeToId != null || armedToId != null)) abortFade(false)
        } }
    }

    /** Called once after the stores have been read. */
    fun engineBoot() {
        start()
        val st = player.state.value
        st.queue.getOrNull(st.index)?.let { loadTrack(it, false) }
    }

    // ============================ deck events ============================
    private fun onDeckEvent(i: Int, d: Deck, type: String) {
        val main = i == mainIdx
        when (type) {
            "timeupdate" -> if (main) onTimeUpdate()
            "progress", "seeked" -> if (main) updateBuffered()
            "waiting" -> if (main) player.setBuffering(true)
            "canplay" -> if (main) player.setBuffering(false)
            "pause" -> if (main && player.state.value.playing) player.setPlaying(false) // stopped by the system / notification
        }
        when (type) {
            "playing" -> {
                // the system / notification resumed it
                if (main && !player.state.value.playing && now() - lastJsPlayCmd > 800) player.setPlaying(true)
                nativeErrors[i] = 0
                onPlaying(i)
            }
            "error" -> onDeckError(i, d)
            "ended" -> if (main) onTrackEnded()
            "durationchange" -> {
                val st = player.state.value
                val cur = st.queue.getOrNull(st.index)
                if (main && cur != null && cur.duration == 0 && loadedId == cur.id) analyse(cur)
            }
        }
    }

    private val nativeErrors = intArrayOf(0, 0)

    private fun onPlaying(i: Int) {
        if (i != mainIdx) return
        player.setBuffering(false)
        endStartingSong()
        consecutiveFailures = 0
        localMissingToasted = false
        if (!eqApplied && settings.state.value.eqEnabled) applyNativeEq() // the audio session exists now
        val st = player.state.value
        val cur = st.queue.getOrNull(st.index)
        if (cur != null && historyForId != cur.id) {
            historyForId = cur.id
            library.pushHistory(cur)
            onSongStarted(cur)
        } else if (cur != null) {
            onSongResumed(cur)
        }
    }

    private fun onDeckError(i: Int, d: Deck) {
        if (++nativeErrors[i] >= 4) {
            // The native player is not working: nothing to fall back to on Android, so the failure path decides (retry, skip, stop).
        }
        if (i != mainIdx) {
            val toId = fadeToId ?: armedToId
            if (toId != null) { failedBlend = FailedBlend(loadedId, toId); abortFade(false) }
            return
        }
        val st = player.state.value
        val cur = st.queue.getOrNull(st.index) ?: return
        if (loadedId != cur.id) return
        handleFailure(cur, d.error?.message)
    }

    private class FailedBlend(val fromId: String?, val toId: String)
    private var failedBlend: FailedBlend? = null

    private fun updateBuffered() {
        val a = el()
        val dur = a.duration
        if (a.bufferedEnd > 0 && dur.isFinite() && dur > 0) player.setBuffered(Math.min(1.0, a.bufferedEnd / dur))
    }

    private var lastUiTick = 0.0
    /** In the background the progress state updates once a second, not ~4 times. */
    var isBackground: () -> Boolean = { false }

    private fun onTimeUpdate() {
        val a = el()
        val t = now()
        if (!isBackground() || t - lastUiTick >= 1000) {
            lastUiTick = t
            player.setTime(a.currentTime, a.duration)
            updateBuffered()
        }
        val st = player.state.value
        st.queue.getOrNull(st.index)?.let { accumulate(it.id, a.currentTime) }
        maybeArmTransition()
        armChain()
        syncRunway()
    }

    // ============================ the store → the decks ============================
    private fun onPlayerChange(state: PlayerState, prev: PlayerState) {
        if (!started) return
        // Songs queued while nothing ticks (paused, a queue edit) are picked up as soon as the queue changes.
        if (state.queue !== prev.queue || state.index != prev.index || state.repeat != prev.repeat) syncRunway()
        val cur = state.queue.getOrNull(state.index)
        val prevCur = prev.queue.getOrNull(prev.index)
        // Engine-driven advance (a blend completed): roles already swapped, nothing to load. The store notifies after the advance
        // call returned (a collector, not a synchronous subscriber), so the flag is consumed by the first notification, whatever it is.
        val advancing = advancingToId
        if (advancing != null) {
            advancingToId = null
            if (cur?.id == advancing && (cur.id != prevCur?.id || (state.queue === prev.queue && state.index != prev.index))) return
        }
        if (cur?.id != prevCur?.id || (state.queue === prev.queue && state.index != prev.index)) {
            // A blend, or a chained / runway song that is already playing, is adopted instead of reloaded.
            if (handleTrackChangeInFlight(cur, state, prev)) return
            abortFade(false)
            stopPpRamp()
            flushAccum("stop")
            loadTrack(cur, state.playing)
            return
        }
        val blendTo = fadeToId ?: armedToId
        if (blendTo != null && (state.seekNonce != prev.seekNonce || upNextId(state) != blendTo)) abortFade(false)
        if (state.queue !== prev.queue && cur != null && cur.id == prevCur?.id && state.position == 0.0 && prev.position > 3) {
            el().currentTime = 0.0
        }
        if (state.queue !== prev.queue && cur != null && loadedId == cur.id) {
            val following = player.upNext()
            if (following != null && following.id != upNextIdPrev(prev)) prefetchLoudness(following)
        }
        if (state.playing != prev.playing) {
            if (state.playing) {
                fadeResumeIfPaused()
                if (loadedId == cur?.id && el().src.isNotEmpty()) {
                    lastJsPlayCmd = now()
                    playDeck(el(), cur)
                    if (fadeToId == null) startPpRamp(1)
                } else if (cur != null) {
                    stopPpRamp()
                    loadTrack(cur, true)
                }
            } else {
                flushAccum("pause")
                if (fadeToId != null) { stopPpRamp(); freezeFade() } else startPpRamp(0)
                if (state.position == 0.0 && state.duration == 0.0) disarmSilenceTail()
            }
        }
        refreshVolumes()
        if (state.seekNonce != prev.seekNonce) {
            disarmSilenceTail()
            el().currentTime = state.position
            val edges = silenceEdges(cur?.id)
            if (edges != null && edges.tail > 0.05 && state.playing) armSilenceTail(edges.tail)
        }
    }

    /** The song after the current one as the store's own rule picks it, for the state [s] (the live state, or an older one). */
    private fun upNextId(s: PlayerState): String? = if (s === player.state.value) player.upNext()?.id else null
    private fun upNextIdPrev(@Suppress("UNUSED_PARAMETER") prev: PlayerState): String? = null

    private fun playDeck(d: Deck, cur: Track?) {
        try {
            if (!d.play() && cur != null) handleFailure(cur, "no source")
        } catch (e: Exception) {
            if (cur != null) handleFailure(cur, e.message)
        }
    }

    // ============================ ended ============================
    /** The sleep timer's "end of this song": stop instead of moving on (no repeat, no next song, no AutoPlay). True when it stopped playback. */
    private fun sleepStopsHere(): Boolean {
        if (!sleep.state.value.endOfSong) return false
        sleep.cancel()
        room.stopHere(LocalStop.UntilPlay) { player.setPlaying(false) }
        return true
    }

    private fun onTrackEnded() {
        val state = player.state.value
        val current = state.queue.getOrNull(state.index) ?: return
        if (loadedId != current.id) return
        if (onEndedWithChain(current, state)) return // a prepared next song already started on its own
        // A blend owns this transition: the next track is already PLAYING on the standby deck and its clock is authoritative. This
        // deck reaching its natural end IS the transition completing, so promote that deck (advancing the queue here instead
        // reloaded the very song being heard and restarted it at 0:00).
        val f = fade
        if (f != null && f.fromId == current.id) { completeTransition("outgoing-ended"); return }
        if (sleepStopsHere()) return
        if (state.repeat == RepeatMode.ONE || (state.repeat == RepeatMode.ALL && state.queue.size == 1)) {
            val a = el()
            a.currentTime = 0.0
            playDeck(a, current)
            return
        }
        player.next(false)
    }

    // ============================ loading ============================
    private fun isLocal(t: Track) = !t.localPath.isNullOrEmpty() || t.id.startsWith("local:")

    private fun loadTrack(track: Track?, autoplay: Boolean) {
        if (!started) return
        disarmSilenceTail()
        runwayReset() // a fresh source replaces the player's whole list
        beginStartingSong()
        transitionToken++
        armed = null
        val a = el()
        if (track == null) {
            loadedId = null
            historyForId = null
            a.pause()
            a.src = ""
            player.resetPlayback()
            updateMediaSession(null)
            return
        }
        loadedId = null
        historyForId = null
        glides.clear()
        retryCount = 0
        retriedAt = Double.NEGATIVE_INFINITY
        pendingSeek = player.state.value.position
        player.beginLoad(track.duration.toDouble())
        analyse(track)
        loadJob = scope.launch {
            loadUrl(track, autoplay, false)
            val st = player.state.value
            if (st.queue.getOrNull(st.index)?.id == track.id) prefetchLoudness(player.upNext())
        }
    }

    private var transitionToken = 0

    private fun localUri(path: String): String = if (path.startsWith("/")) Uri.fromFile(File(path)).toString() else path

    private suspend fun loadUrl(track: Track, autoplay: Boolean, forceRotate: Boolean) {
        val seq = ++loadSeq
        try {
            val a = el()
            if (isLocal(track)) {
                val path = localLibrary.localStreamPath(track.id)
                if (seq != loadSeq) return
                if (path.isNullOrEmpty()) throw IllegalStateException(LOCAL_MISSING)
                levelLocal(track)
                refreshVolumes()
                a.src = localUri(path)
                loadedId = track.id
                if (pendingSeek > 0) { a.currentTime = pendingSeek; pendingSeek = 0.0 }
                applySpeed()
                updateMediaSession(track)
                if (autoplay || player.state.value.playing) startPlayback(a, track) else player.setBuffering(false)
                return
            }
            if (online.isOffline() && library.state.value.downloads[track.id]?.status != DownloadStatus.DONE) {
                if (autoplay || player.state.value.playing) {
                    online.raise(track.title)
                    player.stopForOffline()
                } else player.setBuffering(false)
                return
            }
            if (forceRotate) resolver.retryStream(track.id) // a fresh resolution, from the next client
            val kbps = streamKbps()
            val uri = downloadedPath(track.id)?.let { localUri(it) } ?: YtStreamDataSource.uriFor(track.id, forceRotate, kbps).toString()
            val st0 = player.state.value
            if (st0.queue.getOrNull(st0.index)?.id != track.id || seq != loadSeq) return // user moved on
            fetchLoudness(track)
            a.src = uri
            refreshVolumes()
            loadedId = track.id
            val trim = silenceEdges(track.id)
            if (pendingSeek > 0) { a.currentTime = pendingSeek; pendingSeek = 0.0 }
            else if (trim != null && trim.head > 0.05) a.currentTime = trim.head
            applySpeed()
            updateMediaSession(track)
            if (autoplay || player.state.value.playing) startPlayback(a, track) else player.setBuffering(false)
            if (trim != null && trim.tail > 0.05 && player.state.value.playing) armSilenceTail(trim.tail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val st = player.state.value
            if (st.queue.getOrNull(st.index)?.id != track.id || seq != loadSeq) return
            handleFailure(track, e.message)
        }
    }

    private fun startPlayback(a: Deck, track: Track) {
        lastJsPlayCmd = now()
        if (!a.play()) handleFailure(track, "no source")
    }

    private fun handleFailure(track: Track, err: String?) {
        val state = player.state.value
        if (state.queue.getOrNull(state.index)?.id != track.id) return
        player.setBuffering(false)
        if (!state.playing) return
        val deckAt = el().currentTime
        val at = if (deckAt > 1) deckAt else player.state.value.position
        if (retryCount < 1 || at - retriedAt > 30) {
            retryCount += 1
            retriedAt = at
            pendingSeek = at
            loadJob = scope.launch { loadUrl(track, true, true) }
            return
        }
        if (room.inRoom()) {
            ui.toast("Couldn't play \"${Format.shortTitle(track.title)}\" on this computer. The room plays on.", ToastKind.ERROR)
            room.stopHere(LocalStop.UntilNextSong(track.id)) { player.setPlaying(false) }
            return
        }
        consecutiveFailures += 1
        val local = isLocal(track)
        val unreadable = local && err != LOCAL_MISSING
        val localGoneMsg = if (unreadable) "Couldn't play \"${Format.shortTitle(track.title)}\": Blutheist can't play this file's format."
        else "Couldn't play \"${track.title}\" — its local file can't be reached on this device. Re-add the folder in Local Music to relink your songs."
        if (state.playing && consecutiveFailures <= MAX_SKIPS) {
            if (local) {
                if (!localMissingToasted) { localMissingToasted = true; ui.toast(localGoneMsg, ToastKind.WARNING, 7000) }
            } else ui.toast("Couldn't play \"${Format.shortTitle(track.title)}\" — skipping", ToastKind.ERROR)
            player.next(false)
        } else {
            player.stopWithError("Playback failed")
            if (local) { localMissingToasted = false; ui.toast(localGoneMsg, ToastKind.WARNING, 7000) }
            else ui.toast("Couldn't play \"${Format.shortTitle(track.title)}\"", ToastKind.ERROR)
        }
    }

    // ============================ media session ============================
    private fun updateMediaSession(track: Track?) {
        if (track == null) return
        engine.setNowPlaying(NowPlaying(track.title, track.artist, track.album ?: "Blutheist", lockArt(track.thumb), track.duration * 1000L))
    }


    // ============================ transitions (crossfade / Automix blend) ============================
    /** Blends use the songs' real edges with Automix or Skip silence on. */
    private fun blendEdges(): Boolean { val s = playbackSettings(); return s.smartFade || s.skipSilence }

    /**
     * Shortly before the end of the song, the NEXT one is prepared on the standby deck and the blend starts on time. (In the
     * background the native runway carries the hand-over instead, exactly as the original did with the screen off.)
     */
    private fun maybeArmTransition() {
        if (fade != null || armed != null) return
        if (pageHidden()) return // in the background the native runway carries the hand-over (as in the original: no blend with the screen off)
        if (sleep.state.value.endOfSong) return // the music stops when this song ends
        val s = playbackSettings()
        val fadeMs = Blend.fadeMs(s.smartFade, s.crossfadeSeconds)
        if (fadeMs < 500) return
        val state = player.state.value
        val cur = state.queue.getOrNull(state.index) ?: return
        val a = el()
        val duration = if (a.duration.isFinite()) a.duration else 0.0
        if (duration == 0.0 || !state.playing) return
        // Up to the end of the song's sound when the blend uses its edges.
        val tail = if (blendEdges()) (analyser?.peek(cur.id)?.tail ?: 0.0) else 0.0
        val remainingMs = (duration - tail - a.currentTime) * 1000
        if (remainingMs > fadeMs + ARM_LEAD_MS || remainingMs <= 250) return
        val next = player.upNext() ?: return
        if (next.id == cur.id) return // a second copy restarts from the top, never blends into itself
        if (failedBlend?.fromId != loadedId) failedBlend = null
        if (failedBlend?.toId == next.id) return
        armed = next.id
        scope.launch { beginFade(next, fadeMs) }
    }

    private suspend fun beginFade(next: Track, fadeMs: Int) {
        val stand = standbyEl()
        val token = ++transitionToken
        /** The arming this continuation belongs to is still the live one. */
        fun stale() = token != transitionToken
        try {
            // Local files load from their path; streams through the engine's source.
            val local = isLocal(next)
            val url = if (local) {
                val path = localLibrary.localStreamPath(next.id)
                if (path.isNullOrEmpty()) throw IllegalStateException(LOCAL_MISSING)
                localUri(path)
            } else downloadedPath(next.id)?.let { localUri(it) } ?: YtStreamDataSource.uriFor(next.id, false, streamKbps()).toString()
            // The standby deck carries the incoming song's own loudness gain; the load-time prefetch usually did this already.
            if (local) levelLocal(next) else fetchLoudness(next)
            // The world may have moved on while we resolved.
            val st0 = player.state.value
            if (stale() || armed != next.id || fade != null || st0.queue.getOrNull(st0.index)?.id == next.id) { armed = null; return }
            // The plan needs the incoming song's edges and beats; if they aren't analysed yet this is the moment (bounded by the arm window).
            val edges = blendEdges()
            val an = analyser
            if (edges && an != null) {
                withTimeoutOrNull(ANALYSE_WAIT_MS) { try { an.analyse(next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
            }
            if (stale() || armed != next.id || fade != null) { armed = null; return }
            val outgoing = el()
            val st1 = player.state.value
            val plan = Blend.plan(
                st1.queue.getOrNull(st1.index)?.id?.let { an?.peek(it) },
                if (outgoing.duration.isFinite()) outgoing.duration else 0.0,
                an?.peek(next.id),
                fadeMs / 1000.0, edges, playbackSettings().smartFade,
            )
            stand.src = url
            stand.currentTime = plan.inAt
            applySpeed()
            // The plan is in media time; the deck covers it faster or slower at other speeds.
            val rate = if (outgoing.playbackRate != 0.0) outgoing.playbackRate else 1.0
            val waitMs = ((plan.outAt - outgoing.currentTime) * 1000) / rate
            if (waitMs > 30) delay(waitMs.toLong())
            if (stale() || fade != null) return
            // If the user interacted meanwhile, re-check.
            val s2 = player.state.value
            if (player.upNext()?.id != next.id) { abortFade(false); return }
            val main = el()
            if (!s2.playing) { armed = null; stand.pause(); return }
            // Woke late: start the incoming song as far in, so the beats stay in phase.
            val late = main.currentTime - plan.outAt
            if (late > 0.03) stand.currentTime = plan.inAt + late
            armed = null
            fade = Fade(s2.queue[s2.index].id, next.id, next, now(), fadeMs.toDouble())
            // A refused or failed start drops the blend (the standby deck's error event does the same later).
            val started = try { stand.play() } catch (_: Exception) { false }
            if (!started) { failedBlend = FailedBlend(loadedId, next.id); abortFade(false); return }
            stopPpRamp()
            applyDeckVolumes(1.0, 0.0)
            driveFade()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Resolution failed — the natural end path handles playback.
            armed = null
        }
    }

    /** One 25 ms tick of the equal-power ramp; finalizes the transition at the end. */
    private fun driveFade() {
        if (fadeJob != null) return
        fadeJob = scope.launch {
            while (true) {
                delay(25)
                val f = fade
                if (f == null) { stopFadeTimer(); return@launch }
                val state = player.state.value
                val cur = state.queue.getOrNull(state.index)
                // Interrupted by anything that changed the current track identity.
                if (cur == null || cur.id != f.fromId) { abortFade(false); return@launch }
                // A track shorter than the blend runs out mid-transition. Promoting it there is the only outcome that isn't a silent gap.
                if (standbyEl().ended) { completeTransition("incoming-ended"); return@launch }
                // The blend freezes while paused (see freezeFade): hold the curve and never finalize.
                val p = blendProgress(f)
                val theta = p * (Math.PI / 2)
                applyDeckVolumes(Math.cos(theta), Math.sin(theta))
                // The equal-power crossover: the incoming song is the louder one from here, so the cover and title move to it now.
                if (p >= 0.5 && !f.crossed) { f.crossed = true; player.setBlendInto(f.to) }
                if (p >= 1) {
                    if (!state.playing) continue
                    completeTransition("blend-complete")
                    return@launch
                }
            }
        }
    }

    private fun stopFadeTimer() { fadeJob?.cancel(); fadeJob = null }

    /** Paused mid-blend: both decks hold and the blend's clock freezes (it completes after resume). */
    private fun freezeFade() {
        val f = fade ?: return
        el().pause()
        f.pausedAt = now()
        standbyEl().pause()
        refreshVolumes()
    }

    /** Resumed mid-blend: shift the frozen timeline by the paused span and bring the standby deck back. */
    private fun fadeResumeIfPaused() {
        val f = fade ?: return
        val at = f.pausedAt ?: return
        f.startTs += now() - at
        f.pausedAt = null
        val stand = standbyEl()
        if (stand.src.isNotEmpty()) try { stand.play() } catch (_: Exception) { }
    }

    /**
     * The single, idempotent end of a transition. Both completion signals — the blend timer and the outgoing deck's end — land here,
     * so whichever wins, the deck already playing the incoming song becomes the session player: same source, same position, still
     * running. Nothing is reloaded and its position is never rewritten.
     * [knownIndex]: where the store already put the incoming song (a Next pressed mid-blend).
     */
    private fun completeTransition(reason: String, knownIndex: Int? = null) {
        if (settling) return
        val f = fade ?: return
        settling = true
        fade = null
        armed = null
        stopFadeTimer()
        try {
            val state = player.state.value
            // The incoming track sits right after the outgoing one. An earlier copy of the same id (a song replayed further back) must
            // not win, or the index jumps back and everything after it plays again.
            val known = knownIndex != null && state.queue.getOrNull(knownIndex)?.id == f.toId
            val follows = !known && player.upNext()?.id == f.toId
            val ni = if (known) knownIndex!! else state.queue.indexOfFirst { it.id == f.toId }
            if (ni < 0) {
                // The incoming track left the queue mid-blend. Nothing owns that deck any more, so stop it, and hand the volume back.
                val orphan = standbyEl()
                orphan.pause()
                orphan.src = ""
                applyDeckVolumes(1.0, 0.0)
                if (player.state.value.blendInto != null) player.setBlendInto(null)
                // The outgoing deck already ended: nothing else would move the queue on.
                if (reason == "outgoing-ended") player.next(false)
                return
            }
            // Role swap FIRST: the standby deck IS the session player now, and the outgoing main is cleaned up after it was demoted.
            val oldMain = el()
            mainIdx = 1 - mainIdx
            runwayReset()
            engine.setMain(mainIdx)
            loadedId = f.toId
            historyForId = f.toId
            oldMain.pause()
            oldMain.src = ""
            // The promoted deck's own clock is the authority for where this track is; clamp it (a deck that ran out early can report
            // a position at or past its duration, and a store position beyond the media duration makes a later seek jump).
            val stand = el()
            val raw = stand.currentTime
            val dur = stand.duration
            val pos = if (raw.isFinite()) Math.min(Math.max(raw, 0.0), if (dur.isFinite()) dur else Math.max(raw, 0.0)) else 0.0
            flushAccum("stop")
            beginAccum(f.to, pos)
            library.pushHistory(f.to)
            if (!known) advancingToId = f.toId
            if (follows) player.finishBlend(f.toId, pos) else player.adoptIndex(ni, pos)
            // Volumes after the index update: the loudness gain is keyed by the current track. The last fade tick already left the decks
            // at these levels — no jump.
            applyDeckVolumes(1.0, 0.0)
            updateMediaSession(f.to)
            prefetchLoudness(player.upNext())
            // Listed without its length: its deck's durationchange came while it was the standby (see analyse).
            if (f.to.duration == 0) analyse(f.to)
            val edges = silenceEdges(f.toId)
            if (edges != null && edges.tail > 0.05) armSilenceTail(edges.tail)
        } finally {
            settling = false
            transitionToken++
        }
        // A deck promoted after it already ran out would stall the queue: hand straight to the normal end path so playback keeps moving.
        if (reason == "incoming-ended") onTrackEnded()
    }

    /** Drops a blend, armed or running: the standby deck is cleared and (unless [keepRoles]) the volumes return to the main deck. */
    private fun abortFade(keepRoles: Boolean) {
        val f = fade
        val wasArmed = armed
        fade = null
        armed = null
        stopFadeTimer()
        // Invalidate any arming still awaiting its start — its continuation must not wake up and start a deck for a track the user
        // already moved past.
        transitionToken++
        if (player.state.value.blendInto != null) player.setBlendInto(null)
        if (f == null && wasArmed == null) return
        val old = standbyEl()
        old.pause()
        old.src = ""
        if (!keepRoles) applyDeckVolumes(1.0, 0.0)
    }

    // ============================ seams for the later steps ============================
    // ---- Skip silence's tail watcher (audio.ts armSilenceTail) ----
    private var silenceTailJob: Job? = null

    /** A blend (running or being prepared) owns the transition. */
    private fun transitioning(): Boolean = fade != null || armed != null

    private fun armSilenceTail(tailSec: Double) {
        disarmSilenceTail()
        fun check() {
            // A paused element holds its position inside the tail zone — advancing then would start the next track while the user asked for silence.
            if (!player.state.value.playing) return
            // A blend in flight owns the transition; the promoted track re-arms its own tail when the blend completes.
            if (transitioning()) return
            val cur = el()
            if (!cur.duration.isFinite()) return
            // The sound is over: repeat, stop for the sleep timer or move on, exactly as at the song's end.
            if (cur.currentTime >= cur.duration - tailSec - 0.05) onTrackEnded()
        }
        silenceTailJob = scope.launch {
            check()
            while (true) { delay(500); check() }
        }
    }

    private fun disarmSilenceTail() { silenceTailJob?.cancel(); silenceTailJob = null }
    // ============================ native follow-on (gapless chain) ============================
    /**
     * Shortly before the end the NEXT song is prepared on the standby deck inside the native player, which starts it by itself the
     * moment the current one runs out. The controller learns of it afterwards ([onEndedWithChain]) and only updates what it shows.
     * A blend still takes over when one is planned.
     */
    private class ChainLink(val fromId: String, val toId: String)
    private var chainFor: ChainLink? = null
    private var chainBusy = false

    private fun chainDeck(): Deck = standbyEl()

    private fun cancelChain() {
        if (chainFor == null) return
        chainFor = null
        // While a blend owns the standby deck its own load already replaced the prepared song: leave the deck alone.
        if (fade == null && armed == null && !settling) chainDeck().dropChain()
    }

    private fun armChain() {
        if (!started) return
        val state = player.state.value
        val cur = state.queue.getOrNull(state.index)
        val next = if (cur != null) upNextCached() else null
        val wanted = cur != null && next != null && next.id != cur.id && state.playing && fade == null && !settling &&
            state.repeat != RepeatMode.ONE && !sleep.state.value.endOfSong && loadedId == cur.id && desiredRunway() == null
        val link = chainFor
        if (link != null && (!wanted || link.fromId != cur?.id || link.toId != next?.id)) cancelChain()
        if (!wanted || chainFor != null || chainBusy || armed != null) return
        val a = el()
        val dur = if (a.duration.isFinite()) a.duration else 0.0
        if (dur == 0.0) return
        val remaining = dur - a.currentTime
        // With a blend planned the standby deck belongs to it, so only prepare in the last seconds (a fallback). Otherwise prepare
        // early: the next song is then already buffered, so Next starts it at once and the end of this one needs no page.
        val blend = fadeMsForNext() >= 500
        if (remaining <= 0.4) return
        if (if (blend) remaining > CHAIN_LEAD_BLEND_S else a.currentTime < CHAIN_AFTER_S) return
        chainBusy = true
        val token = transitionToken
        scope.launch {
            try {
                val url = sourceUrl(next) ?: return@launch
                val s2 = player.state.value
                // The world may have moved on while the source resolved.
                if (token != transitionToken || fade != null || armed != null || s2.queue.getOrNull(s2.index)?.id != cur.id || upNextCached()?.id != next.id) return@launch
                val vol = clamp01(userVolume() * sleep.state.value.level * levelOf(next.id))
                chainDeck().chainSrc(url, vol)
                chainFor = ChainLink(cur.id, next.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // the controller's own end handling carries on as before
            } finally {
                chainBusy = false
            }
        }
    }

    /** Next (or a tap on the next song) while that song is prepared natively: no load, no network wait. */
    private fun adoptChain(to: Track, index: Int) {
        val link = chainFor
        chainFor = null
        val deck = chainDeck()
        stopPpRamp()
        flushAccum("stop")
        val started = try { deck.chainStartNow() } catch (_: Exception) { false }
        if (!started) {
            // Nothing valid was prepared (it was cleared natively): load it the ordinary way.
            deck.dropChain()
            val st = player.state.value
            if (st.queue.getOrNull(st.index)?.id == to.id) loadTrack(to, st.playing)
            return
        }
        val st = player.state.value
        if (st.index != index || st.queue.getOrNull(index)?.id != to.id || fade != null || settling) {
            // The listener moved on again meanwhile: that newer choice is loading itself; stop this one.
            deck.dropStartedChain()
            return
        }
        fade = Fade(link?.fromId ?: loadedId ?: to.id, to.id, to, now() - 2, 1.0)
        completeTransition("blend-complete", index)
        deck.clearChained()
    }

    /** The native player already started the prepared next song by itself (screen off): adopt it as a finished blend. */
    private fun onEndedWithChain(current: Track, state: PlayerState): Boolean {
        if (!chainDeck().chained) return false
        val to = upNextCached()
        val link = chainFor
        val ok = to != null && link != null && link.fromId == current.id && link.toId == to.id && !sleep.state.value.endOfSong && state.repeat != RepeatMode.ONE
        chainFor = null
        if (ok && fade == null) {
            fade = Fade(current.id, to.id, to, now() - 2, 1.0)
            val deck = chainDeck()
            completeTransition("outgoing-ended")
            deck.clearChained()
            return true
        }
        // It started the wrong song (the queue changed at the last moment): stop it and take the normal path.
        chainDeck().dropChain()
        return false
    }

    // ============================ native runway ============================
    /**
     * The songs after the current one are queued INSIDE the native player ([Deck.runwaySet]), so it moves from song to song by itself
     * — gapless, with the screen off, for as long as the music runs. The controller only mirrors what the player did ("advanced") and
     * keeps the queue topped up. Next becomes a native jump with no loading. While the app is visible and a crossfade is planned the
     * controller's own blend owns the hand-over; the runway takes over whenever the app is in the background.
     */
    /** ids queued natively after the current song, in order (what the player holds, as far as the controller knows) */
    private var rwMirror: List<String> = emptyList()
    private var rwKey = ""
    private var rwBusy = false
    private var rwRetryAt = 0.0
    private var rwOffUntil = 0.0
    private var rwLostAt = Double.NEGATIVE_INFINITY
    private class RwUrl(val url: String, val at: Double)
    private val rwUrls = HashMap<String, RwUrl>()

    private fun pageHidden() = isBackground()
    private fun runwayDeck(): Deck = el()

    /** The player's list was replaced or emptied by something else (a fresh load, a deck swap). */
    private fun runwayReset() { rwMirror = emptyList(); rwKey = "" }

    /** A queued song failed to load: try again shortly; if it keeps happening, the controller carries the hand-over for a while. */
    private fun runwayLost() {
        val t = now()
        runwayReset()
        rwRetryAt = t + 8000
        if (t - rwLostAt < 120_000) rwOffUntil = t + 120_000
        rwLostAt = t
    }

    private class Runway(val cur: Track, val list: List<Track>)

    private fun desiredRunway(): Runway? {
        if (!started || now() < rwOffUntil) return null
        val s = player.state.value
        val cur = s.queue.getOrNull(s.index) ?: return null
        if (loadedId != cur.id || fade != null || armed != null || settling) return null
        val sl = sleep.state.value
        if (s.repeat == RepeatMode.ONE || sl.endOfSong || sl.endsAt != null) return null
        if (fadeMsForNext() >= 500 && !pageHidden()) return null
        val next = upNextCached()
        val following = s.queue.getOrNull(s.index + 1)
        if (next == null || following == null || next.id != following.id) return null // the end or a repeat-all wrap: the ordinary path
        return Runway(cur, s.queue.subList(s.index + 1, Math.min(s.queue.size, s.index + 1 + RUNWAY_N)))
    }

    /** The address the engine plays [t] from: its local file, or the stream source (resolved when the engine opens it). */
    private suspend fun sourceUrl(t: Track): String? {
        if (isLocal(t)) {
            val path = localLibrary.localStreamPath(t.id)
            return if (path.isNullOrEmpty()) null else localUri(path)
        }
        return downloadedPath(t.id)?.let { localUri(it) } ?: YtStreamDataSource.uriFor(t.id, false, streamKbps()).toString()
    }

    private suspend fun runwayUrl(t: Track): String? {
        val key = "${t.id}|${streamKbps()}"
        rwUrls[key]?.let { if (now() - it.at < RW_URL_TTL_MS) return it.url }
        val url = sourceUrl(t) ?: return null
        if (rwUrls.size > 60) rwUrls.clear()
        rwUrls[key] = RwUrl(url, now())
        return url
    }

    /** Brings the player's runway in line with the queue. Cheap when nothing changed; safe to call often. */
    private fun syncRunway() {
        if (rwBusy || startingSong || !started) return
        scope.launch { syncRunwayNow() }
    }

    private suspend fun syncRunwayNow() {
        if (rwBusy || startingSong || !started) return
        val want = desiredRunway()
        if (want == null) {
            if (rwMirror.isNotEmpty()) { runwayReset(); runwayDeck().runwayClear() }
            return
        }
        fun gain(id: String) = Math.floor(clamp01(levelOf(id)) * 50 + 0.5) / 50
        val key = "${want.cur.id}|${gain(want.cur.id)}>" + want.list.joinToString(",") { "${it.id}:${gain(it.id)}" }
        if (key == rwKey || now() < rwRetryAt) return
        rwBusy = true
        val startIndex = player.state.value.index
        try {
            val items = ArrayList<RunwayItem>()
            for (t in want.list) {
                val url = runwayUrl(t) ?: break
                items.add(RunwayItem(t.id, url, clamp01(levelOf(t.id)).toFloat(), t.title, t.artist, t.album ?: "", lockArt(t.thumb), if (t.duration > 0) t.duration.toDouble() else 0.0))
            }
            val st = player.state.value
            val moved = st.index != startIndex || st.queue.getOrNull(st.index)?.id != want.cur.id || loadedId != want.cur.id || fade != null || armed != null || settling
            if (moved) {
                // The world changed while the sources resolved: leave nothing queued for a song that is no longer current.
                runwayReset(); runwayDeck().runwayClear(); return
            }
            val r = runwayDeck().runwaySet(want.cur.id, clamp01(levelOf(want.cur.id)), items)
            val st2 = player.state.value
            if (st2.index != startIndex || loadedId != want.cur.id) { runwayReset(); runwayDeck().runwayClear(); return }
            if (r.ok) {
                prewarmStreams(want.list, 6) // the resolver gets their sources ahead of time, behind any tapped song
                rwMirror = items.map { it.id }
                rwKey = if (items.size == want.list.size) key else ""
                if (items.size < want.list.size) rwRetryAt = now() + 4000
            } else {
                runwayReset()
                rwRetryAt = now() + 1500
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            runwayReset()
            rwRetryAt = now() + 4000
        } finally {
            rwBusy = false
        }
    }

    /** What the controller does once the deck plays runway song [to] (the player advanced by itself, or Next was pressed). */
    private fun settleOnRunwaySong(to: Track) {
        loadedId = to.id
        historyForId = to.id
        flushAccum("stop")
        beginAccum(to, 0.0)
        library.pushHistory(to)
        applyDeckVolumes(1.0, 0.0)
        updateMediaSession(to)
        prefetchLoudness(upNextCached())
        if (to.duration == 0) analyse(to)
        disarmSilenceTail()
        val edges = silenceEdges(to.id)
        if (edges != null && edges.tail > 0.05) armSilenceTail(edges.tail)
        transitionToken++
        rwKey = ""
        syncRunway()
    }

    /** The native player moved on to the next queued song by itself: mirror it (queue, history, lock screen). */
    private fun adoptAdvance(mid: String) {
        if (!started) return
        val state = player.state.value
        val from = state.queue.getOrNull(state.index)
        val ni = if (state.queue.getOrNull(state.index + 1)?.id == mid) state.index + 1
            else state.queue.indices.firstOrNull { it > state.index && state.queue[it].id == mid } ?: -1
        if (from == null || ni < 0 || fade != null || armed != null || settling) {
            // The controller and the player disagree about what is playing: load what the store has, so both are the same again.
            runwayReset()
            runwayDeck().runwayClear()
            if (from != null) { abortFade(false); loadTrack(from, state.playing) }
            return
        }
        val to = state.queue[ni]
        if (rwMirror.firstOrNull() == mid) rwMirror = rwMirror.drop(1)
        advancingToId = to.id
        player.advanceTo(ni)
        settleOnRunwaySong(to)
    }

    /** Next (or a tap on the next song) while that song is queued in the player: jump there, no loading. */
    private fun runwayNext(to: Track, index: Int, playing: Boolean) {
        stopPpRamp()
        flushAccum("stop")
        rwMirror = rwMirror.drop(1)
        rwKey = ""
        val deck = runwayDeck()
        val mid = deck.runwaySkip()
        val st = player.state.value
        if (st.index != index || st.queue.getOrNull(index)?.id != to.id) return // a newer choice is already handling itself
        if (mid != to.id) {
            // Nothing (or something else) was queued: load it the ordinary way.
            runwayReset()
            abortFade(false)
            loadTrack(to, st.playing)
            return
        }
        if (playing && deck.paused) try { deck.play() } catch (_: Exception) { }
        settleOnRunwaySong(to)
    }

    private fun handleTrackChangeInFlight(cur: Track?, state: PlayerState, prev: PlayerState): Boolean {
        // A jump to the track that is already fading in is not a new track — it is the transition being called early. next() from
        // the outgoing track resolves to exactly that track, so the skip would otherwise tear down a deck the listener is already
        // hearing and replay it from the top. Promote it instead: it becomes active once, where it is.
        val f = fade
        if (f != null && cur != null && cur.id == f.toId) { completeTransition("outgoing-ended", state.index); return true }
        // Next was pressed and that song is already queued in the native player's runway: jump to it, no loading.
        if (cur != null && fade == null && armed == null && !settling && rwMirror.firstOrNull() == cur.id &&
            state.queue === prev.queue && state.index == prev.index + 1) {
            runwayNext(cur, state.index, state.playing)
            return true
        }
        // Next was pressed and that song is already prepared in the native player: swap to it at once.
        if (cur != null && state.playing && fade == null && armed == null && !settling && chainFor?.toId == cur.id) {
            adoptChain(cur, state.index)
            return true
        }
        return false
    }

    /** The app came to the foreground or went to the background: the runway (which owns the hand-over in the background) re-syncs. */
    fun visibilityChanged() { syncRunway() }

    /** The device is back online: queued songs that failed to load are tried again, and a song that stopped on an error restarts. */
    fun reconnected() {
        rwRetryAt = 0.0
        rwKey = ""
        val st = player.state.value
        val cur = st.queue.getOrNull(st.index)
        if (cur != null && st.error != null) { player.setError(null); loadTrack(cur, st.playing) }
        prewarmStreams(st.queue.drop(st.index).take(6), 6, front = true)
        syncRunway()
    }

    /** `upNext()` of the store, remembered while nothing it depends on changes (the tick asks several times a second). */
    private var upNextKey: UpNextKey? = null
    private var upNextValue: Track? = null
    private data class UpNextKey(val queue: List<Track>, val index: Int, val repeat: RepeatMode, val shuffle: Boolean, val autoplay: Boolean, val inRoom: Boolean)
    private fun upNextCached(): Track? {
        val s = player.state.value
        val key = UpNextKey(s.queue, s.index, s.repeat, s.shuffle, settings.state.value.autoplay, room.inRoom())
        val k = upNextKey
        if (k != null && k.queue === key.queue && k.index == key.index && k.repeat == key.repeat && k.shuffle == key.shuffle && k.autoplay == key.autoplay && k.inRoom == key.inRoom) return upNextValue
        upNextKey = key
        upNextValue = player.upNext()
        return upNextValue
    }

    private fun fadeMsForNext(): Int { val s = playbackSettings(); return Blend.fadeMs(s.smartFade, s.crossfadeSeconds) }

    /** The cover address the lock screen can load for a song, or "" ([LockArt]). */
    private fun lockArt(thumb: String?): String =
        if (thumb.isNullOrEmpty()) "" else LockArt.address(Artwork.upgrade(thumb, 512), online.isOffline(), localArtUri)

    /** Resolves the streams of songs the listener is likely to play next, in the resolver, behind whatever they tap. */
    fun prewarmStreams(tracks: List<Track?>, limit: Int = 4, front: Boolean = false) {
        whenSongStarted("warm-streams") {
            val ids = ArrayList<String>()
            for (t in tracks) {
                if (t == null || isLocal(t) || t.episode == true) continue
                if (!YtVideo.VIDEO_ID.matches(t.id) || t.id in ids) continue
                ids.add(t.id)
                if (ids.size >= limit) break
            }
            if (ids.isNotEmpty()) resolver.warmStreams(ids, streamKbps(), front)
        }
    }

    // ============================ listening telemetry (feeds Stats, skip signals, the Home journal) ============================
    private class Accum(val id: String, var playedMs: Double, var pendingMs: Double, var lastPos: Double)
    private var accum: Accum? = null

    /** The playback event channel (lib/playEvents.ts → main.ts `playback:event`): one fire-and-forget call into Stats. */
    private fun emitPlayEvent(type: String, track: Track?, @Suppress("UNUSED_PARAMETER") positionSec: Double, @Suppress("UNUSED_PARAMETER") playedSec: Double, deltaMs: Long) {
        if (track == null || resetActive()) return
        try {
            // A new listen re-arms the one-play rule (replays count, loops don't).
            if (type == "start" && track.id.isNotEmpty()) stats?.noteTrackStart(track.id)
            // Podcast episodes never count in Replay.
            if ((type == "progress" || type == "stop" || type == "pause") && track.episode != true && deltaMs > 0) stats?.recordListening(track, deltaMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // never let telemetry break playback
        }
    }

    /** Fold a span of deck time into the accumulator; emit on 5 s boundaries. */
    private fun accumulate(trackId: String, nowPos: Double) {
        val state = player.state.value
        if (!state.playing) return
        val track = state.queue.getOrNull(state.index) ?: return
        if (track.id != trackId) return
        var a = accum
        if (a == null || a.id != trackId) { a = Accum(trackId, 0.0, 0.0, nowPos); accum = a }
        val delta = nowPos - a.lastPos
        // Seeks backwards / deck resets must not register as listening time.
        if (delta > 0 && delta < 2.5) { a.playedMs += delta * 1000; a.pendingMs += delta * 1000 }
        a.lastPos = nowPos
        if (a.pendingMs >= PROGRESS_EVERY_MS) {
            emitPlayEvent("progress", track, nowPos, a.playedMs / 1000, Math.floor(a.pendingMs + 0.5).toLong())
            a.pendingMs = 0.0
        }
    }

    /** The current track stopped being heard — flush what it earned. ("stop" is every track switch; "pause" keeps the span.) */
    private fun flushAccum(type: String) {
        val a = accum ?: return
        val track = player.state.value.queue.firstOrNull { it.id == a.id }
        if (track != null && a.pendingMs >= 500) {
            emitPlayEvent(type, track, a.lastPos, a.playedMs / 1000, Math.floor(a.pendingMs + 0.5).toLong())
            a.pendingMs = 0.0
        }
        if (type == "stop") {
            // Every flush("stop") is a track switch — the one moment a skip is knowable.
            if (track != null && isEarlyExit(a.playedMs / 1000, track.duration.toDouble())) listening?.recordSkip(track)
            // The Home algorithm's memory: finished, part-heard or skipped.
            if (track != null) journal?.record(track, a.playedMs / 1000)
            accum = null
        }
    }

    /** A new listening span starts at [position] (a blend completed, or the runway moved on). */
    private fun beginAccum(track: Track, position: Double) {
        accum = Accum(track.id, 0.0, 0.0, position)
        emitPlayEvent("start", track, position, 0.0, 0)
    }

    /** The first sound of a song that was not yet counted (the deck's "playing" event). */
    private fun onSongStarted(track: Track) = beginAccum(track, el().currentTime)

    private fun onSongResumed(track: Track) = emitPlayEvent("resume", track, el().currentTime, (accum?.playedMs ?: 0.0) / 1000, 0)

    // ============================ equalizer ============================
    private var eqApplied = false

    /** The ten-band equalizer on the native player: Android's effect on the shared audio session, applied live. */
    private fun applyNativeEq() {
        val s = settings.state.value
        if (!s.eqEnabled && !eqApplied) return // never created an effect just to switch it off
        val ok = try { engine.eqSet(s.eqEnabled, s.eqGains.toDoubleArray(), EqMath.BANDS) != null } catch (_: Exception) { false }
        if (ok) eqApplied = true
    }

    /** Live element clock for consumers needing sub-`timeupdate` resolution (the lyrics sweep). */
    fun getPlaybackPosition(): Double = if (started) el().currentTime else 0.0

    /** With the equalizer on the native effect there is no page audio graph: headroom is the effect's own job. */
    private fun applyHeadroom(@Suppress("UNUSED_PARAMETER") level: Double) { }

    companion object {
        const val MAX_SKIPS = 5
        const val PROGRESS_EVERY_MS = 5000
        /** How long before a blend must start the next song is prepared. */
        const val ARM_LEAD_MS = 4000
        const val CHAIN_AFTER_S = 1.2
        const val CHAIN_LEAD_BLEND_S = 9.0
        const val RUNWAY_N = 8
        const val RW_URL_TTL_MS = 5 * 60_000
        /** How long a blend waits for the incoming song analysis. */
        const val ANALYSE_WAIT_MS = 2200L
        const val LOCAL_MISSING = "Local file is missing on disk"
    }
}
