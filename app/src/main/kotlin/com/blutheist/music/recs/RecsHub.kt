package com.blutheist.music.recs

import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Market
import com.blutheist.music.backend.SearchOnce
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.SpotifyPlaylistInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull

/**
 * The recommendation engine's object graph (the wiring electron/main.ts + the stores did in the renderer): caches, the discovery
 * region, the Home feed and "May like". The stores and services come from [AppContainer].
 */
class RecsHub(private val c: AppContainer) {
    val searchOnce = SearchOnce({ q, f -> c.music.searchPage(q, f) })

    /** The launch animation has handed over (the UI completes it); Home waits for it before its first heavy reads. */
    val introDone = CompletableDeferred<Unit>()

    /** The Spotify sign-in's playlists as last listed; the Spotify screen refreshes it. */
    @Volatile var spotifyPlaylists: List<SpotifyPlaylistInfo> = emptyList()

    val bundles: BundleCache by lazy {
        BundleCache(c.files, c.scope, fetchArtist = { c.music.getArtistPage(it) }, onPage = { page, id -> c.artistAbout.seed(page, id) })
    }
    val queries: QueryCache by lazy {
        QueryCache(c.files, c.scope, searchSongs = { searchOnce.page(it, "songs") })
    }

    /** Turns a mix / radio card into a queue at click time. */
    val sources: PlaybackSources by lazy {
        PlaybackSources(
            bundle = { bundles.get(it) },
            playTracks = { list ->
                c.player.playQueue(list.mapNotNull { TrackJson.decode(it) }, 0)
            },
            toast = { message, error -> c.ui.toast(message, if (error) ToastKind.ERROR else ToastKind.INFO) },
            playAlbum = { c.collections.playAlbum(it) },
            playPlaylist = { c.collections.playPlaylist(it) },
        )
    }

    /** What the listener keeps and searches for, as `Recs.banglaTaste` reads it. */
    private fun signals(): JsonObject {
        val lib = c.library.state.value
        fun tracks(list: List<com.blutheist.music.backend.Track>) = buildJsonArray {
            for (t in list.take(MAX_TRACKS)) add(buildJsonObject { put("title", t.title); put("artist", t.artist); t.album?.let { put("album", it) } })
        }
        return buildJsonObject {
            put("searches", buildJsonArray { c.recents.state.value.searches.forEach { add(JsonPrimitive(it)) } })
            put("playlists", buildJsonArray {
                for (p in lib.playlists) add(buildJsonObject { put("name", p.name); put("tracks", tracks(p.tracks)) })
            })
            put("liked", tracks(lib.liked))
            put("history", tracks(lib.history))
        }
    }

    val region: DiscoveryRegion by lazy { DiscoveryRegion(signals = ::signals, setGlobal = { c.music.setDiscoveryGlobal(it) }) }

    val spotifyArtists: SpotifyArtists by lazy {
        SpotifyArtists(c.files, c.spotify, playlists = { spotifyPlaylists }, isArtistName = { mayLike.isArtistName(it) }, online = { c.online.isOnline() })
    }

    val mayLike: MayLike by lazy {
        MayLike(
            c.files, c.scope, bundles, queries,
            searchArtists = { name ->
                val res = c.music.searchAll(name)
                (res["artists"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            },
            spotifyArtists = { spotifyArtists.read() },
            online = { c.online.isOnline() },
        )
    }

    val starter: Starter by lazy {
        Starter(c.files, c.scope, search = { c.music.searchAll(it, true) }, country = { Market.fromDevice() }, syncRegion = { region.sync() })
    }

    val feed: HomeFeed by lazy {
        HomeFeed(
            c.files, c.scope, bundles, queries, region,
            getHome = { c.music.getHome() },
            getCharts = { c.music.getCharts() },
            getMoods = { c.music.getMoods() },
            coverColored = { url -> c.coverColors.read(url)?.colored },
            resolveArtistMeta = { name -> resolveArtist(name)?.let { it.id to it.thumb } },
            tapsNow = { c.homeEngagement.tapsNow() },
            hiddenNow = { c.homeEngagement.hiddenNow() },
            afterIntro = { introDone.await() },
            bumpHomeReload = { c.ui.bumpHomeReload() },
        )
    }

    /** Loads every cache from disk (off the main thread) and settles the discovery region. */
    @OptIn(FlowPreview::class)
    suspend fun start() {
        c.artistAbout.hydrate(); bundles.hydrate(); queries.hydrate(); mayLike.hydrate(); feed.hydrate(); starter.hydrate()
        region.sync()
        startMayLikeRunner(c)
        // the listener's taste decides the catalogue: look again after their searches or library change
        c.scope.launch {
            combine(c.library.state, c.recents.state) { _, _ -> 0 }.debounce(REGION_DEBOUNCE_MS).collect { region.sync() }
        }
    }

    private companion object { const val MAX_TRACKS = 600; const val REGION_DEBOUNCE_MS = 1_500L }

    /** The artist behind a name (cached in artistMeta): the first artist a search returns. */
    suspend fun resolveArtist(name: String, withName: Boolean = false): com.blutheist.music.data.ArtistMeta? = c.artistMeta.resolve(name, withName) { n ->
        val top = (c.music.searchAll(n)["artists"] as? JsonArray)?.firstOrNull() as? JsonObject
        val id = (top?.get("id") as? JsonPrimitive)?.contentOrNull
        if (id.isNullOrEmpty()) null
        else com.blutheist.music.data.ArtistMeta(
            id = id,
            name = (top["name"] as? JsonPrimitive)?.contentOrNull ?: "",
            thumb = (top["thumb"] as? JsonPrimitive)?.contentOrNull,
        )
    }
}
