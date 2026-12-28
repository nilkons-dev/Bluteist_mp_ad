package com.blutheist.music.ui.explore

import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.TrackJson
import com.blutheist.music.recs.Recs
import com.blutheist.music.ui.search.MOOD_BROWSE_ID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** views/MoodView.tsx: the page and mix caches, and what the page shows. */
private const val TTL_MS = 3_600_000L
/** The mix draws on the category's first playlists: YouTube's own featured ones. */
private const val MIX_SOURCES = 3

internal object MoodCache {
    val pages = HashMap<String, Pair<JsonObject, Long>>()
    val mixes = HashMap<String, Pair<List<Track>, Long>>()
}

internal fun JsonObject.string(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

/** The category's page; null when it can't be had (an older copy stands in). */
internal suspend fun loadMoodPage(container: AppContainer, params: String): JsonObject? {
    val hit = MoodCache.pages[params]
    if (hit != null && System.currentTimeMillis() - hit.second < TTL_MS) return hit.first
    return try {
        val page = container.music.getMoodPage(MOOD_BROWSE_ID, params)
        if (!(page["shelves"] as? JsonArray).isNullOrEmpty()) MoodCache.pages[params] = page to System.currentTimeMillis()
        page
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        hit?.first
    }
}

internal class MoodItems(val playlists: List<JsonObject>, val albums: List<JsonObject>, val artists: List<JsonObject>, val songs: List<Track>) {
    val isEmpty get() = playlists.isEmpty() && albums.isEmpty() && artists.isEmpty() && songs.isEmpty()
}

internal fun moodItems(page: JsonObject?): MoodItems {
    val items = (page?.get("shelves") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .flatMap { (it["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
    fun unique(kind: String) = items.mapNotNull { it[kind] as? JsonObject }.distinctBy { it.string("id") }
    val songs = items.mapNotNull { TrackJson.decode(it["track"] as? JsonObject) }.distinctBy { it.id }
    return MoodItems(unique("playlist"), unique("album"), unique("artist"), songs)
}

/** The category's Blutheist mix: its own songs first, then its top playlists' songs, in turns. */
internal suspend fun loadMoodMix(container: AppContainer, params: String, page: JsonObject, playlists: List<JsonObject>): List<Track> {
    val hit = MoodCache.mixes[params]
    if (hit != null && System.currentTimeMillis() - hit.second < TTL_MS) return hit.first
    val own = (page["shelves"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .flatMap { (it["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
        .mapNotNull { it["track"] as? JsonObject }.distinctBy { it.string("id") }
    val lists = coroutineScope {
        playlists.take(MIX_SOURCES).map { p ->
            async {
                try {
                    container.music.getPlaylistPage(p.string("id"))["tracks"] as? JsonArray ?: JsonArray(emptyList())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    JsonArray(emptyList())
                }
            }
        }.awaitAll()
    }
    val all = JsonArray(if (own.isEmpty()) lists else listOf(JsonArray(own)) + lists)
    val tracks = withContext(Dispatchers.Default) { Recs.buildMix(all).mapNotNull { TrackJson.decode(it as? JsonObject) } }
    if (tracks.isNotEmpty()) MoodCache.mixes[params] = tracks to System.currentTimeMillis()
    return tracks
}
