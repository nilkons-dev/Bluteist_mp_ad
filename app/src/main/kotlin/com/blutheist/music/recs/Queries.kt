package com.blutheist.music.recs

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What you search for, as songs (src/lib/recs/queries.ts): for the latest few searches the feed asks the catalogue for songs
 * once (a songs-only search), keeps them 6 h on disk (`search-song-cache`), and Home's song rows draw from them.
 */
@Serializable data class QueryEntry(val q: String, val songs: JsonArray, val at: Long)
@Serializable data class QueryCacheState(val byKey: Map<String, QueryEntry> = emptyMap())

class QueryCache(
    files: DataFiles,
    private val scope: CoroutineScope,
    /** `searchPageOnce(q, "songs")` → the page `{rows:[{kind:"track"|"top", song}]}` */
    private val searchSongs: suspend (String) -> JsonObject,
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<QueryCacheState>(files, scope, "search-song-cache", 0, QueryCacheState.serializer(), QueryCacheState()) {
    companion object {
        const val TTL_MS = 6 * 3_600_000L
        const val MAX_QUERIES = 10
        const val SONGS_KEPT = 40
        /** How many of the latest searches Home reads. */
        const val QUERIES_READ = 4

        fun keyOf(q: String): String = q.trim().lowercase().replace(Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+"), " ")

        /** A search worth reading as a taste: more than a couple of letters, not a link or a bare number. */
        fun usable(q: String): Boolean {
            val k = keyOf(q)
            return k.length >= 3 && !k.startsWith("http:") && !k.startsWith("https:") && !k.all { it in '0'..'9' }
        }

        /** The latest searches Home reads, newest first, each once. */
        fun latest(searches: List<String>): List<String> {
            val seen = HashSet<String>(); val out = ArrayList<String>()
            for (q in searches) {
                if (!usable(q)) continue
                if (!seen.add(keyOf(q))) continue
                out += q.trim()
                if (out.size >= QUERIES_READ) break
            }
            return out
        }
    }

    fun hydrate() = hydrate(QueryCacheState())

    @Volatile private var staleBefore = 0L
    fun markStale() { staleBefore = now() }
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val inflight = HashMap<String, Deferred<Unit>>()

    private fun put(key: String, e: QueryEntry) = synchronized(lock) {
        val byKey = LinkedHashMap(flow.value.byKey)
        byKey[key] = e
        if (byKey.size > MAX_QUERIES) byKey.keys.sortedBy { byKey[it]!!.at }.take(byKey.size - MAX_QUERIES).forEach { byKey.remove(it) }
        commit(QueryCacheState(byKey))
        version.value += 1
    }

    /** Songs for each of these searches, fetched when missing, old or marked stale. */
    suspend fun load(queries: List<String>) {
        queries.map { q ->
            val key = keyOf(q)
            val hit = flow.value.byKey[key]
            if (hit != null && now() - hit.at < TTL_MS && hit.at >= staleBefore) return@map null
            synchronized(lock) {
                inflight[key] ?: scope.async {
                    try {
                        val page = searchSongs(q)
                        val songs = ArrayList<JsonElement>()
                        for (row in (page["rows"] as? JsonArray) ?: emptyList()) {
                            val r = row as? JsonObject ?: continue
                            val kind = (r["kind"] as? JsonPrimitive)?.contentOrNull
                            if (kind == "track" || kind == "top") r["song"]?.let { songs += it }
                        }
                        if (songs.isNotEmpty()) put(key, QueryEntry(q.trim(), JsonArray(songs.take(SONGS_KEPT)), now()))
                    } catch (_: Exception) {
                        // offline: whatever was kept stands
                    } finally {
                        synchronized(lock) { inflight.remove(key) }
                    }
                }.also { inflight[key] = it }
            }
        }.filterNotNull().awaitAll()
    }

    /** What is kept for these searches: `{q, songs}`, newest search first; searches with nothing kept are left out. */
    fun peek(queries: List<String>): List<QueryEntry> =
        queries.mapNotNull { flow.value.byKey[keyOf(it)]?.takeIf { e -> e.songs.isNotEmpty() } }
}
