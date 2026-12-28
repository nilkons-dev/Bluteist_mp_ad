package com.blutheist.music.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `watchSpotify` (lib/spotify.ts): the connected account's playlists are read at start, again when the app comes back to the
 * front or the network returns, and every five minutes. Call everything from one thread (the main one).
 */
class SpotifyWatch(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val connected: () -> Boolean,
    private val warm: suspend () -> Unit,
    private val refresh: suspend () -> Unit,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    companion object {
        const val MIN_GAP_MS = 15_000L
        const val EVERY_MS = 5 * 60_000L
        const val MAX_RETRIES = 6
        fun retryDelay(retry: Int): Long = minOf(MIN_GAP_MS, 800L shl retry)
    }

    private var started = false
    private var last = 0L
    private var retry = 0
    private var retryJob: Job? = null

    fun start() {
        if (started) return
        started = true
        read()
        scope.launch { while (true) { pause(EVERY_MS); whenConnected() } }
    }

    /** Focus / visible again. */
    fun whenConnected() {
        if (started && connected() && now() - last >= MIN_GAP_MS) read()
    }

    /** The network returned. */
    fun onOnline() {
        if (!started) return
        retry = 0
        if (connected()) read()
    }

    private fun read() {
        last = now()
        if (retry == 0 && connected()) scope.launch { try { warm() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        scope.launch {
            try {
                refresh()
                retry = 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (retry >= MAX_RETRIES) return@launch
                retry += 1
                val wait = retryDelay(retry)
                retryJob?.cancel()
                retryJob = scope.launch { pause(wait); read() }
            }
        }
    }
}
