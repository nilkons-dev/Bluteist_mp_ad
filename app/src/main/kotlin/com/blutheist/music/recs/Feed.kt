package com.blutheist.music.recs

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.TimeZone

/**
 * Home feed orchestration (src/lib/recs/feed.ts): the waves, cheapest first, each painting as soon as it lands.
 *   0. sections buildable from local data + cached bundles: instant
 *   1. artist identity for the top names (persisted cache, then one search each)
 *   2. artist-page bundles for the top seeds
 *   3. related-artist bundles (fuel for discovery pools) + YouTube's feed as cold-start/filler
 * The section building itself is [Recs.buildHomeSections] (Rust). Network results are cached (12 h artist pages, 1 h feed),
 * so a rebuild from cache takes milliseconds. A manual refresh marks the caches stale (stale-while-revalidate): wave 0 keeps
 * painting the last known shelves, which also stand in when the refetch fails.
 */
@Serializable data class ShelfCache(val shelves: JsonArray, val at: Long)
@Serializable data class MoodCache(val titles: List<String>, val at: Long)
@Serializable data class MarketCacheState(
    val yt: ShelfCache? = null,
    val charts: ShelfCache? = null,
    val moods: MoodCache? = null,
    /** "global" | "regional": which catalogue these were read from; a copy kept by an older version has none and is dropped */
    val mode: String? = null,
)

