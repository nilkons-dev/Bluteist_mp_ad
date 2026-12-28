package com.blutheist.music.recs

import com.blutheist.music.util.runQuietly
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Candidate generation (src/lib/recs/candidates.ts): each artist the taste profile cares about is resolved to its page once
 * and kept as a "bundle" — top songs, album cards and the related-artists shelf. A 12 h TTL, in-flight de-duplication and a
 * disk-backed cache (`artist-bundle-cache`) so a launch paints from the last session. Bundles stay JSON (the Rust section
 * builder reads them as they are): `{artistId, name, thumb, topSongs, albums, related, playlists, fetchedAt}`.
 */
@Serializable data class BundleEntry(val bundle: JsonObject, val at: Long)
@Serializable data class BundleCacheState(val byId: Map<String, BundleEntry> = emptyMap())

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray) ?: emptyList()
private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

class BundleCache(
    files: DataFiles,
    private val scope: CoroutineScope,
    /** the artist page (MusicService.getArtistPage) */
    private val fetchArtist: suspend (String) -> JsonObject,
    /** seeds the About panel's cache from the same page (artistAbout); optional */
    private val onPage: (JsonObject, String) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<BundleCacheState>(files, scope, "artist-bundle-cache", 0, BundleCacheState.serializer(), BundleCacheState()) {
    companion object {
        const val TTL_MS = 12 * 3_600_000L
        const val MAX_BUNDLES = 24

        /** `harvest(page, artistId)` */
        fun harvest(page: JsonObject, artistId: String, at: Long): JsonObject {
            val items = page.arr("shelves").flatMap { (it as? JsonObject)?.arr("items") ?: emptyList() }.mapNotNull { it as? JsonObject }
            val albums = ArrayList<JsonElement>(); val seenA = HashSet<String>()
            for (i in items) {
                if (i.str("kind") != "album") continue
                val a = i["album"].obj() ?: continue
                if (!seenA.add(a.str("id") ?: "")) continue
                albums += a
            }
            val related = ArrayList<JsonElement>(); val seenR = hashSetOf(artistId)
            for (i in items) {
                if (i.str("kind") != "artist") continue
                val a = i["artist"].obj() ?: continue
                if (!seenR.add(a.str("id") ?: "")) continue
                related += a
            }
            val playlists = ArrayList<JsonElement>(); val seenP = HashSet<String>()
            for (i in items) {
                if (i.str("kind") != "playlist") continue
                val p = i["playlist"].obj() ?: continue
                if (p.str("thumb").isNullOrEmpty() || !seenP.add(p.str("id") ?: "")) continue
                playlists += p
            }
            val artist = page["artist"].obj()
            return buildJsonObject {
                put("artistId", artistId)
                put("name", artist?.str("name") ?: "")
                put("thumb", artist?.str("thumb")?.let { JsonPrimitive(it) } ?: JsonNull)
                put("topSongs", JsonArray(page.arr("songs").take(40)))
                put("albums", JsonArray(albums.take(20)))
                put("related", JsonArray(related.take(16)))
                put("playlists", JsonArray(playlists.take(12)))
                put("fetchedAt", at)
            }
        }
    }

    fun hydrate() = hydrate(BundleCacheState())

    /** A manual refresh marks every bundle fetched before now as stale: still painted, but fetched again. */
    @Volatile private var staleBefore = 0L
    fun markStale() { staleBefore = now() }

    private val inflight = HashMap<String, Deferred<JsonObject?>>()

    /** Bumped on every write (and on hydrate) so the feed can repaint wave 0 the moment the cache lands. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun peek(artistId: String?): JsonObject? = if (artistId.isNullOrEmpty()) null else flow.value.byId[artistId]?.bundle

    private fun put(id: String, bundle: JsonObject) = synchronized(lock) {
        val byId = LinkedHashMap(flow.value.byId)
        byId[id] = BundleEntry(bundle, now())
        if (byId.size > MAX_BUNDLES) byId.keys.sortedBy { byId[it]!!.at }.take(byId.size - MAX_BUNDLES).forEach { byId.remove(it) }
        commit(BundleCacheState(byId))
        version.value += 1
    }

    suspend fun get(artistId: String): JsonObject? {
        if (artistId.isEmpty()) return null
        val hit = flow.value.byId[artistId]
        if (hit != null && now() - hit.at < TTL_MS && hit.at >= staleBefore) return hit.bundle
        val task = synchronized(lock) {
            inflight[artistId] ?: scope.async {
                try {
                    val page = fetchArtist(artistId)
                    if (page["artist"] !is JsonObject) return@async hit?.bundle
                    val b = harvest(page, artistId, now())
                    put(artistId, b)
                    runQuietly { onPage(page, artistId) }
                    b
                } catch (_: Exception) {
                    hit?.bundle // offline during a refresh: the last copy is still better than none
                } finally {
                    synchronized(lock) { inflight.remove(artistId) }
                }
            }.also { inflight[artistId] = it }
        }
        return task.await()
    }

    /** Enforce the entry cap (drop the least recently fetched). TTL-expired bundles survive: they are the instant cold-start paint. */
    fun prune() = synchronized(lock) {
        val byId = flow.value.byId
        if (byId.size <= MAX_BUNDLES) return@synchronized
        val next = LinkedHashMap(byId)
        byId.keys.sortedBy { byId[it]!!.at }.take(byId.size - MAX_BUNDLES).forEach { next.remove(it) }
        commit(BundleCacheState(next))
    }

    @Suppress("unused") private val unused: CompletableDeferred<Unit>? = null
}
