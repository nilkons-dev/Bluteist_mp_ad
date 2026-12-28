package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import com.blutheist.music.backend.Track
import com.blutheist.music.lyrics.LyricsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A store that is one `{ state, version }` document, saved on every change (the original's plain JSON storage adapter). */
abstract class DocStore<S : Any>(
    private val files: DataFiles,
    private val scope: CoroutineScope,
    private val name: String,
    private val version: Int,
    private val ser: KSerializer<S>,
    initial: S,
) {
    protected val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true; explicitNulls = false; isLenient = true }
    protected val flow = MutableStateFlow(initial)
    val state: StateFlow<S> get() = flow
    protected val lock = Any()

    protected open fun decode(stateObj: JsonObject): S = json.decodeFromJsonElement(ser, stateObj)

    fun hydrate(default: S) {
        val st = ((files.read(name) as? JsonObject)?.get("state") as? JsonObject)
        flow.value = if (st == null) default else try { decode(st) } catch (_: Exception) { default }
    }

    protected fun doc(s: S): JsonElement = buildJsonObject { put("state", json.encodeToJsonElement(ser, s)); put("version", version) }

    protected fun commit(next: S) {
        flow.value = next
        val d = doc(next)
        scope.launch { runQuietly { files.write(name, d); StoreWrites.note(name) } }
    }
}

/** Recent search queries (src/stores/recents.ts) — powers the empty search state; also a deletion group of its own. */
@Serializable data class RecentsState(val searches: List<String> = emptyList(), val deletionSync: JsonObject? = null)

class RecentsStore(files: DataFiles, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) :
    DocStore<RecentsState>(files, scope, "recent-searches", 0, RecentsState.serializer(), RecentsState()) {
    companion object { const val MAX = 20 }

    fun hydrate() = hydrate(RecentsState())

    private class Live(override val searches: List<String>) : DeletionSyncs.Live {
        override val liked = emptyList<String>(); override val playlists = emptyList<Pair<String, List<String>>>()
        override val folders = emptyList<String>(); override val followedArtists = emptyList<String>(); override val history = emptyList<String>()
    }

    private fun apply(kind: ChangeKind, query: String) = synchronized(lock) {
        val s = flow.value
        val key = DeletionSyncs.searchKey(query)
        val rest = s.searches.filter { DeletionSyncs.searchKey(it) != key }
        val searches = when (kind) { ChangeKind.CLEAR -> emptyList(); ChangeKind.ADD -> (listOf(query) + rest).take(MAX); else -> rest }
        val meta = DeletionSyncs.record(DeletionSyncs.read(s.deletionSync), Live(searches), listOf(DeletionChange(kind, DeletionGroup.SEARCHES, query)), now())
        commit(RecentsState(searches, meta.toJson()))
    }

    fun pushSearch(q: String) { val t = q.trim(); if (t.isNotEmpty()) apply(ChangeKind.ADD, t) }
    fun removeSearch(q: String) { val t = q.trim(); if (t.isNotEmpty()) apply(ChangeKind.DELETE, t) }
    fun clearSearches() = apply(ChangeKind.CLEAR, "")
}

/** Skip tallies per artist (src/stores/listening.ts, saved as `listening-signals`). */
@Serializable data class SkipEntry(val count: Int, val updatedAt: Long)
@Serializable data class ListeningState(val skips: Map<String, SkipEntry> = emptyMap(), val version: Int = 0)

class ListeningStore(files: DataFiles, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) :
    DocStore<ListeningState>(files, scope, "listening-signals", 0, ListeningState.serializer(), ListeningState()) {
    companion object { const val MAX_ARTISTS = 300 }

    fun hydrate() = hydrate(ListeningState())

    fun recordSkip(track: Track) = synchronized(lock) {
        if (track.artist.isEmpty() || track.artist.trim().lowercase() == "unknown artist") return@synchronized
        val key = artistKeyOf(track.artist)
        val skips = LinkedHashMap(flow.value.skips)
        val cur = skips[key] ?: SkipEntry(0, 0)
        skips[key] = SkipEntry(cur.count + 1, now())
        // Bounded: drop the stillest entries first.
        if (skips.size > MAX_ARTISTS) {
            skips.keys.sortedBy { skips[it]!!.updatedAt }.take(skips.size - MAX_ARTISTS).forEach { skips.remove(it) }
        }
        commit(ListeningState(skips, flow.value.version + 1))
    }

    fun skipCount(artist: String): Int = flow.value.skips[artistKeyOf(artist)]?.count ?: 0
}

