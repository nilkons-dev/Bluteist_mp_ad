package com.blutheist.music.recs

import com.blutheist.music.backend.JsText
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DocStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * "You may like" (src/lib/recs/mayLike.ts): rows of songs picked for the listener from the artists' neighbourhoods.
 * The taste logic (seeds, neighbours, weaving) runs in Rust ([Recs]); this class holds the network/cache orchestration:
 * artist pages kept light (12 h), artist ids by name, the Spotify library, the build, and the engine that decides when to
 * rebuild (a new search is answered at once, a play waits two minutes, nothing is built offline).
 *
 * Rows are JSON `{id, title, tracks}`. [MayLikeState.saved] is the finished set (replaced whole, never half-built).
 */
@Serializable data class Lite(val id: String, val name: String, val songs: JsonArray, val related: JsonArray, val at: Long)
@Serializable data class SavedRows(val at: Long, val sig: String, val searchSig: String, val rows: JsonArray)
@Serializable data class SpCache(val at: Long, val artists: List<List<String>>)
@Serializable data class MayLikeState(
    val saved: SavedRows? = null,
    val lite: Map<String, Lite> = emptyMap(),
    val ids: Map<String, String> = emptyMap(),
    val sp: SpCache? = null,
)

/** What a build needs (the taste profile is the Rust output plus `liked` and `recentlyPlayed`). */
class MayLikeInput(
    val profile: JsonObject,
    /** each playlist's tracks */
    val playlists: List<JsonArray>,
    /** the latest searches, newest first (already `QueryCache.latest`) */
    val searches: List<String>,
    val avoid: Set<String>,
    val hidden: Set<String>,
)

