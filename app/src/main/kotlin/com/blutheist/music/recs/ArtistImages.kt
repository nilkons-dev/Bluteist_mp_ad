package com.blutheist.music.recs

import com.blutheist.music.backend.Track
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [artistImage]: the artist's photo, not the song's artwork. [albumFill]: the album name when the track lacks one. */
data class ArtistPanelData(val artistImage: String? = null, val albumFill: String? = null)

private fun JsonObject?.text(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject?.rows(k: String): List<JsonObject> = (this?.get(k) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
private fun norm(s: String) = s.trim().lowercase()
private const val JUNK_ARTIST = "unknown artist"

/** Artist imagery and album fill for the Now Playing panel (src/lib/artistImage.ts). Results are kept for the session. */
class ArtistImages(
    private val scope: CoroutineScope,
    /** MusicService.searchAll */
    private val search: suspend (String) -> JsonObject,
    /** MusicService.getArtistPage */
    private val artistPage: suspend (String) -> JsonObject,
) {
    private val cache = ConcurrentHashMap<String, ArtistPanelData>()

    private fun keyOf(t: Track) = "${t.artistId ?: "name:${t.artist}"}|${t.title}"

    /** What can be shown at once, without a lookup. */
    fun peek(track: Track): ArtistPanelData =
        if (!track.artistImage.isNullOrEmpty()) ArtistPanelData(track.artistImage) else cache[keyOf(track)] ?: ArtistPanelData()

    suspend fun panelData(track: Track): ArtistPanelData {
        // The track already carries its artist photo — nothing to look up.
        if (!track.artistImage.isNullOrEmpty()) return ArtistPanelData(track.artistImage)
        val key = keyOf(track)
        cache[key]?.let { return it }
        // On the app's scope: a panel that goes away doesn't cancel the lookup, and the answer is still remembered.
        return scope.async { resolve(track).also { cache[key] = it } }.await()
    }

    private suspend fun quietly(read: suspend () -> Unit) {
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // network hiccups just mean fallbacks
        }
    }

    private suspend fun resolve(track: Track): ArtistPanelData {
        // The scan seeds untagged local files with this placeholder — treat it as "no album".
        val needsAlbum = track.album.isNullOrEmpty() || track.album == "Unknown album"
        var image: String? = null
        var album: String? = null
        quietly {
            val id = track.artistId
            if (!id.isNullOrEmpty()) {
                val page = artistPage(id)
                image = (page["artist"] as? JsonObject).text("thumb")
                val title = norm(track.title)
                album = page.rows("songs").find { norm(it.text("title") ?: "") == title }.text("album")
            } else if (track.artist.isNotEmpty() && norm(track.artist) != JUNK_ARTIST) {
                val res = search(track.artist)
                image = res.rows("artists").firstOrNull().text("thumb")
                val title = norm(track.title)
                val artist = norm(track.artist)
                album = res.rows("songs").find { norm(it.text("title") ?: "") == title && (it.text("artist") ?: "").lowercase().contains(artist) }.text("album")
            }
        }
        if (needsAlbum && album.isNullOrEmpty()) album = albumBySongSearch(track)
        return ArtistPanelData(image, album)
    }

    /** Song search results almost always carry the album the artist page omitted. */
    private suspend fun albumBySongSearch(track: Track): String? {
        var found: String? = null
        quietly {
            val junk = norm(track.artist) == JUNK_ARTIST
            val q = listOf(track.title.trim(), if (junk) "" else track.artist.trim()).filter { it.isNotEmpty() }.joinToString(" ")
            val t = norm(track.title)
            val a = norm(track.artist)
            val match = search(q).rows("songs").find { s ->
                val st = norm(s.text("title") ?: "")
                // Exact, or a substring once both titles are long enough that "Run" can't swallow "Runaway".
                val titleHit = st == t || (minOf(st.length, t.length) >= 6 && (st.contains(t) || t.contains(st)))
                val sa = norm(s.text("artist") ?: "")
                titleHit && (junk || sa.contains(a) || a.contains(sa))
            }
            found = match.text("album")?.trim()?.takeIf { it.isNotEmpty() && it != "Unknown album" }
        }
        return found
    }
}
