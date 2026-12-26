package com.blutheist.music.recs

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class DiscoveryMode { GLOBAL, REGIONAL }

/**
 * Discovery region (src/lib/recs/region.ts): which catalogue Home, Charts and Explore are read from. Until the listener's own
 * taste says Bangla (script or a few unmistakable words, decided by [Recs.banglaTaste]) the discovery pages come from the
 * worldwide catalogue. [sync] tells the engine when the answer changed; it is awaited before every read of those pages.
 */
class DiscoveryRegion(
    /** `{searches, playlists, liked, history}` as JSON (playlists with `name` and `tracks`) */
    private val signals: () -> JsonObject,
    /** `MusicService.setDiscoveryGlobal` */
    private val setGlobal: (Boolean) -> Unit,
) {
    @Volatile var mode: DiscoveryMode? = null
        private set
    private val gate = Mutex()
    private val listeners = ArrayList<(DiscoveryMode) -> Unit>()

    /** Called when the mode is first settled and every time it changes afterwards (a cache of the other mode is stale). */
    fun onMode(fn: (DiscoveryMode) -> Unit) { listeners += fn; mode?.let(fn) }

    fun bangla(): Boolean = try { Recs.banglaTaste(signals()) } catch (_: Exception) { false }

    /** Never throws. */
    suspend fun sync() {
        gate.withLock {
            val next = if (bangla()) DiscoveryMode.REGIONAL else DiscoveryMode.GLOBAL
            if (next == mode) return
            try {
                setGlobal(next == DiscoveryMode.GLOBAL)
                mode = next
                for (l in listeners.toList()) l(next)
            } catch (_: Exception) {
                // the engine's default (worldwide) stands; the next read asks again
            }
        }
    }

    @Suppress("unused") private fun unusedImports(): Pair<JsonArray, Any> = JsonArray(emptyList()) to buildJsonObject { put("x", 1) }
}
