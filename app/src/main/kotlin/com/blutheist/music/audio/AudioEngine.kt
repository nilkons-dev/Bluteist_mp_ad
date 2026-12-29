package com.blutheist.music.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.blutheist.music.presence.AudioInfo
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The song player: a direct Kotlin port of BlutheistAudio.java (WebView build), same behaviour, no Capacitor.
 *
 * Two decks (0 and 1) exist so the app can crossfade and play gapless. The play/pause glide, audio focus, the
 * notification buttons and the position clock live here, so they keep working with the screen off.
 *
 * THREADING: every public function must be called on the main thread (the UI / ViewModels already are).
 * Events are published on [events].
 */
class AudioEngine(
    context: Context,
    /** Supplies the YouTube stream source (`blutheist-yt://`); until it exists such songs cannot open. Read when a deck is built. */
    private val ytSource: () -> androidx.media3.datasource.DataSource.Factory? = { null },
) {
    private val app: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val _events = MutableSharedFlow<AudioEvent>(extraBufferCapacity = 128, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<AudioEvent> = _events

    /** Live PCM taps (both decks) for the spectrum. */
    val spectrum = SpectrumHub()

    private val players = arrayOfNulls<ExoPlayer>(2)
    private val metaSent = BooleanArray(2)
    private val wantPlay = BooleanArray(2)
    private val gen = IntArray(2)
    private val volume = floatArrayOf(1f, 1f)
    private val glide = arrayOfNulls<Runnable>(2)
    private val curGain = floatArrayOf(1f, 1f)

    @Volatile var mainDeck = 0
        private set

    // The song that follows the main deck, already prepared on the other deck. When the main deck runs out THIS class
    // starts it on the spot, so the queue moves on even while the UI is frozen with the screen off.
    private var chainId = -1
    private var chainGen = 0
    private var chainVol = 1f
    private var ticking = false

    private val itemVol = HashMap<String, Float>()
    private val itemMeta = HashMap<String, NowPlaying>()

    /** Called whenever what the lock screen should show changes (the media session follows it). */
    var onNowPlaying: ((NowPlaying) -> Unit)? = null
    /** Called whenever deck state that the media session mirrors (playing, position, loading) changes. */
    var onSessionInvalidated: (() -> Unit)? = null

    var nowPlaying: NowPlaying? = null
        private set

    fun setNowPlaying(n: NowPlaying) { nowPlaying = n; onNowPlaying?.invoke(n); onSessionInvalidated?.invoke() }

    // ------------------------------------------------------------------ wake / wifi locks
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val releaseLocks = Runnable {
        try { wake?.let { if (it.isHeld) it.release() }; wifi?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
    }

    /** Keeps CPU and Wi-Fi awake while a song is meant to play; released ten minutes after the music stops. */
    private fun syncLocks() {
        main.removeCallbacks(releaseLocks)
        if (!anyWanted()) { main.postDelayed(releaseLocks, 600_000); return }
        try {
            if (wake == null) {
                (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.let {
                    wake = it.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Blutheist:playback").apply { setReferenceCounted(false) }
                }
            }
            if (wifi == null) {
                (app.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.let {
                    val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    wifi = it.createWifiLock(mode, "Blutheist:playback").apply { setReferenceCounted(false) }
                }
            }
            wake?.let { if (!it.isHeld) it.acquire(6 * 60 * 60 * 1000L) }
            wifi?.let { if (!it.isHeld) it.acquire() }
        } catch (_: Exception) { /* a phone that refuses the locks still plays */ }
    }

    // ------------------------------------------------------------------ audio session shared by both decks (EQ)
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val sessionId: Int = try { audio.generateAudioSessionId().takeIf { it > 0 } ?: 0 } catch (_: Throwable) { 0 }

    // ------------------------------------------------------------------ lock-screen / notification transport
    /** Notification / lock-screen play & pause, applied right here (works while the UI is asleep). */
    fun nativeTransport(play: Boolean) {
        try {
            val id = mainDeck
            val p = players[id] ?: return
            if (p.mediaItemCount == 0) return
            if (play) {
                if (!wantPlay[id] && p.playbackState != Player.STATE_ENDED) doPlay(id, 0)   // an ended song is the queue's to move past
            } else if (wantPlay[id] || p.isPlaying) doPause(id, 0)
        } catch (_: Throwable) { /* the UI's own handler still runs */ }
    }

    fun isMainPlaying(): Boolean = players[mainDeck]?.let { wantPlay[mainDeck] || it.isPlaying } ?: false
    fun isMainBuffering(): Boolean = players[mainDeck]?.playbackState == Player.STATE_BUFFERING
    fun mainPosition(): Long = players[mainDeck]?.currentPosition ?: 0L
    fun mainDuration(): Long = players[mainDeck]?.duration?.takeIf { it != C.TIME_UNSET } ?: -1L

    /** What the main deck is decoding, for the Discord card. Main thread only. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun mainAudioInfo(): AudioInfo {
        val f = players[mainDeck]?.audioFormat ?: return AudioInfo()
        val mime = f.sampleMimeType
        val lossless = mime == MimeTypes.AUDIO_FLAC || mime == MimeTypes.AUDIO_ALAC ||
            mime == MimeTypes.AUDIO_RAW || mime == MimeTypes.AUDIO_WAV
        val depth = when (f.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
            else -> 0
        }
        return AudioInfo(
            sampleRateHz = f.sampleRate.coerceAtLeast(0),
            bitDepth = if (lossless) depth else 0,
            lossless = lossless,
            atmos = mime == MimeTypes.AUDIO_E_AC3_JOC,
        )
    }

    // ------------------------------------------------------------------ players
    private fun nudgeEnded(id: Int, forGen: Int, attempt: Int) {
        if (attempt > 13) return
        main.postDelayed({
            val p = players[id]
            if (p == null || gen[id] != forGen || p.mediaItemCount == 0 || p.playbackState != Player.STATE_ENDED) return@postDelayed
            emit(id, "ended")
            nudgeEnded(id, forGen, attempt + 1)
        }, 1500)
    }

    /** The main deck ran out: start the prepared next song right here, without waiting for the UI. */
    private fun tryChain(endedId: Int): Boolean {
        val to = chainId
        if (to < 0 || to == endedId || endedId != mainDeck) return false
        val q = players[to] ?: return false
        if (q.mediaItemCount == 0 || gen[to] != chainGen) return false
        val st = q.playbackState
        if (st != Player.STATE_READY && st != Player.STATE_BUFFERING) return false
        chainId = -1
        cancelGlide(to)
        volume[to] = chainVol
        q.volume = chainVol
        mainDeck = to
        wantPlay[to] = true
        requestFocus()
        q.playWhenReady = true
        updateTicker()
        _events.tryEmit(base(to, "chained").copy(from = endedId))
        return true
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun player(id: Int): ExoPlayer {
        players[id]?.let { return it }
        val renderers = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(SpectrumTap(spectrum, id)))
                    .build()
        }
        val sources = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
            androidx.media3.datasource.DefaultDataSource.Factory(app, SchemeRoutingFactory(ytSource())),
        )
        val p = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(sources)
            // Starts after 0.8 s of sound instead of 2.5 s, then keeps 30-60 s ahead so a dip in the signal does not stop the song.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 800, 2_500).build())
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        p.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            false // focus is managed once for both decks: a crossfade must not make one deck steal it from the other
        )
        if (sessionId > 0) p.audioSessionId = sessionId
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> if (p.mediaItemCount > 0) emit(id, "waiting")
                    Player.STATE_READY -> {
                        if (!metaSent[id]) { metaSent[id] = true; emit(id, "loadedmetadata") }
                        emit(id, "canplay")
                        if (p.playWhenReady) emit(id, "playing")
                    }
                    Player.STATE_ENDED -> {
                        wantPlay[id] = false
                        val chained = tryChain(id)
                        emit(id, "ended")
                        if (!chained) nudgeEnded(id, gen[id], 1)
                        updateTicker()
                    }
                }
                onSessionInvalidated?.invoke()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) emit(id, "playing")
                updateTicker()
                onSessionInvalidated?.invoke()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // the system stopped it (headphones unplugged, a call): tell the app, it shows a paused player
                if (!playWhenReady && wantPlay[id] && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    wantPlay[id] = false
                    emit(id, "pause")
                }
                onSessionInvalidated?.invoke()
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                // the runway: the player moved to the next prepared song on its own (or by runwaySkip)
                if (item == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
                val mid = item.mediaId
                if (mid.isEmpty() || mid == MediaItem.DEFAULT_MEDIA_ID) return
                metaSent[id] = false
                itemVol[mid]?.let { v ->
                    // the volume carries the old song's gain: swap it for this song's
                    val b = if (curGain[id] > 0.001f) volume[id] / curGain[id] else volume[id]
                    volume[id] = max(0f, min(1f, b * v))
                    curGain[id] = v
                    if (glide[id] == null) p.volume = volume[id]
                }
                if (p.playbackState == Player.STATE_READY) {
                    metaSent[id] = true
                    emit(id, "loadedmetadata"); emit(id, "canplay")
                    if (p.playWhenReady) emit(id, "playing")
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // lock screen and notification follow at once, without waiting for the UI
                    itemMeta[mid]?.let { setNowPlaying(it) }
                    _events.tryEmit(base(id, "advanced").copy(mid = mid))
                }
                // played songs are dropped so the list holds only the current song and what follows it
                main.post { val ci = p.currentMediaItemIndex; if (ci > 0) p.removeMediaItems(0, ci) }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) emit(id, "seeked")
                onSessionInvalidated?.invoke()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (p.hasNextMediaItem()) {
                    // The failing source may be a queued song, not the one playing: drop the queue and carry on with
                    // the current song from where it is. The app is told and re-queues later.
                    try {
                        val at = p.currentPosition
                        p.removeMediaItems(p.currentMediaItemIndex + 1, p.mediaItemCount)
                        p.prepare()
                        p.seekTo(at)
                        if (wantPlay[id]) p.playWhenReady = true
                        emit(id, "runwaylost")
                        return
                    } catch (_: Exception) { /* fall through to the ordinary error report */ }
                }
                wantPlay[id] = false
                _events.tryEmit(base(id, "error").copy(code = error.errorCode, message = error.message.toString()))
                updateTicker()
                onSessionInvalidated?.invoke()
            }
        })
        players[id] = p
        return p
    }

    private fun base(id: Int, type: String): AudioEvent {
        val p = players[id] ?: return AudioEvent(id, gen[id], type)
        val d = p.duration
        return AudioEvent(id, gen[id], type, pos = p.currentPosition, dur = if (d == C.TIME_UNSET) -1 else d, buf = p.bufferedPosition)
    }

    private fun emit(id: Int, type: String) { _events.tryEmit(base(id, type)) }

    private fun updateTicker() {
        syncLocks()
        val any = players.any { it != null && it.isPlaying }
        if (any && !ticking) { ticking = true; main.postDelayed(tick, 250) }
    }

    private val tick = object : Runnable {
        override fun run() {
            var any = false
            for (i in 0..1) {
                val p = players[i]
                if (p != null && (p.isPlaying || (i == mainDeck && wantPlay[i]))) { any = true; emit(i, "tick") }
            }
            if (any) main.postDelayed(this, 250) else ticking = false
        }
    }

    // ------------------------------------------------------------------ audio focus (one request for both decks)
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false
    private var pausedByFocus = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasFocus = false; pausedByFocus = false
                    for (i in 0..1) if (wantPlay[i]) doPause(i, 0)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (anyWanted()) {
                    pausedByFocus = true
                    for (i in 0..1) if (wantPlay[i]) doPause(i, 0, keepWanted = true)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> for (i in 0..1) players[i]?.volume = volume[i] * 0.3f
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasFocus = true
                    for (i in 0..1) players[i]?.volume = volume[i]
                    if (pausedByFocus) { pausedByFocus = false; doPlay(mainDeck, 0) }
                }
            }
        }
    }

    private fun anyWanted() = wantPlay[0] || wantPlay[1]

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
        focusRequest = req
        hasFocus = audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun abandonFocusIfIdle() {
        if (anyWanted() || !hasFocus) return
        focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        hasFocus = false
    }

    // ------------------------------------------------------------------ play / pause with a glide
    private fun cancelGlide(id: Int) { glide[id]?.let { main.removeCallbacks(it) }; glide[id] = null }

    private fun rampVolume(id: Int, from: Float, to: Float, ms: Int, done: (() -> Unit)?) {
        cancelGlide(id)
        val p = players[id] ?: return
        if (ms <= 0) { p.volume = to; done?.invoke(); return }
        val start = System.currentTimeMillis()
        val r = object : Runnable {
            override fun run() {
                val t = min(1f, (System.currentTimeMillis() - start) / ms.toFloat())
                val eased = ((1 - cos(PI * t)) / 2).toFloat()
                p.volume = from + (to - from) * eased
                if (t >= 1f) { glide[id] = null; done?.invoke() } else main.postDelayed(this, 16)
            }
        }
        glide[id] = r
        main.post(r)
    }

    private fun doPlay(id: Int, glideMs: Int) {
        val p = player(id)
        if (p.mediaItemCount == 0) return
        requestFocus()
        wantPlay[id] = true
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        if (glideMs > 0) p.volume = 0f
        p.playWhenReady = true
        rampVolume(id, 0f, volume[id], glideMs, null)
        updateTicker()
    }

    private fun doPause(id: Int, glideMs: Int, keepWanted: Boolean = false) {
        val p = players[id] ?: return
        wantPlay[id] = if (keepWanted) wantPlay[id] else false
        val finish = {
            // a play that arrived during the glide wins
            if (!wantPlay[id] || keepWanted) { p.playWhenReady = false; p.volume = volume[id] }
            emit(id, "pause")
            if (!keepWanted) abandonFocusIfIdle()
            updateTicker()
        }
        if (!p.isPlaying || glideMs <= 0) { cancelGlide(id); finish() }
        else rampVolume(id, volume[id], 0f, glideMs, finish)
    }

    // ------------------------------------------------------------------ equalizer
    private var eq: Equalizer? = null

    /**
     * Applies the ten-band equalizer (freqs Hz, gains dB) to the shared audio session through Android's own Equalizer
     * effect, interpolated onto the bands this phone has. Returns the number of bands, or null when the phone has no
     * usable equalizer.
     */
    @Synchronized
    fun eqSet(enabled: Boolean, gains: DoubleArray, freqs: DoubleArray): Int? {
        return try {
        if (eq == null) {
            if (sessionId <= 0) return null
            eq = Equalizer(0, sessionId)
        }
        val e = eq!!
        val n = e.numberOfBands.toInt()
        val range = e.bandLevelRange
        for (b in 0 until n) {
            var level = 0.0
            if (enabled && gains.isNotEmpty() && gains.size == freqs.size) level = EqMath.bandGain(e.getCenterFreq(b.toShort()) / 1000.0, freqs, gains)
            val mb = (level * 100.0).roundToInt()
            e.setBandLevel(b.toShort(), mb.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
        }
        e.enabled = enabled
        n
        } catch (_: Throwable) { null }
    }

    // ------------------------------------------------------------------ commands (same names as the plugin methods)
    private fun deck(id: Int) = if (id == 1) 1 else 0

    fun load(id: Int, url: String, at: Long = 0, gen: Int = 0) {
        val d = deck(id)
        require(url.isNotEmpty()) { "no url" }
        this.gen[d] = gen
        chainId = -1 // any ordinary load changes what is playing or about to: the prepared next song is stale
        cancelGlide(d)
        val p = player(d)
        wantPlay[d] = false; metaSent[d] = false
        p.playWhenReady = false
        curGain[d] = 1f
        p.setMediaItem(MediaItem.fromUri(url), max(0, at))
        p.volume = volume[d]
        p.prepare()
    }

    /** Prepares the next song on the standby deck (paused) and remembers it as the one to start when the main deck ends. */
    fun chainNext(id: Int, url: String, gen: Int, vol: Float): Boolean {
        val d = deck(id)
        if (url.isEmpty() || d == mainDeck) return false
        this.gen[d] = gen
        chainId = -1
        cancelGlide(d)
        val p = player(d)
        wantPlay[d] = false; metaSent[d] = false
        p.playWhenReady = false
        p.setMediaItem(MediaItem.fromUri(url), 0)
        p.volume = 0f
        p.prepare()
        chainGen = gen
        chainVol = vol.coerceIn(0f, 1f)
        chainId = d
        return true
    }

    /**
     * Next was pressed and the following song is already prepared on the other deck: swap to it at once. The old
     * deck is silenced and its generation invalidated so its pause is not mistaken for the listener pausing.
     */
    fun chainStart(): Boolean {
        val from = mainDeck
        if (!tryChain(from)) return false
        gen[from] = -1
        cancelGlide(from)
        wantPlay[from] = false
        players[from]?.playWhenReady = false
        return true
    }

    /** The prepared next song is no longer wanted (queue changed): drop it, and put a song that already started back. */
    fun chainCancel(id: Int, gen: Int, started: Boolean) {
        val d = deck(id)
        if (d == mainDeck && !started) return
        this.gen[d] = gen
        if (chainId == d) chainId = -1
        cancelGlide(d)
        val p = players[d]
        wantPlay[d] = false; metaSent[d] = false
        p?.let { it.playWhenReady = false; it.stop(); it.clearMediaItems() }
        if (mainDeck == d) mainDeck = if (d == 0) 1 else 0
        abandonFocusIfIdle()
    }

    fun clear(id: Int, gen: Int) {
        val d = deck(id)
        this.gen[d] = gen
        chainId = -1
        cancelGlide(d)
        val p = players[d]
        wantPlay[d] = false; metaSent[d] = false
        p?.let { it.stop(); it.clearMediaItems() }
        abandonFocusIfIdle()
        onSessionInvalidated?.invoke()
    }

    /** @return false when the deck has no source. */
    fun play(id: Int, ramp: Int = 0): Boolean {
        val d = deck(id)
        if (player(d).mediaItemCount == 0) return false
        doPlay(d, ramp)
        return true
    }

    fun pause(id: Int, ramp: Int = 0) = doPause(deck(id), ramp)

    fun seek(id: Int, ms: Long) { players[deck(id)]?.seekTo(max(0, ms)) }

    fun setVolume(id: Int, v: Float) {
        val d = deck(id)
        volume[d] = v.coerceIn(0f, 1f)
        if (d == 0) spectrum.volume0 = volume[0] else spectrum.volume1 = volume[1]
        if (glide[d] == null) players[d]?.volume = volume[d]
    }

    fun setSpeed(rate: Float) {
        val r = rate.coerceIn(0.25f, 4f)
        for (p in players) p?.playbackParameters = PlaybackParameters(r, 1f)
    }

    /** The deck whose song the user is listening to (the notification buttons act on it). */
    fun setMain(id: Int) { mainDeck = deck(id); onSessionInvalidated?.invoke() }

    // ------------------------------------------------------------------ runway
    /**
     * Makes the songs after the current one the player's own playlist, so it moves from song to song by itself with the
     * UI asleep. Songs already queued in the same order are kept (nothing re-buffers), the rest are replaced.
     */
    fun runwaySet(id: Int, current: String, gain: Double, items: List<RunwayItem>): RunwayResult {
        val p = players[deck(id)]
        if (p == null || p.mediaItemCount == 0) return RunwayResult(false, "empty")
        val nowId = p.currentMediaItem?.mediaId?.takeIf { it != MediaItem.DEFAULT_MEDIA_ID } ?: ""
        if (nowId.isNotEmpty() && nowId != current) return RunwayResult(false, "stale", nowId)
        return try {
            if (gain > 0.001) curGain[deck(id)] = min(1.0, gain).toFloat()
            if (itemVol.size > 100) itemVol.clear()
            if (itemMeta.size > 100) itemMeta.clear()
            val ids = ArrayList<String>(); val urls = ArrayList<String>()
            for (it in items) {
                if (it.id.isEmpty() || it.url.isEmpty()) continue
                ids.add(it.id); urls.add(it.url)
                itemVol[it.id] = it.vol.coerceIn(0f, 1f)
                itemMeta[it.id] = NowPlaying(it.title, it.artist, it.album, it.art, (it.dur * 1000).toLong())
            }
            val ci = p.currentMediaItemIndex
            val count = p.mediaItemCount
            var k = 0
            while (k < ids.size && ci + 1 + k < count && ids[k] == p.getMediaItemAt(ci + 1 + k).mediaId) k++
            if (ci + 1 + k < count) p.removeMediaItems(ci + 1 + k, count)
            if (k < ids.size) {
                p.addMediaItems((k until ids.size).map { j -> MediaItem.Builder().setUri(urls[j]).setMediaId(ids[j]).build() })
            }
            RunwayResult(true)
        } catch (e: Exception) { RunwayResult(false, e.message ?: "error") }
    }

    fun runwayClear(id: Int) {
        val p = players[deck(id)] ?: return
        val ci = p.currentMediaItemIndex; val count = p.mediaItemCount
        if (count > 0 && ci + 1 < count) p.removeMediaItems(ci + 1, count)
    }

    /** Next: jumps to the queued song at once. Returns its id, or null when nothing is queued. */
    fun runwaySkip(id: Int): String? {
        val p = players[deck(id)]
        if (p == null || !p.hasNextMediaItem()) return null
        p.seekToNextMediaItem()
        return p.currentMediaItem?.mediaId ?: ""
    }

    /** 30 live band levels (0..100) for the spectrum, or null when nothing is playing. */
    fun spectrumLevels(bands: Int = 30): FloatArray? = spectrum.levels(bands)

    fun release() {
        main.removeCallbacksAndMessages(null)
        releaseLocks.run()
        for (i in 0..1) { players[i]?.release(); players[i] = null }
        wantPlay[0] = false; wantPlay[1] = false
        abandonFocusIfIdle()
        eq?.release(); eq = null
    }
}
