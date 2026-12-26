package com.blutheist.music.recs

import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.ArtistMeta
import com.blutheist.music.data.DAY_MS
import com.blutheist.music.data.Faded
import com.blutheist.music.data.FollowedArtist
import com.blutheist.music.data.JournalEntry
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.SkipEntry
import com.blutheist.music.data.fadedCount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.*
import java.util.Calendar

private val ProfileJson = Json { encodeDefaults = true; explicitNulls = false }

/** `useTasteProfile`: the listener's profile as it stands now (the math is `computeTasteProfile` in Rust). */
fun tasteProfileNow(c: AppContainer): JsonObject {
    val lib = c.library.state.value
    // Podcast episodes are not music taste.
    val history = ProfileJson.encodeToJsonElement(ListSerializer(Track.serializer()), lib.history.filter { it.episode != true })
    val liked = ProfileJson.encodeToJsonElement(ListSerializer(Track.serializer()), lib.liked.filter { it.episode != true })
    val searches = JsonArray(c.recents.state.value.searches.map { JsonPrimitive(it) })
    val profile = Recs.tasteProfile(buildJsonObject {
        put("all", c.stats.summary("all"))
        put("month", c.stats.summary("month"))
        put("history", history)
        put("liked", liked)
        put("playlists", ProfileJson.encodeToJsonElement(ListSerializer(Playlist.serializer()), lib.playlists))
        put("searches", searches)
        put("skips", ProfileJson.encodeToJsonElement(MapSerializer(String.serializer(), SkipEntry.serializer()), c.listening.state.value.skips))
        put("followed", ProfileJson.encodeToJsonElement(ListSerializer(FollowedArtist.serializer()), lib.followedArtists))
        put("journal", ProfileJson.encodeToJsonElement(ListSerializer(JournalEntry.serializer()), c.journal.state.value.entries))
        put("hiddenArtists", ProfileJson.encodeToJsonElement(MapSerializer(String.serializer(), Faded.serializer()), c.homeEngagement.state.value.hiddenArtists))
        put("artistMeta", ProfileJson.encodeToJsonElement(MapSerializer(String.serializer(), ArtistMeta.serializer()), c.artistMeta.state.value.byName))
        put("now", System.currentTimeMillis())
        put("hour", Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    })
    return JsonObject(profile + mapOf("recentlyPlayed" to history, "liked" to liked, "searches" to searches))
}

private data class Signature(val signal: Boolean, val sig: String, val searchSig: String, val hasSearches: Boolean, val reload: Int)

/** `MayLikeRunner` (mayLike.ts `useMayLikeEngine`): keeps "You may like" up to date for as long as the app lives. */
fun startMayLikeRunner(c: AppContainer) {
    val hub = c.recs
    val settled = MutableStateFlow(0)
    var lastReload = c.ui.state.value.homeReloadNonce
    var latest: Signature? = null
    var built: Signature? = null
    var lastTick = 0
    c.scope.launch {
        // only what can move the rows; playback position and other state never reach here
        combine(
            c.library.state, c.recents.state, c.listening.state,
            combine(c.journal.version, c.homeEngagement.hiddenVersion, settled) { _, _, _ -> 0 },
            combine(c.ui.state.map { it.homeReloadNonce }, c.spotifyHub.state.map { it.status.connected }) { r, s -> r to s }.distinctUntilChanged(),
        ) { _, _, _, _, ui -> ui }.collect { (reload, spotifyOn) ->
            try {
                val profile = tasteProfileNow(c)
                val playlists = c.library.state.value.playlists
                val playlistSongs = playlists.sumOf { it.tracks.size }
                val searches = QueryCache.latest(c.recents.state.value.searches)
                val artists = (profile["artists"] as? JsonArray).orEmpty().map { it.jsonObject }
                val liked = (profile["liked"] as JsonArray).size
                val signal = artists.isNotEmpty() || liked > 0 || playlistSongs > 0 || searches.isNotEmpty() || spotifyOn
                val searchSig = searches.take(3).joinToString("|") { MayLike.qKey(it) }
                val sig = listOf(
                    artists.take(6).joinToString(",") { it["key"]?.jsonPrimitive?.content.orEmpty() },
                    searchSig, if (spotifyOn) 1 else 0, playlists.size, playlistSongs / 5, liked / 3,
                    c.homeEngagement.hiddenVersion.value,
                ).joinToString(";")
                val next = Signature(signal, sig, searchSig, searches.isNotEmpty(), reload)
                val forced = lastReload != reload
                // as the original: act on a change, a manual refresh, or a build that ended behind what is wanted now
                val tick = settled.value
                val missed = tick != lastTick && built != next
                lastTick = tick
                if (next == latest && !forced && !missed) return@collect
                lastReload = reload
                latest = next
                hub.mayLike.update(
                    signal, sig, searchSig, searches.isNotEmpty(), forced,
                    makeInput = {
                        built = next
                        val now = System.currentTimeMillis()
                        val avoid = HashSet<String>()
                        for (a in artists) {
                            val lately = a["lately"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                            val skips = a["skips"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                            if ((skips >= 3 && lately <= 0) || lately < -1) a["key"]?.jsonPrimitive?.content?.let { avoid.add(it) }
                        }
                        for ((k, h) in c.homeEngagement.state.value.hiddenArtists) if (fadedCount(h, now, 30.0 * DAY_MS) >= 2) avoid.add(k)
                        MayLikeInput(
                            profile,
                            c.library.state.value.playlists.map { ProfileJson.encodeToJsonElement(ListSerializer(Track.serializer()), it.tracks).jsonArray },
                            searches, avoid, c.homeEngagement.hiddenNow(now),
                        )
                    },
                    onRows = {},
                    onSettled = { settled.value++ },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MayLike", "runner", e)
            }
        }
    }
}