class MayLike(
    files: DataFiles,
    private val scope: CoroutineScope,
    private val bundles: BundleCache,
    private val queries: QueryCache,
    /** `searchAll(name).artists` */
    private val searchArtists: suspend (String) -> List<JsonObject>,
    /** Spotify library artists `[key, name, n]` (empty while Spotify is not linked) */
    private val spotifyArtists: suspend () -> List<Triple<String, String, Int>> = { emptyList() },
    private val online: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) : DocStore<MayLikeState>(files, scope, "may-like", 0, MayLikeState.serializer(), MayLikeState()) {
    companion object {
        const val ARTIST_ROWS = 5
        const val MOOD_ROWS = 2
        const val PER_ROW = 14
        const val PER_ARTIST_IN_ROW = 2
        const val REFRESH_MS = 6 * 3_600_000L
        const val LITE_TTL_MS = 12 * 3_600_000L
        const val LITE_MAX = 64

        fun keyOf(name: String): String = JsText.trim(name).lowercase()
        /** A search as the search cache keys it: lower case, one space between words. */
        fun qKey(q: String): String = QueryCache.keyOf(q)
    }

    fun hydrate() = hydrate(MayLikeState())

    /** The rows for the listener: the phone's copy at once, replaced as a whole when a rebuild finishes. */
    val rows get() = flow.value.saved?.rows ?: JsonArray(emptyList())

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.a(k: String) = (this[k] as? JsonArray) ?: JsonArray(emptyList())

    /* ---------------------------------------------------------- the artists' pages, kept light */

    private fun keepLite(l: Lite) = synchronized(lock) {
        val map = LinkedHashMap(flow.value.lite)
        map[l.id] = l
        if (map.size > LITE_MAX) map.values.sortedBy { it.at }.take(map.size - LITE_MAX).forEach { map.remove(it.id) }
        commit(flow.value.copy(lite = map))
    }

    private suspend fun artistLite(id: String): Lite? {
        val hit = flow.value.lite[id]
        if (hit != null && now() - hit.at < LITE_TTL_MS) return hit
        val peek = bundles.peek(id)
        val fresh = peek != null && now() - ((peek["fetchedAt"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0L) < LITE_TTL_MS
        val bundle = if (fresh) peek else (try { bundles.get(id) } catch (_: Exception) { peek })
        if (bundle == null) return hit
        val lite = Lite(
            id, bundle.s("name") ?: "",
            JsonArray(bundle.a("topSongs").filter { Recs.usableSong(it) }.take(8)),
            JsonArray(bundle.a("related").take(14).map { r -> buildJsonObject { put("id", (r as JsonObject).s("id") ?: ""); put("name", r.s("name") ?: "") } }),
            now(),
        )
        keepLite(lite)
        return lite
    }

    /** An artist's YouTube Music page id from a name (searched once, then remembered). */
    private suspend fun artistIdFor(name: String): String? {
        val k = keyOf(name)
        flow.value.ids[k]?.takeIf { it.isNotEmpty() }?.let { return it }
        return try {
            val artists = searchArtists(name)
            val hit = artists.firstOrNull { keyOf(it.s("name") ?: "") == k }
                ?: artists.firstOrNull { val n = keyOf(it.s("name") ?: ""); n.contains(k) || k.contains(n) }
                ?: return null
            val id = hit.s("id") ?: return null
            synchronized(lock) { commit(flow.value.copy(ids = flow.value.ids + (k to id))) }
            id
        } catch (_: Exception) { null }
    }

    private suspend fun <T, R> pool(items: List<T>, limit: Int, alive: () -> Boolean, fn: suspend (T) -> R): List<R?> {
        val gate = Semaphore(limit)
        return items.map { item ->
            scope.async {
                gate.withPermit {
                    if (!alive()) null else try { fn(item) } catch (_: Exception) { null }
                }
            }
        }.awaitAll()
    }

    /* ---------------------------------------------------------------------------- the build */

    private fun idsOf(a: JsonArray) = a.mapNotNull { (it as? JsonObject)?.s("id") }
    private fun strArr(c: Collection<String>) = JsonArray(c.map { JsonPrimitive(it) })
    private fun row(id: String, title: String, tracks: JsonArray) = buildJsonObject { put("id", id); put("title", title); put("tracks", tracks) }

    suspend fun build(input: MayLikeInput, alive: () -> Boolean): List<JsonObject> {
        val profile = input.profile
        // What the latest searches found, and the Spotify library, are read at the same time. A Spotify library that is slow to
        // answer is not waited for past 2.5 s (it is kept for the next build).
        val sp = scope.async { try { spotifyArtists() } catch (_: Exception) { emptyList() } }
        val loading = scope.async { try { queries.load(input.searches) } catch (_: Exception) { } }
        loading.await()
        val spList = withTimeoutOrNull(2500) { sp.await() } ?: emptyList()
        if (!alive()) return emptyList()
        val searched = queries.peek(input.searches)
        val searchedJson = JsonArray(searched.map { buildJsonObject { put("q", it.q); put("songs", it.songs) } })
        val seeds = Recs.collectSeeds(buildJsonObject {
            put("artists", JsonArray(profile.a("artists").map { a ->
                a as JsonObject
                buildJsonObject {
                    put("key", a.s("key") ?: ""); put("name", a.s("name") ?: "")
                    put("artistId", a.s("artistId")?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("score", (a["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0); put("lately", (a["lately"] as? JsonPrimitive)?.doubleOrNull ?: 0.0)
                    put("skips", (a["skips"] as? JsonPrimitive)?.doubleOrNull ?: 0.0)
                }
            }))
            put("searches", searchedJson)
            put("playlists", JsonArray(input.playlists))
            put("liked", profile.a("liked"))
            put("spotify", JsonArray(spList.map { (k, n, c) -> buildJsonObject { put("key", k); put("name", n); put("n", c) } }))
            put("avoid", strArr(input.avoid))
        })
        val moods = Recs.moodSearches(searchedJson).take(MOOD_ROWS).map { searchedJson[it] as JsonObject }
        if (!alive() || (seeds.isEmpty() && moods.isEmpty())) return emptyList()

        // Songs that may not come back: played, liked, hidden, and the ones a search just showed.
        val blocked = HashSet<String>()
        profile.a("playedTrackIds").forEach { (it as? JsonPrimitive)?.contentOrNull?.let(blocked::add) }
        blocked += idsOf(profile.a("liked")); blocked += idsOf(profile.a("recentlyPlayed")); blocked += input.hidden
        for (s in searched) blocked += idsOf(JsonArray(s.songs.take(10)))
        val used = LinkedHashSet<String>()
        val artistCount = HashMap<String, Int>()
        fun count(tracks: JsonArray) {
            for (t in tracks) {
                t as JsonObject
                used += t.s("id") ?: ""
                val a = keyOf(Recs.leadArtist(t.s("artist") ?: ""))
                artistCount[a] = (artistCount[a] ?: 0) + 1
            }
        }
        fun weave(lists: List<JsonArray>, own: JsonArray?, perArtist: Int): JsonArray = Recs.weaveRow(buildJsonObject {
            put("lists", JsonArray(lists)); if (own != null) put("own", own)
            put("size", PER_ROW); put("perArtist", perArtist)
            put("used", strArr(used)); put("blocked", strArr(blocked))
            put("artistCount", buildJsonObject { for ((k, v) in artistCount) put(k, v) })
        })

        // Every artist the listener already has is "taste": the neighbours are what is new to them.
        val taste = LinkedHashSet<String>()
        profile.a("artists").forEach { taste += (it as JsonObject).s("key") ?: "" }
        seeds.forEach { taste += (it as JsonObject).s("key") ?: "" }

        // The artists to follow: their pages (songs and neighbours), several at a time.
        val lead = seeds.take(ARTIST_ROWS + 4).map { it as JsonObject }
        val pages = pool(lead, 6, alive) { seed ->
            val id = seed.s("id")?.takeIf { it.isNotEmpty() } ?: artistIdFor(seed.s("name") ?: "")
            if (id != null) artistLite(id) else null
        }
        if (!alive()) return emptyList()
        val followed = lead.indices.mapNotNull { i -> pages[i]?.let { lead[i] to it } }

        val nb = Recs.consensusNeighbours(
            JsonArray(followed.map { (seed, page) -> buildJsonObject { put("seed", seed); put("neighbours", page.related) } }),
            strArr(taste), strArr(input.avoid),
        )
        val nbScore = nb.associate { keyOf((it as JsonObject).s("name") ?: "") to ((it["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) }

        // Which neighbours every row will need, worked out first, so all of their pages are fetched in one go.
        class Plan(val seed: JsonObject, val page: Lite, val candidates: List<JsonObject>)
        val plans = followed.take(ARTIST_ROWS).map { (seed, page) ->
            val cands = page.related.map { it as JsonObject }
                .filter { n -> val k = keyOf(n.s("name") ?: ""); k !in taste && k !in input.avoid && Recs.leadArtist(n.s("name") ?: "").isNotEmpty() && isArtistName(n.s("name") ?: "") }
                .sortedByDescending { nbScore[keyOf(it.s("name") ?: "")] ?: 0.0 }
                .take(5)
            Plan(seed, page, cands)
        }
        val sharedCandidates = nb.map { it as JsonObject }.filter { ((it["votes"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) >= 2 }.take(10)
        val need = LinkedHashMap<String, JsonObject>()
        for (p in plans) for (n in p.candidates) need[n.s("id") ?: ""] = n
        for (n in sharedCandidates) need[n.s("id") ?: ""] = n
        val ids = need.keys.toList()
        val fetched = pool(ids, 6, alive) { artistLite(it) }
        if (!alive()) return emptyList()
        val pageOf = HashMap<String, Lite>()
        ids.forEachIndexed { i, id -> fetched[i]?.let { pageOf[id] = it } }

        // The rows, made in order from what was fetched.
        val artistRows = ArrayList<JsonObject>()
        val usedNeighbours = HashSet<String>()
        for (p in plans) {
            val neighbourPages = p.candidates.mapNotNull { pageOf[it.s("id") ?: ""] }
            val own = JsonArray(p.page.songs.filter { (it as JsonObject).s("id") !in blocked }.take(4))
            val tracks = weave(neighbourPages.map { JsonArray(it.songs.take(6)) }, own, PER_ARTIST_IN_ROW)
            if (tracks.size < 6) continue
            count(tracks)
            neighbourPages.forEach { usedNeighbours += keyOf(it.name) }
            artistRows += row("ml-${p.seed.s("key")}", "More like ${p.seed.s("name")}", tracks)
        }

        // The artists several of the listener's favourites share, that no row above used.
        var sharedRow: JsonObject? = null
        val sharedPages = sharedCandidates.filter { keyOf(it.s("name") ?: "") !in usedNeighbours }.take(6).mapNotNull { pageOf[it.s("id") ?: ""] }
        if (sharedPages.size >= 3) {
            val tracks = weave(sharedPages.map { JsonArray(it.songs.take(6)) }, null, PER_ARTIST_IN_ROW)
            if (tracks.size >= 6) { count(tracks); sharedRow = row("ml-shared", "Artists your favourites share", tracks) }
        }

        // A search for a kind of music: the songs it found beyond the ones already shown.
        val moodRows = ArrayList<JsonObject>()
        for (m in moods) {
            val tracks = weave(listOf(JsonArray(m.a("songs").drop(10))), null, PER_ARTIST_IN_ROW)
            if (tracks.size < 6) continue
            count(tracks)
            moodRows += row("ml-q-${qKey(m.s("q") ?: "")}", "More ${m.s("q")}", tracks)
        }

        // The newest search leads when it is a mood.
        val newest = input.searches.firstOrNull()?.let { qKey(it) } ?: ""
        val first = moodRows.firstOrNull { it.s("id") == "ml-q-$newest" }
        val rows = ArrayList<JsonObject>()
        if (first != null) rows += first
        rows += artistRows.take(2)
        if (sharedRow != null) rows += sharedRow
        rows += artistRows.drop(2)
        rows += moodRows.filter { it !== first }

        // A search must always be answered: when the neighbours gave too little, the search's own songs make a row.
        if (rows.size < 2) {
            for (s in searched.take(2)) {
                if (rows.any { it.s("id") == "ml-q-${qKey(s.q)}" }) continue
                val tracks = weave(listOf(JsonArray(s.songs.drop(10))), null, 3)
                if (tracks.size < 4) continue
                count(tracks)
                rows += row("ml-q-${qKey(s.q)}", "More like ${s.q}", tracks)
            }
        }
        return rows
    }

    internal fun isArtistName(name: String): Boolean {
        val k = keyOf(name)
        return k !in setOf("", "unknown artist", "various artists", "various", "unknown", "<unknown>", "youtube", "topic") && k.length >= 2
    }

    /* ----------------------------------------------------------------------------- the engine */

    private var buildToken = 0
    private var running: Pair<Int, String>? = null
    private var timer: Job? = null

    /**
     * Called whenever what the rows follow may have moved (the profile, searches, playlists, Spotify, hidden marks, a manual
     * refresh). [sig]/[searchSig] are the same signatures the original computed (leading artists, newest searches, counts).
     * [makeInput] builds the [MayLikeInput] at build time (state is read then, not now). [onRows] is called with the finished set.
     */
    fun update(
        signal: Boolean, sig: String, searchSig: String, hasSearches: Boolean, forced: Boolean,
        makeInput: () -> MayLikeInput, onRows: (JsonArray) -> Unit,
        /** the current build has ended: what the rows follow may have moved meanwhile */
        onSettled: () -> Unit = {},
    ) {
        timer?.cancel()
        val saved = flow.value.saved
        if (!signal) {
            // Nothing to follow (a new install, or data that was reset): no rows, and none left over from before.
            if (saved != null) synchronized(lock) { commit(flow.value.copy(saved = null)) }
            buildToken++; running = null
            onRows(JsonArray(emptyList()))
            return
        }
        val age = if (saved != null) now() - saved.at else Long.MAX_VALUE
        val moved = saved?.sig != sig
        val searchMoved = saved?.searchSig != searchSig
        // A new search is answered at once; a change made by playing waits until the rows are two minutes old.
        val fresh = saved != null && saved.rows.size >= 2 && age < REFRESH_MS && (!moved || (!searchMoved && age < 120_000))
        if (fresh && !forced) return
        if (!online()) return
        if (running?.second == searchSig && !forced) return // a build already following these searches is left to finish
        val token = ++buildToken
        val kept = saved?.rows?.size ?: 0
        timer = scope.launch {
            delay(if (searchMoved && hasSearches) 120 else 2500)
            if (token != buildToken) return@launch
            running = token to searchSig
            // a job of its own: a later call cancels only a build still waiting to start, never one under way
            scope.launch {
            try {
                val done = build(makeInput()) { token == buildToken }
                if (token == buildToken && done.size >= (if (kept > 0) 2 else 1)) {
                    val arr = JsonArray(done)
                    synchronized(lock) { commit(flow.value.copy(saved = SavedRows(now(), sig, searchSig, arr))) }
                    onRows(arr)
                }
            } catch (_: Exception) {
            } finally {
                if (running?.first == token) running = null
                if (token == buildToken) onSettled()
            }
            }
        }
    }

    @Suppress("unused") private val unusedElement: JsonElement? = null
}