class HomeFeed(
    files: DataFiles,
    private val scope: CoroutineScope,
    private val bundles: BundleCache,
    private val queries: QueryCache,
    private val region: DiscoveryRegion,
    private val getHome: suspend () -> JsonArray,
    private val getCharts: suspend () -> JsonArray,
    private val getMoods: suspend () -> JsonArray,
    /** `ArtistMetaStore.resolve(name)` → `{id, thumb}` or null */
    private val resolveArtistMeta: suspend (String) -> Pair<String, String?>?,
    /** `useHomeEngagement.taps` faded / hidden songs */
    private val tapsNow: () -> Map<String, Double>,
    private val hiddenNow: () -> Set<String>,
    /** `coverRead(thumb).colored`; null when the cover can't be read */
    private val coverColored: suspend (String) -> Double?,
    /** the launch intro has handed over (afterIntro) */
    private val afterIntro: suspend () -> Unit = {},
    /** bumps `homeReloadNonce` */
    private val bumpHomeReload: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val tzOffsetMin: () -> Int = { TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000 },
) : DocStore<MarketCacheState>(files, scope, "home-market-cache", 0, MarketCacheState.serializer(), MarketCacheState()) {
    companion object {
        const val YT_TTL_MS = 3_600_000L
        const val MOODS_TTL_MS = 24 * 3_600_000L
        /** A cover counts as colourful with real colour over this share of it. */
        const val LEAD_COLOURED = 0.3
    }

    // In-memory copies (seeded from the disk mirror on hydrate).
    private var ytCache: ShelfCache? = null
    private var ytStale = false
    private var chartsCache: ShelfCache? = null
    private var chartsStale = false
    private var moodsCache: MoodCache? = null
    private var cacheMode: String? = null
    private var marketInflight: Deferred<JsonArray?>? = null
    /** Counts manual refreshes; the builder turns it into a fresh draw of the day's rotation. */
    @Volatile private var refreshVariant = 0

    /** Bumped on every market-cache write and on hydrate, so the feed repaints wave 0 with what landed. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    init {
        region.onMode { mode ->
            val m = mode.name.lowercase()
            if (cacheMode != null && cacheMode != m) {
                ytCache = null; chartsCache = null; moodsCache = null; marketInflight = null
                bumpHomeReload()
            }
            cacheMode = m
        }
    }

    fun hydrate() {
        hydrate(MarketCacheState())
        val st = flow.value
        // Shelves kept by an older version were read from the device's own region: never painted.
        val usable = st.mode == "global" || st.mode == "regional"
        val cur = region.mode?.name?.lowercase()
        if (usable && (cur == null || cur == st.mode)) {
            cacheMode = st.mode
            ytCache = st.yt ?: ytCache; chartsCache = st.charts ?: chartsCache; moodsCache = st.moods ?: moodsCache
        }
        version.value += 1
    }

    private fun put(yt: ShelfCache? = null, charts: ShelfCache? = null, moods: MoodCache? = null) = synchronized(lock) {
        // A copy of the other catalogue never mixes with a new one.
        val mode = region.mode?.name?.lowercase() ?: flow.value.mode
        val same = mode == flow.value.mode
        val base = if (same) flow.value else MarketCacheState()
        commit(MarketCacheState(yt ?: base.yt, charts ?: base.charts, moods ?: base.moods, mode))
        version.value += 1
    }

    private fun usable(c: ShelfCache?, stale: Boolean) = c != null && (stale || now() - c.at < YT_TTL_MS)

    private suspend fun loadYtShelves(): JsonArray? {
        region.sync()
        if (usable(ytCache, ytStale)) return ytCache!!.shelves
        try {
            val shelves = getHome()
            if (shelves.isNotEmpty()) {
                ytCache = ShelfCache(shelves, now()); ytStale = false
                put(yt = ytCache)
                return shelves
            }
        } catch (_: Exception) { /* offline: fall back to whatever was kept */ }
        return ytCache?.shelves
    }

    /** YTM Charts for the device market (the session's `gl` resolved from the device, never from the auth method). */
    private suspend fun loadCharts(): JsonArray? {
        region.sync()
        if (usable(chartsCache, chartsStale)) return chartsCache!!.shelves
        try {
            val shelves = getCharts()
            if (shelves.isNotEmpty()) {
                chartsCache = ShelfCache(shelves, now()); chartsStale = false
                put(charts = chartsCache)
                return shelves
            }
        } catch (_: Exception) { /* charts unavailable: the feed composes without them */ }
        return chartsCache?.shelves
    }

    /** Regional charts first, then YouTube's regional home feed. Either half may be missing; both missing → null. */
    private suspend fun loadMarketShelves(): JsonArray? {
        val task = synchronized(lock) {
            marketInflight ?: scope.async {
                try {
                    val (charts, home) = coroutineScope {
                        val c = async { loadCharts() }; val h = async { loadYtShelves() }
                        c.await() to h.await()
                    }
                    if (charts == null && home == null) null else JsonArray((charts ?: JsonArray(emptyList())) + (home ?: JsonArray(emptyList())))
                } finally { synchronized(lock) { marketInflight = null } }
            }.also { marketInflight = it }
        }
        return task.await()
    }

    /** Last-known shelves for the instant wave-0 paint, stale or fresh. */
    private fun cachedMarketShelves(): JsonArray? {
        val charts = chartsCache?.shelves ?: JsonArray(emptyList())
        val home = ytCache?.shelves ?: JsonArray(emptyList())
        if (charts.isEmpty() && home.isEmpty()) return null
        return JsonArray(charts + home)
    }

    /** The provider's per-market moods & genres (Explore): the cold-start Browse chips. Cached a day. */
    private suspend fun loadMoodTitles(): List<String>? {
        region.sync()
        moodsCache?.let { if (now() - it.at < MOODS_TTL_MS) return it.titles }
        try {
            val titles = getMoods().mapNotNull { m ->
                m as? JsonObject ?: return@mapNotNull null
                val browse = (m["browseId"] as? JsonPrimitive)?.contentOrNull ?: ""
                if (browse.contains("moods_and_genres_category")) (m["title"] as? JsonPrimitive)?.contentOrNull else null
            }
            if (titles.size >= 6) {
                moodsCache = MoodCache(titles, now()); put(moods = moodsCache)
                return titles
            }
        } catch (_: Exception) { /* offline: neutral global chips */ }
        return moodsCache?.titles
    }

    /* --------------------------------------------------------------------------- bundle scope */

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.a(k: String) = (this[k] as? JsonArray) ?: JsonArray(emptyList())

    /** The artists Home leans on: the two you're into lately, then your ten long-term favourites. */
    private fun focusArtists(profile: JsonObject): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        for (a in profile.a("lately").take(2) + profile.a("artists").take(10)) {
            a as JsonObject
            if (out.none { it.s("key") == a.s("key") }) out += a
        }
        return out
    }

    private fun collectBundles(profile: JsonObject, ids: List<String>?): JsonArray {
        val seeds = focusArtists(profile).mapNotNull { it.s("artistId")?.takeIf { id -> id.isNotEmpty() } }
        val scopeIds = ids ?: (seeds + seeds.flatMap { id -> bundles.peek(id)?.a("related")?.take(2)?.map { (it as JsonObject).s("id") ?: "" } ?: emptyList() })
        val map = LinkedHashMap<String, JsonObject>()
        for (id in scopeIds) bundles.peek(id)?.let { map[id] = it }
        return JsonArray(map.map { (id, b) -> JsonArray(listOf(JsonPrimitive(id), b)) })
    }

    /** `a.artistId = meta.id; a.thumb = a.thumb ?? meta.thumb` on every profile entry with that key (they share one object in the original). */
    private fun patchIdentity(profile: JsonObject, found: Map<String, Pair<String, String?>>): JsonObject {
        if (found.isEmpty()) return profile
        fun patch(list: JsonArray) = JsonArray(list.map { a ->
            a as JsonObject
            val hit = found[a.s("key")] ?: return@map a
            JsonObject(a + mapOf(
                "artistId" to JsonPrimitive(hit.first),
                "thumb" to (a["thumb"]?.takeIf { it !is JsonNull } ?: hit.second?.let { JsonPrimitive(it) } ?: JsonNull),
            ))
        })
        return JsonObject(profile + mapOf("artists" to patch(profile.a("artists")), "lately" to patch(profile.a("lately"))))
    }

    /** How you use Home, read at build time: the rows you play from (they rise) and your "Not interested" songs. */
    private suspend fun sectionsFor(
        profile: JsonObject, bundlesJson: JsonArray, ytShelves: JsonArray?, market: JsonArray?,
    ): JsonArray {
        val searches = (profile["searches"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList()
        val args = buildJsonObject {
            put("profile", profile)
            put("bundles", bundlesJson)
            put("ytShelves", ytShelves ?: JsonNull)
            put("market", market ?: JsonNull)
            put("taps", buildJsonObject { for ((k, v) in tapsNow()) put(k, v) })
            put("hidden", JsonArray(hiddenNow().map { JsonPrimitive(it) }))
            put("queries", JsonArray(queries.peek(QueryCache.latest(searches)).map { buildJsonObject { put("q", it.q); put("songs", it.songs) } }))
            put("variant", refreshVariant)
            put("now", now())
            put("tzOffsetMin", tzOffsetMin())
        }
        // writing the arguments out, the native build and reading its answer froze the screen on a big library
        return withContext(Dispatchers.Default) { Recs.buildHomeSections(args) }
    }

    private suspend fun orchestrate(initial: JsonObject, apply: (JsonArray) -> Unit) {
        bundles.prune()
        var profile = initial
        val searches = (profile["searches"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList()
        // Home's crate takes the market's playlists whatever the maturity; they load alongside the artist pages.
        val marketLoad = scope.async { loadMarketShelves() }
        val queryLoad = scope.async { queries.load(QueryCache.latest(searches)) }

        // Wave 1: identity. Names the meta cache knows resolve for free.
        val found = HashMap<String, Pair<String, String?>>()
        coroutineScope {
            focusArtists(profile).filter { it.s("artistId").isNullOrEmpty() }.map { a ->
                async {
                    val meta = try { resolveArtistMeta(a.s("name") ?: "") } catch (_: Exception) { null }
                    if (meta != null) synchronized(found) { found[a.s("key") ?: ""] = meta }
                }
            }.awaitAll()
        }
        profile = patchIdentity(profile, found)

        // Wave 2: seed artist pages (top songs / albums / related shelf).
        val seeds = focusArtists(profile).filter { !it.s("artistId").isNullOrEmpty() }
        coroutineScope { seeds.map { a -> async { bundles.get(a.s("artistId")!!) } }.awaitAll() }
        val seedIds = seeds.map { it.s("artistId")!! }
        apply(sectionsFor(profile, collectBundles(profile, seedIds), null, cachedMarketShelves()))

        // Wave 3: related artists' pages feed the discovery pools; YouTube's own feed covers cold start and pads a thin feed.
        val relatedIds = LinkedHashSet<String>()
        for (id in seedIds) bundles.peek(id)?.a("related")?.take(2)?.forEach { relatedIds += (it as JsonObject).s("id") ?: "" }
        coroutineScope { relatedIds.take(10).map { id -> async { bundles.get(id) } }.awaitAll() }
        val all = seedIds + relatedIds
        val bundlesNow = collectBundles(profile, all)
        val feedThin = bundlesNow.size < 2
        val maturity = profile.s("maturity")
        val wantYt = feedThin || maturity == "cold" || maturity == "light"
        val market = marketLoad.await()
        queryLoad.await()
        apply(sectionsFor(profile, collectBundles(profile, all), if (wantYt) market else null, market))
    }

    /** Manual refresh (TopBar button): the market shelves, artist pages and searched songs are fetched again; stale copies still paint meanwhile. */
    fun reload() {
        ytStale = true; chartsStale = true
        bundles.markStale(); queries.markStale()
        refreshVariant += 1
        bumpHomeReload()
    }

    /** The connection came back: whatever Home could not fetch while offline is fetched now (same picks, no new draw). */
    fun refreshAfterReconnect() {
        ytStale = true; chartsStale = true
        bundles.markStale(); queries.markStale()
        bumpHomeReload()
    }

    /** The playlist whose cover tints Home (`useHomeLead`). */
    val lead = kotlinx.coroutines.flow.MutableStateFlow<JsonObject?>(null)

    private suspend fun homeLead(sections: JsonArray): JsonObject? {
        val crate = sections.map { it as JsonObject }.firstOrNull { it.s("layout") == "crate" }
        val picks = crate?.a("playlists")?.map { it as JsonObject }?.filter { !it.s("thumb").isNullOrEmpty() }?.take(8).orEmpty()
        for (p in picks) {
            val colored = coverColored(p.s("thumb")!!)
            if (colored != null && colored >= LEAD_COLOURED) return p
        }
        return picks.firstOrNull()
    }

    /**
     * The body of the Home hook's effect: wave 0 (instant paint from the stores and caches), then the cold-start path (no
     * listening signal) or the personalized waves. [profile] is the Rust taste profile plus `liked`, `recentlyPlayed`, `searches`.
     * The caller cancels the coroutine when the signature or a cache version moves and ignores `apply` calls of a stale run.
     */
    suspend fun run(profile: JsonObject, apply: (JsonArray) -> Unit): Unit = coroutineScope {
        // Each paint picks the lead cover again; the picks are children of this run, so cancelling it drops them.
        paint(profile) { next ->
            apply(next)
            launch { lead.value = homeLead(next) }
        }
    }

    private suspend fun paint(profile: JsonObject, apply: (JsonArray) -> Unit) {
        val maturity = profile.s("maturity")
        apply(sectionsFor(profile, collectBundles(profile, null),
            if (maturity == "cold" || maturity == "light") cachedMarketShelves() else null, cachedMarketShelves()))

        if (profile.a("artists").isEmpty()) {
            // Searches alone already say what to put on Home; the launch intro hands over first.
            afterIntro()
            val searches = (profile["searches"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList()
            scope.async { queries.load(QueryCache.latest(searches)) }
            val shelves = loadMarketShelves()
            loadMoodTitles()
            apply(sectionsFor(profile, collectBundles(profile, null), shelves, shelves))
            return
        }
        delay(250)
        afterIntro()
        orchestrate(profile, apply)
    }
}
