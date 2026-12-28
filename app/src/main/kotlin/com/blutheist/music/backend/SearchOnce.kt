package com.blutheist.music.backend

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject

/**
 * One search per query and filter for a minute, shared by the Search page and the typeahead (src/lib/searchOnce.ts): typing on the
 * Search page asks both for the same page. A failed search is forgotten, so the next ask tries again.
 */
class SearchOnce(
    private val search: suspend (query: String, filter: String) -> JsonObject,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val at: Long, val page: CompletableDeferred<JsonObject>)

    private val recent = LinkedHashMap<String, Entry>()

    suspend fun page(query: String, filter: String): JsonObject {
        val key = "$filter:${query.lowercase()}"
        val mine = CompletableDeferred<JsonObject>()
        val hit = synchronized(recent) {
            val h = recent[key]
            if (h != null && now() - h.at < KEEP_MS) h.page
            else {
                recent.remove(key)
                recent[key] = Entry(now(), mine)
                if (recent.size > KEEP_MAX) recent.keys.firstOrNull()?.let { recent.remove(it) }
                null
            }
        }
        if (hit != null) return hit.await()
        return try {
            search(query, filter).also { mine.complete(it) }
        } catch (e: Throwable) {
            synchronized(recent) { if (recent[key]?.page === mine) recent.remove(key) }
            mine.completeExceptionally(e)
            throw e
        }
    }

    companion object { const val KEEP_MS = 60_000L; const val KEEP_MAX = 40 }
}
