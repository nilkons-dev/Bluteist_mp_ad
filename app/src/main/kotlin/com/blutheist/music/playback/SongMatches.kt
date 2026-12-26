package com.blutheist.music.playback

import com.blutheist.music.backend.Track
import com.blutheist.music.data.ImportSong
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface MatchState {
    data object Matching : MatchState
    data class Matched(val track: Track) : MatchState
    /** nothing that is this song was found anywhere */
    data object Missing : MatchState
    /** the search itself failed (offline); retried on request */
    data object Failed : MatchState
}

/**
 * Matches songs from elsewhere to YouTube Music, four at a time (src/lib/useSongMatches.ts). Collect while the page is
 * shown; collecting again is a retry. Answers are kept for the session. Leaving stops whatever hasn't started, while a
 * search already under way (on [scope]) still finishes and is remembered.
 */
class SongMatches(
    private val scope: CoroutineScope,
    private val match: suspend (ImportSong, String) -> Track?,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val known = ConcurrentHashMap<String, MatchState>()

    private fun keyOf(s: ImportSong, prefer: String) = "${s.spotifyId ?: "${s.title}|${s.artist}|${s.duration}"}|$prefer"

    fun states(songs: List<ImportSong>?, prefer: String): Flow<List<MatchState>> = channelFlow {
        if (songs == null) {
            send(emptyList())
            return@channelFlow
        }
        val out = songs.map { known[keyOf(it, prefer)] ?: MatchState.Matching }.toMutableList()
        send(out.toList())
        val todo = out.indices.filter { out[it] == MatchState.Matching }
        val cursor = AtomicInteger()
        val page = this
        repeat(WORKERS) {
            launch {
                while (true) {
                    val i = todo.getOrNull(cursor.getAndIncrement()) ?: break
                    val result = scope.async { find(songs[i], prefer) { page.isActive } }.await()
                    synchronized(out) {
                        out[i] = result
                        trySend(out.toList())
                    }
                }
            }
        }
    }.conflate() // a slow reader sees only the newest list

    private suspend fun find(song: ImportSong, prefer: String, live: () -> Boolean): MatchState {
        var attempt = 0
        while (true) {
            try {
                val track = match(song, prefer)
                val state = if (track != null) MatchState.Matched(track) else MatchState.Missing
                known[keyOf(song, prefer)] = state
                return state
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (attempt >= RETRIES) return MatchState.Failed
                wait(RETRY_WAIT_MS * (attempt + 1))
                if (!live()) return MatchState.Matching
                attempt++
            }
        }
    }

    private companion object {
        const val WORKERS = 4
        const val RETRIES = 3
        const val RETRY_WAIT_MS = 700L
    }
}
