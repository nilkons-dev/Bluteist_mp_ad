package com.blutheist.music.lyrics

import com.blutheist.music.backend.LyricsResult
import com.blutheist.music.backend.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** `requestLyrics` of components/LyricsCenter.tsx: one lookup per track, shared by the prefetch and the view. */
class LyricsRequests(private val scope: CoroutineScope, private val fetch: suspend (Track) -> LyricsResult?) {
    private val cache = LinkedHashMap<String, Deferred<LyricsResult?>>()

    @Synchronized
    fun request(track: Track): Deferred<LyricsResult?> = cache[track.id] ?: scope.async {
        try {
            fetch(track)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }.also {
        cache[track.id] = it
        if (cache.size > 24) cache.remove(cache.keys.first())
    }
}
