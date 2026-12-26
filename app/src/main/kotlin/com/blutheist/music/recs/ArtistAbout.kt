package com.blutheist.music.recs

import com.blutheist.music.backend.Track
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable data class ArtistAbout(
    val artistId: String,
    val name: String,
    val thumb: String? = null,
    /** the "About the artist" blurb, when YouTube wrote one */
    val description: String? = null,
    /** "332M monthly audience" off the page header */
    val monthlyListeners: String? = null,
    val subscriberCount: String? = null,
)

@Serializable data class AboutEntry(val about: ArtistAbout? = null, val at: Long = 0)
@Serializable data class AboutState(val byKey: Map<String, AboutEntry> = emptyMap())

private fun JsonObject?.text(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * About-the-artist data for the playing track (src/lib/artistAbout.ts), in the disk-backed `artist-about-cache`. Screens
 * collect [state] so a seed from the Home feed shows up at once.
 */
class ArtistAboutCache(
    files: DataFiles,
    private val scope: CoroutineScope,
    /** MusicService.searchAll */
    private val search: suspend (String) -> JsonObject,
    /** MusicService.getArtistPage */
    private val artistPage: suspend (String) -> JsonObject,
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<AboutState>(files, scope, "artist-about-cache", 0, AboutState.serializer(), AboutState()) {

    fun hydrate() = hydrate(AboutState())

    /** A podcast episode's "artist" is its show: there is no artist to look up. */
    private fun keyOf(track: Track): String? = if (track.episode == true) null else track.artistId ?: "name:${track.artist}"

    fun peek(track: Track): ArtistAbout? = keyOf(track)?.let { flow.value.byKey[it]?.about }

    private fun put(key: String, about: ArtistAbout?) = synchronized(lock) {
        val byKey = LinkedHashMap(flow.value.byKey)
        byKey[key] = AboutEntry(about, now())
        if (byKey.size > MAX_ABOUT) byKey.keys.sortedBy { byKey[it]!!.at }.take(byKey.size - MAX_ABOUT).forEach { byKey.remove(it) }
        commit(AboutState(byKey))
    }

    suspend fun about(track: Track): ArtistAbout? {
        val key = keyOf(track) ?: return null
        flow.value.byKey[key]?.let { return it.about }
        return scope.async { resolve(track).also { put(key, it) } }.await()
    }

    private suspend fun resolve(track: Track): ArtistAbout? = try {
        var id = track.artistId
        var name = track.artist
        if (id.isNullOrEmpty()) {
            id = null
            if (track.artist.isNotEmpty() && track.artist.trim().lowercase() != "unknown artist") {
                val top = (search(track.artist)["artists"] as? JsonArray)?.firstOrNull() as? JsonObject
                id = top.text("id")?.ifEmpty { null }
                if (id != null) name = top.text("name")?.ifEmpty { null } ?: track.artist
            }
        }
        id?.let { fromPage(artistPage(it), it, name) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun fromPage(page: JsonObject, artistId: String, fallbackName: String): ArtistAbout? {
        val artist = page["artist"] as? JsonObject ?: return null
        return ArtistAbout(
            artistId = artistId,
            name = artist.text("name")?.ifEmpty { null } ?: fallbackName,
            thumb = artist.text("thumb"),
            description = page.text("description"),
            monthlyListeners = page.text("monthlyListeners"),
            subscriberCount = page.text("subscriberCount"),
        )
    }

    /** Seeds from an artist page fetched elsewhere (the Home feed's bundle refreshes read the same page). */
    fun seed(page: JsonObject, artistId: String, fallbackName: String = "") {
        if (artistId.isEmpty()) return
        put(artistId, fromPage(page, artistId, fallbackName) ?: return)
    }

    companion object {
        const val MAX_ABOUT = 120

        /** "332M monthly audience" → the chip text the app shows everywhere else. */
        fun monthlyListenersLabel(about: ArtistAbout?): String? {
            val count = about?.monthlyListeners?.split(" ")?.firstOrNull()
            return if (count.isNullOrEmpty()) null else "$count monthly listeners"
        }
    }
}