/** What became of each song you started (src/stores/journal.ts, `listen-journal`): last 600 listens within 60 days, never synced. */
@Serializable data class JournalState(val entries: List<JournalEntry> = emptyList())

class JournalStore(files: DataFiles, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) :
    DocStore<JournalState>(files, scope, "listen-journal", 0, JournalState.serializer(), JournalState()) {
    companion object { const val MAX_ENTRIES = 600; const val KEEP_MS = 60 * DAY_MS }

    /** Bumped on every recorded listen — a cheap change signal (not persisted). */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    override fun decode(stateObj: JsonObject): JournalState {
        // One undecodable entry must not lose the journal.
        val arr = stateObj["entries"] as? kotlinx.serialization.json.JsonArray ?: return JournalState()
        return JournalState(arr.mapNotNull { runCatching { json.decodeFromJsonElement(JournalEntry.serializer(), it) }.getOrNull() })
    }

    fun hydrate() = hydrate(JournalState())

    /** Just what replaying needs: no lyrics, palettes or artist photos in the journal. */
    private fun trimmed(t: Track) = Track(
        id = t.id, title = t.title, artist = t.artist, duration = t.duration, thumb = t.thumb,
        artistId = t.artistId?.takeIf { it.isNotEmpty() }, album = t.album?.takeIf { it.isNotEmpty() }, albumId = t.albumId?.takeIf { it.isNotEmpty() },
        explicit = if (t.explicit == true) true else null, localPath = t.localPath?.takeIf { it.isNotEmpty() },
    )

    fun record(track: Track, heardSec: Double, at: Long = now()) = synchronized(lock) {
        if (track.id.isEmpty() || track.episode == true) return@synchronized
        val out = outcomeOf(heardSec, track.duration.toDouble()) ?: return@synchronized
        val kept = flow.value.entries.filter { at - it.at < KEEP_MS }
        commit(JournalState((kept + JournalEntry(trimmed(track), at, jsRound(heardSec).toInt(), out)).takeLast(MAX_ENTRIES)))
        _version.value = _version.value + 1
    }
}

/** Artist identity cache — name → { id, photo } (src/stores/artistMeta.ts, `artist-meta-cache`), bounded to 400, fresh for 30 days. */
@Serializable data class ArtistMeta(val id: String, val name: String? = null, val thumb: String? = null, val resolvedAt: Long = 0)
@Serializable data class ArtistMetaState(val byName: Map<String, ArtistMeta> = emptyMap())

