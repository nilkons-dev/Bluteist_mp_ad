package com.blutheist.music.covers

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import com.blutheist.music.util.Artwork
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable

@Serializable data class CoverEntry(val covers: List<String> = emptyList(), val at: Long = 0)
@Serializable data class ExploreCoversState(val byKey: Map<String, CoverEntry> = emptyMap())

/**
 * lib/exploreCovers.ts: a mood or genre card's first playlist covers, kept a week. A card calls [request] once it is on
 * screen (and again when [ready] or its entry changes); three pages load at a time.
 */
class ExploreCovers(
    files: DataFiles,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<ExploreCoversState>(files, scope, "explore-covers", 0, ExploreCoversState.serializer(), ExploreCoversState()) {
    private val gate = Semaphore(AT_ONCE)
    private val asking = ConcurrentHashMap.newKeySet<String>()
    /** Cards whose saved covers stopped loading this session: asked again once, never in a loop. */
    private val reasked = ConcurrentHashMap.newKeySet<String>()
    private val hydrated = MutableStateFlow(false)
    /** Asking before the saved covers are read would fetch every card again. */
    val ready: StateFlow<Boolean> = hydrated

    fun hydrate() {
        hydrate(ExploreCoversState())
        hydrated.value = true
    }

    fun request(key: String, load: suspend () -> List<String>) {
        if (key.isEmpty() || !hydrated.value) return
        val entry = flow.value.byKey[key]
        if (entry != null && now() - entry.at < FRESH_MS) return
        if (!asking.add(key)) return
        scope.launch {
            try {
                gate.withPermit {
                    val covers = load().filter(Artwork::urlOk)
                    if (covers.isNotEmpty()) put(key, covers)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // asked again next visit
            } finally {
                asking.remove(key)
            }
        }
    }

    /** A saved cover would not load (the UI hides it): the card's covers are dropped and asked again. */
    fun failed(key: String) {
        if (key.isEmpty() || !reasked.add(key)) return
        synchronized(lock) { commit(ExploreCoversState(flow.value.byKey - key)) }
    }

    private fun put(key: String, covers: List<String>) = synchronized(lock) {
        var byKey = flow.value.byKey + (key to CoverEntry(covers, now()))
        if (byKey.size > KEEP) byKey = byKey - byKey.entries.sortedBy { it.value.at }.take(byKey.size - KEEP).map { it.key }.toSet()
        commit(ExploreCoversState(byKey))
    }

    private companion object {
        const val FRESH_MS = 7 * 24 * 3_600_000L
        const val KEEP = 200
        const val AT_ONCE = 3
    }
}
