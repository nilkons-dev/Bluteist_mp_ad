/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Adapted for Blutheist on 29 December 2026 from LastWave (https://github.com/Clash-Projects/LastWave-Native),
 * Copyright (C) 2026 LastWave Authors.
 */
package com.blutheist.music.presence

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.blutheist.music.data.PlayerState
import com.blutheist.music.data.Settings
import com.blutheist.music.data.shownTrack
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the Discord card in step with the player: pushes on a song, play-state or seek change (not on position ticks),
 * clears it on stop or when switched off, and keeps a "Paused" card only if asked to.
 *
 * All state lives on the main thread ([scope] must be a main-thread scope, and [audioInfo] reads the player);
 * calls into Discord run on Dispatchers.IO.
 */
class DiscordPresenceManager(
    context: Context,
    private val settings: StateFlow<Settings>,
    private val player: StateFlow<PlayerState>,
    private val audioInfo: () -> AudioInfo,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val lock = Mutex()
    private var transport: DiscordIpcTransport? = null
    private var started = false
    private var wasPlaying = false
    /** When playback last paused in this run; null if it has not, so a restored session never publishes. */
    private var pausedAtMs: Long? = null
    private var lastAttemptMs: Long? = null
    private var lastKey = ""
    private var lastPushMs = 0L
    private var lastEndMs = 0L
    private var delayed: Job? = null

    fun start() {
        if (started) return
        started = true
        scope.launch {
            val prefs = settings.map { it.discordEnabled to it.discordShowPaused }.distinctUntilChanged()
            combine(player, prefs) { _, _ -> }.collect { evaluate() }
        }
        // catches a card that went stale: Discord restarted, a paused card expiring, a missed push
        scope.launch {
            while (isActive) {
                delay(DiscordPresence.PUSH_INTERVAL_MS)
                evaluate()
            }
        }
    }

    /** The app is being closed: hide the card and disconnect. */
    fun clearOnRemoval() {
        lastKey = ""
        wasPlaying = false
        pausedAtMs = null
        delayed?.cancel()
        disconnect()
    }

    private fun disconnect() {
        val active = transport ?: return
        transport = null
        lastKey = ""
        scope.launch(Dispatchers.IO) {
            runCatching { active.setActivity(null) }
            runCatching { active.close() }
        }
    }

    private fun currentSong(p: PlayerState): PresenceSong? {
        val track = shownTrack(p) ?: return null
        if (track.title.isBlank()) return null
        // during a crossfade the position and length still belong to the outgoing song: no bar until it completes
        val blending = p.blendInto != null
        val durationMs = when {
            blending -> 0L
            track.duration > 0 -> track.duration * 1000L
            else -> (p.duration * 1000).toLong()
        }
        return PresenceSong(
            videoId = track.id.takeIf { track.localPath == null && it.length == 11 },
            title = track.title,
            artist = track.artist,
            album = track.album,
            artworkUrl = track.thumb,
            durationMs = durationMs,
            positionMs = (p.position * 1000).toLong(),
            playing = p.playing,
            audio = audioInfo(),
        )
    }

    private suspend fun evaluate(): Unit = lock.withLock {
        val prefs = settings.value
        val state = player.value
        val now = SystemClock.elapsedRealtime()
        val playing = state.playing && shownTrack(state) != null
        pausedAtMs = when {
            playing || shownTrack(state) == null -> null
            wasPlaying -> now
            else -> pausedAtMs
        }
        wasPlaying = playing

        val song = if (prefs.discordEnabled) currentSong(state) else null
        if (song == null || !DiscordPresence.shouldShow(song.playing, prefs.discordShowPaused, pausedAtMs?.let { now - it })) {
            delayed?.cancel()
            disconnect()
            return@withLock
        }
        val key = DiscordPresence.signature(song)
        // the finishing time stays put while a song plays, so a jump in it means a seek
        val endMs = now + song.durationMs - song.positionMs
        val seeked = song.playing && abs(endMs - lastEndMs) > DiscordPresence.SEEK_TOLERANCE_MS
        val age = now - lastPushMs
        if (key == lastKey && !seeked && age < DiscordPresence.PUSH_INTERVAL_MS) return@withLock
        if (lastKey.isNotEmpty() && age < DiscordPresence.MIN_GAP_MS) {
            if (delayed?.isActive != true) {
                delayed = scope.launch {
                    delay(DiscordPresence.MIN_GAP_MS - age)
                    evaluate()
                }
            }
            return@withLock
        }
        val active = ensureConnected(now) ?: return@withLock
        val activity = DiscordPresence.buildActivity(song, System.currentTimeMillis())
        val sent = withContext(Dispatchers.IO) { runCatching { active.setActivity(activity) }.getOrDefault(false) }
        if (!sent) {
            Log.w(TAG, "Discord push rejected; dropping connection")
            runCatching { active.close() }
            if (transport === active) transport = null
            lastKey = ""
            lastAttemptMs = SystemClock.elapsedRealtime()
            return@withLock
        }
        lastKey = key
        lastPushMs = now
        lastEndMs = endMs
        Log.d(TAG, "Discord presence pushed: $key")
    }

    /** The open connection, or a new one if the retry gap allows it. */
    private suspend fun ensureConnected(now: Long): DiscordIpcTransport? {
        val existing = transport
        if (existing != null) {
            if (existing.isOpen) return existing
            existing.close()
            transport = null
        }
        val last = lastAttemptMs
        if (last != null && now - last < DiscordPresence.RETRY_INTERVAL_MS) return null
        lastAttemptMs = now
        val fresh = DiscordIpcTransport.connectOrNull(appContext) ?: return null
        transport = fresh
        lastAttemptMs = null
        return fresh
    }

    private companion object {
        const val TAG = "DiscordPresence"
    }
}