class ArtistMetaStore(files: DataFiles, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) :
    DocStore<ArtistMetaState>(files, scope, "artist-meta-cache", 0, ArtistMetaState.serializer(), ArtistMetaState()) {
    companion object { const val MAX_ENTRIES = 400; const val FRESH_MS = 30 * DAY_MS }

    fun hydrate() = hydrate(ArtistMetaState())

    fun put(nameKey: String, meta: ArtistMeta) = synchronized(lock) {
        val byName = LinkedHashMap(flow.value.byName)
        byName[nameKey] = meta
        if (byName.size > MAX_ENTRIES) byName.keys.sortedBy { byName[it]!!.resolvedAt }.take(byName.size - MAX_ENTRIES).forEach { byName.remove(it) }
        commit(ArtistMetaState(byName))
    }

    /** Cached artist photo/id for a name, or null — never throws. */
    fun peek(name: String): ArtistMeta? = flow.value.byName[name.trim().lowercase()]

    /**
     * Resolve an artist name to its YouTube identity: the cache first, then one [search] for the top artist. Failures stay
     * null and are retried on a later run. [withName] searches again for an entry cached before the name was kept.
     */
    suspend fun resolve(name: String, withName: Boolean = false, search: suspend (String) -> ArtistMeta?): ArtistMeta? {
        val key = name.trim().lowercase()
        if (key.isEmpty() || key == "unknown artist") return null
        val cached = flow.value.byName[key]
        if (cached != null && now() - cached.resolvedAt < FRESH_MS && (!withName || cached.name != null)) return cached
        return try {
            val found = search(name) ?: return null
            if (found.id.isEmpty()) return null
            val meta = found.copy(resolvedAt = now())
            put(key, meta)
            meta
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
    }
}

/** How you use Home (src/stores/homeEngagement.ts, `home-engagement`): row taps fade with a 10-day half-life; "Not interested" marks. */
@Serializable
data class HomeEngagementState(
    val taps: Map<String, Faded> = emptyMap(),
    val hiddenTracks: Map<String, Long> = emptyMap(),
    val hiddenArtists: Map<String, Faded> = emptyMap(),
)

class HomeEngagementStore(files: DataFiles, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) :
    DocStore<HomeEngagementState>(files, scope, "home-engagement", 0, HomeEngagementState.serializer(), HomeEngagementState()) {
    companion object {
        const val TAP_HALF_LIFE = 10 * DAY_MS
        const val HIDE_FOR_MS = 180 * DAY_MS
        const val MAX_HIDDEN = 500
    }

    /** Bumped on every hide — Home rebuilds at once; taps wait for the next visit (not persisted). */
    private val _hiddenVersion = MutableStateFlow(0)
    val hiddenVersion: StateFlow<Int> = _hiddenVersion

    fun hydrate() = hydrate(HomeEngagementState())

    fun tap(kind: String) = synchronized(lock) {
        if (kind.isEmpty()) return@synchronized
        val t = now()
        val s = flow.value
        commit(s.copy(taps = s.taps + (kind to Faded(fadedCount(s.taps[kind], t, TAP_HALF_LIFE.toDouble()) + 1, t))))
    }

    fun hide(track: Track) = synchronized(lock) {
        val t = now()
        val s = flow.value
        val hiddenTracks = LinkedHashMap<String, Long>()
        hiddenTracks[track.id] = t
        // Newest first; expired marks and the overflow drop off.
        for ((id, at) in s.hiddenTracks.entries.sortedByDescending { it.value }) {
            if (id != track.id && t - at < HIDE_FOR_MS && hiddenTracks.size < MAX_HIDDEN) hiddenTracks[id] = at
        }
        val key = artistKeyOf(track.artist)
        val hiddenArtists = LinkedHashMap(s.hiddenArtists)
        if (key.isNotEmpty()) hiddenArtists[key] = Faded(fadedCount(hiddenArtists[key], t, 30.0 * DAY_MS) + 1, t)
        commit(HomeEngagementState(s.taps, hiddenTracks, hiddenArtists))
        _hiddenVersion.value = _hiddenVersion.value + 1
    }

    /** Taps per row kind as of [at]. */
    fun tapsNow(at: Long = now()): Map<String, Double> = flow.value.taps.mapValues { fadedCount(it.value, at, TAP_HALF_LIFE.toDouble()) }

    /** The "Not interested" songs still in force. */
    fun hiddenNow(at: Long = now()): Set<String> = flow.value.hiddenTracks.filter { at - it.value < HIDE_FOR_MS }.keys
}

/** Per-song lyric timing the listener set by hand (`useLyricsNudge`, saved as `lyrics-nudges`). Kept on this device only. */
@Serializable data class LyricsNudgeState(val nudges: Map<String, Double> = emptyMap())

class LyricsNudgeStore(files: DataFiles, scope: CoroutineScope) :
    DocStore<LyricsNudgeState>(files, scope, "lyrics-nudges", 0, LyricsNudgeState.serializer(), LyricsNudgeState()) {
    fun hydrate() = hydrate(LyricsNudgeState())

    fun nudge(id: String, delta: Double) = synchronized(lock) { commit(LyricsNudgeState(LyricsText.nextNudges(flow.value.nudges, id, delta))) }
    fun resetNudge(id: String) = synchronized(lock) { nudge(id, -(flow.value.nudges[id] ?: 0.0)) }

    /** `useLyricsOffset`: seconds to subtract from the playback position (this song's nudge plus this device's setting). */
    fun offset(id: String?, deviceSeconds: Double): Double = (flow.value.nudges[id ?: ""] ?: 0.0) + deviceSeconds
}
