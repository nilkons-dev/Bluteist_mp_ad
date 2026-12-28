package com.blutheist.music.recs

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Playback resolution for recommendation cards (src/lib/recs/playback.ts). Mixes, stations and radios are descriptions of a
 * queue; this turns one into real tracks at click time. Sources (JSON): `{type:"tracks",tracks,label}`,
 * `{type:"artist-mix"|"artist-radio",artistId,name}`, `{type:"album",albumId,name}`, `{type:"yt-playlist",playlistId,name}`.
 */
class PlaybackSources(
    private val bundle: suspend (String) -> JsonObject?,
    private val playTracks: (JsonArray) -> Unit,
    private val toast: (String, error: Boolean) -> Unit,
    private val playAlbum: suspend (String) -> Unit,
    private val playPlaylist: suspend (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.a(k: String) = (this[k] as? JsonArray) ?: JsonArray(emptyList())

    private fun dedupeById(tracks: List<JsonElement>): List<JsonElement> {
        val seen = HashSet<String>()
        return tracks.filter { t -> val o = t as? JsonObject; o != null && seen.add(o.s("id")) }
    }

    private fun playResolved(tracks: List<JsonElement>, label: String) {
        if (tracks.isEmpty()) { toast("Couldn't build \"$label\" right now", true); return }
        playTracks(JsonArray(tracks))
    }

    suspend fun play(source: JsonObject) {
        try {
            when (source.s("type")) {
                "tracks" -> { playResolved(dedupeById(source.a("tracks")), source.s("label")); return }
                "album" -> { playAlbum(source.s("albumId")); return }
                "yt-playlist" -> { playPlaylist(source.s("playlistId")); return }
            }
            val name = source.s("name"); val artistId = source.s("artistId")
            toast("Loading $name…", false)
            val b = bundle(artistId)
            if (b == null || b.a("topSongs").isEmpty()) { toast("Couldn't build \"$name\" right now", true); return }
            if (source.s("type") == "artist-mix") {
                // The artist's own songs, freshly shuffled per click: a mix is a queue, so click-time order is fair game.
                val shuffled = Recs.shuffleBySeedKey(JsonArray(dedupeById(b.a("topSongs"))), artistId, now())
                playResolved(shuffled.take(30), name)
                return
            }
            // artist-radio: the seed artist plus what their related artists bring.
            val related = b.a("related").take(4)
            val relatedBundles = related.map { bundle((it as JsonObject).s("id")) }
            val seed = dedupeById(b.a("topSongs"))
            val extras = ArrayList<JsonElement>()
            val seenArtists = HashMap<String, Int>()
            for (rb in relatedBundles) {
                if (rb == null) continue
                for (t in rb.a("topSongs")) {
                    val artist = (t as JsonObject).s("artist")
                    val n = seenArtists[artist] ?: 0
                    if (n >= 4) continue // artist diversity inside the radio
                    seenArtists[artist] = n + 1
                    extras += t
                }
            }
            val extrasShuffled = Recs.shuffleBySeedKey(JsonArray(extras), artistId, now())
            // Interleave: 2 seed songs, then 1 related: the seed stays in charge.
            val mixed = ArrayList<JsonElement>()
            var si = 0; var ei = 0
            while (si < seed.size || ei < extrasShuffled.size) {
                var k = 0
                while (k < 2 && si < seed.size) { mixed += seed[si++]; k++ }
                if (ei < extrasShuffled.size) mixed += extrasShuffled[ei++]
            }
            playResolved(mixed.take(40), name)
        } catch (_: Exception) {
            toast("Couldn't play that right now", true)
        }
    }
}
