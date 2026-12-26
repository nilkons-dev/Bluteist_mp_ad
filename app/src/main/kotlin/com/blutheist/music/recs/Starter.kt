package com.blutheist.music.recs

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicInteger

/** [data] is `starterAssemble`'s `{shelves, songs}`. */
@Serializable data class StarterState(val data: JsonObject? = null, val at: Long = 0, val country: String = "")

/** lib/recs/starter.ts: the market's starter shelves, three searches at a time, kept six hours. */
class Starter(
    files: DataFiles,
    private val scope: CoroutineScope,
    private val search: suspend (String) -> JsonObject,
    private val country: () -> String,
    private val syncRegion: suspend () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<StarterState>(files, scope, "starter-v4", 0, StarterState.serializer(), StarterState()) {
    private companion object { const val TTL_MS = 6 * 3_600_000L }

    /** What Home paints: the cached copy at once, then rows as the searches land. */
    val content = kotlinx.coroutines.flow.MutableStateFlow<JsonObject?>(null)
    private var job: Job? = null

    fun hydrate() {
        hydrate(StarterState())
        state.value.data?.let { content.value = it }
    }

    private fun count(d: JsonObject?) = (d?.get("shelves") as? JsonArray)?.size ?: 0

    private fun paint(d: JsonObject) = synchronized(lock) {
        if (count(d) > 0 && count(d) >= count(content.value)) content.value = d
    }

    /** Starts a load unless one runs; it outlives the screen that asked. */
    fun ensure() = synchronized(lock) {
        if (job?.isActive == true) return@synchronized
        job = scope.launch(Dispatchers.Default) {
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Starter", "load", e)
            }
        }
    }

    private suspend fun load() {
        syncRegion()
        val market = country()
        val kept = state.value
        kept.data?.let { paint(it) }
        if (kept.data != null && kept.country == market && now() - kept.at < TTL_MS && count(kept.data) >= 5) return
        val seeds = Recs.starterSeeds(market)
        val results = Array<kotlinx.serialization.json.JsonElement>(seeds.size) { JsonNull }
        fun assemble() = synchronized(results) { Recs.starterAssemble(seeds, JsonArray(results.toList())) }
        val next = AtomicInteger(0)
        coroutineScope {
            repeat(3) {
                launch {
                    while (true) {
                        val i = next.getAndIncrement()
                        if (i >= seeds.size) break
                        try {
                            val q = ((seeds[i] as JsonObject)["q"] as kotlinx.serialization.json.JsonPrimitive).content
                            val found = search(q)
                            synchronized(results) { results[i] = found }
                            paint(assemble())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) { /* one failed seed: the others still fill the page */ }
                    }
                }
            }
        }
        val data = assemble()
        paint(data)
        if (count(data) >= 5) synchronized(lock) { commit(StarterState(data, now(), market)) }
    }
}
