package com.blutheist.music.recs

import com.blutheist.music.util.runQuietly
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.Spotify
import com.blutheist.music.data.SpotifyPlaylistInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Artists in the listener's Spotify library (Liked Songs and the first playlists), counted by songs — `spotifyArtists()` of
 * src/lib/recs/mayLike.ts, for `MayLike`'s `spotifyArtists`. Kept for a day in `may-like-sp-artists` (the original's localStorage key).
 */
class SpotifyArtists(
    private val files: DataFiles,
    private val spotify: Spotify,
    /** The sign-in's playlists as last listed (Liked Songs first). */
    private val playlists: () -> List<SpotifyPlaylistInfo>,
    /** `MayLike.isArtistName` (an artist worth naming, not "Unknown artist" or "Topic"). */
    private val isArtistName: (String) -> Boolean,
    private val online: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object { const val FILE = "may-like-sp-artists"; const val TTL_MS = 24 * 3_600_000L }

    suspend fun read(): List<Triple<String, String, Int>> {
        if (!spotify.status().connected) return emptyList()
        (files.read(FILE) as? JsonObject)?.let { c ->
            val at = c["at"]?.jsonPrimitive?.content?.toDoubleOrNull()
            if (at != null && now() - at < TTL_MS) {
                return c["artists"]!!.jsonArray.map { it.jsonArray.let { a -> Triple(a[0].jsonPrimitive.content, a[1].jsonPrimitive.content, a[2].jsonPrimitive.content.toInt()) } }
            }
        }
        if (!online()) return emptyList()
        // The first playlists are opened together, not one after another.
        val lists = coroutineScope {
            playlists().take(4).map { p -> async { try { spotify.playlist(p.id) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } }.map { it.await() }
        }
        val out = LinkedHashMap<String, Triple<String, String, Int>>()
        for (pl in lists) {
            if (pl == null) continue // one playlist that won't open is skipped
            for (song in pl.songs.take(150)) {
                val name = Recs.leadArtist(song.artist)
                val key = MayLike.keyOf(name)
                if (!isArtistName(name)) continue
                val cur = out[key]
                out[key] = if (cur != null) Triple(cur.first, cur.second, cur.third + 1) else Triple(key, name, 1)
            }
        }
        val list = out.values.toList()
        if (list.isNotEmpty()) {
            runQuietly {
                files.write(FILE, buildJsonObject {
                    put("at", now())
                    put("artists", JsonArray(list.map { (k, n, c) -> JsonArray(listOf(JsonPrimitive(k), JsonPrimitive(n), JsonPrimitive(c))) }))
                })
            }
        }
        return list
    }
}
