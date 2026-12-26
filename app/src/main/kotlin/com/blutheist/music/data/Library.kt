package com.blutheist.music.data

import com.blutheist.music.backend.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.floor

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<Track> = emptyList(),
    val createdAt: Long = 0,
    /** pinned playlists sort first */
    val pinned: Boolean? = null,
    /** library folder this playlist lives in, when filed */
    val folderId: String? = null,
    /** set when imported from an artist drop — clicking opens the artist page, the artist's photo stands in as cover */
    val artistId: String? = null,
    val artistThumb: String? = null,
    /** when the listener last put the songs in their own order — the newest order wins a two-device merge */
    val orderedAt: Long? = null,
    /** a picture the listener chose (a small square JPEG data URL); wins over the songs' covers */
    val cover: String? = null,
)

/** An artist the user dropped into their library — a follow, not a playlist. */
@Serializable data class FollowedArtist(val id: String, val name: String, val thumb: String? = null, val followedAt: Long = 0)

/** A user-created library folder that groups playlists. */
@Serializable data class LibraryFolder(val id: String, val name: String, val createdAt: Long = 0)

@Serializable enum class DownloadStatus {
    @kotlinx.serialization.SerialName("queued") QUEUED, @kotlinx.serialization.SerialName("downloading") DOWNLOADING,
    @kotlinx.serialization.SerialName("done") DONE, @kotlinx.serialization.SerialName("failed") FAILED
}

@Serializable
data class DownloadItem(
    val track: Track,
    val path: String? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    /** 0..1, only meaningful while downloading */
    val progress: Double = 0.0,
    val downloaded: Long = 0,
    val total: Long = 0,
)

/** Pinnable library shortcuts. */
enum class PinnedSingleKey(val key: String, val default: Boolean) {
    LIKED("liked", true), SPOTIFY("spotify", true), REPLAY("replay", true), DOWNLOADS("downloads", false), LOCAL("local", false)
}

/** Pins as stored. `v2` marks a set written since Spotify and Replay became pinnable; an older set only counts its unpins. */
@Serializable
data class PinnedSingles(
    val liked: Boolean? = null, val spotify: Boolean? = null, val replay: Boolean? = null,
    val downloads: Boolean? = null, val local: Boolean? = null, val v2: Boolean? = null,
) {
    fun get(k: PinnedSingleKey): Boolean? = when (k) {
        PinnedSingleKey.LIKED -> liked; PinnedSingleKey.SPOTIFY -> spotify; PinnedSingleKey.REPLAY -> replay
        PinnedSingleKey.DOWNLOADS -> downloads; PinnedSingleKey.LOCAL -> local
    }

    fun with(k: PinnedSingleKey, v: Boolean): PinnedSingles = when (k) {
        PinnedSingleKey.LIKED -> copy(liked = v); PinnedSingleKey.SPOTIFY -> copy(spotify = v); PinnedSingleKey.REPLAY -> copy(replay = v)
        PinnedSingleKey.DOWNLOADS -> copy(downloads = v); PinnedSingleKey.LOCAL -> copy(local = v)
    }
}

fun isPinned(pins: PinnedSingles?, key: PinnedSingleKey): Boolean {
    if (pins?.v2 == true) return pins.get(key) ?: key.default
    return if (pins?.get(key) == false) false else key.default
}

private val PIN_DEFAULTS = PinnedSingles(true, true, true, false, false, true)

@Serializable
data class LibraryState(
    val liked: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val folders: List<LibraryFolder> = emptyList(),
    val followedArtists: List<FollowedArtist> = emptyList(),
    val history: List<Track> = emptyList(),
    val downloads: Map<String, DownloadItem> = emptyMap(),
    val pinnedSingles: PinnedSingles = PIN_DEFAULTS,
    /** the order of Your Library's movable rows, as last dragged ([] = default) */
    val libraryOrder: List<String> = emptyList(),
    /** deletion/version metadata replicated with the library, kept in the original's JSON shape */
    val deletionSync: JsonObject? = null,
)

/** The library as deletion keys see it. */
private class LiveOf(s: LibraryState, searches: List<String>) : DeletionSyncs.Live {
    override val liked = s.liked.map { it.id }
    override val playlists = s.playlists.map { p -> p.id to p.tracks.map { it.id } }
    override val folders = s.folders.map { it.id }
    override val followedArtists = s.followedArtists.map { it.id }
    override val history = s.history.map { it.id }
    override val searches = searches
}

/** Reads a stored Track tolerantly (a fractional duration is rounded like the original's number), or null when unusable. */
object TrackJson {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; isLenient = true }

    fun decode(el: JsonElement?): Track? {
        val o = el as? JsonObject ?: return null
        var fixed = o
        (o["duration"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.let { d ->
            val r = if (d.isFinite() && d > 0) floor(d + 0.5).toInt() else 0
            if (d != r.toDouble()) fixed = JsonObject(o + ("duration" to JsonPrimitive(r)))
        }
        return try { json.decodeFromJsonElement(Track.serializer(), fixed).takeIf { it.id.isNotEmpty() } } catch (_: Exception) { null }
    }
}

/**
 * Library state (src/stores/library.ts): liked tracks, playlists, folders, followed artists, history and the download
 * registry. Every user mutation records its membership change in `deletionSync` in the same state update, so the metadata
 * and the data always persist together. Hydration is synchronous here (the file is read before the UI starts), so the
 * original's "replay actions buffered while hydrating" step has nothing to replay.
 */
class LibraryStore(
    private val files: DataFiles,
    private val writer: CoalescedWriter,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: () -> String = { Integer.toString((Math.random() * 2176782336.0).toInt() + 60466176, 36).takeLast(6) },
    /** Recent searches are a deletion group too; the store that owns them supplies the current list. */
    private val searches: () -> List<String> = { emptyList() },
) {
    companion object {
        const val NAME = "library"
        const val VERSION = 1
        const val HISTORY_MAX = 200
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true; explicitNulls = false; isLenient = true }

        fun decode(stored: JsonElement?): LibraryState {
            val st = ((stored as? JsonObject)?.get("state") as? JsonObject) ?: return LibraryState()
            fun tracks(k: String) = (st[k] as? JsonArray)?.mapNotNull { TrackJson.decode(it) } ?: emptyList()
            fun <T> list(k: String, ser: kotlinx.serialization.KSerializer<T>) =
                (st[k] as? JsonArray)?.mapNotNull { try { json.decodeFromJsonElement(ser, it) } catch (_: Exception) { null } } ?: emptyList()
            val playlists = (st["playlists"] as? JsonArray)?.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                try {
                    val p = json.decodeFromJsonElement(Playlist.serializer(), JsonObject(o - "tracks"))
                    p.copy(tracks = (o["tracks"] as? JsonArray)?.mapNotNull { TrackJson.decode(it) } ?: emptyList())
                } catch (_: Exception) { null }
            } ?: emptyList()
            val downloads = LinkedHashMap<String, DownloadItem>()
            (st["downloads"] as? JsonObject)?.forEach { (id, v) ->
                val o = v as? JsonObject ?: return@forEach
                val tr = TrackJson.decode(o["track"]) ?: return@forEach
                runCatching { json.decodeFromJsonElement(DownloadItem.serializer(), JsonObject(o + ("track" to json.encodeToJsonElement(Track.serializer(), tr)))) }.getOrNull()?.let { downloads[id] = it }
            }
            // migrate: a missing pin set (or version 0) gets the defaults
            val pins = (st["pinnedSingles"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement(PinnedSingles.serializer(), it) }.getOrNull() } ?: PIN_DEFAULTS
            return LibraryState(
                liked = tracks("liked"), playlists = playlists, folders = list("folders", LibraryFolder.serializer()),
                followedArtists = list("followedArtists", FollowedArtist.serializer()), history = tracks("history"),
                downloads = downloads, pinnedSingles = pins,
                libraryOrder = (st["libraryOrder"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList(),
                deletionSync = st["deletionSync"] as? JsonObject,
            )
        }

        fun encode(s: LibraryState): JsonElement = buildJsonObject {
            put("state", json.encodeToJsonElement(LibraryState.serializer(), s))
            put("version", VERSION)
        }
    }

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state
    private val lock = Any()

    fun hydrate() {
        val stored = files.read(NAME)
        writer.seed(NAME, stored)
        _state.value = decode(stored)
    }

    private fun persist() = writer.touch(NAME) { encode(_state.value) }

    private fun uid() = "pl_${java.lang.Long.toString(now(), 36)}_${random()}"

    /** Apply [next] and record [changes] in the same update. */
    private fun commit(next: LibraryState, changes: List<DeletionChange>) {
        val meta = DeletionSyncs.read(_state.value.deletionSync)
        val rec = DeletionSyncs.record(meta, LiveOf(next, searches()), changes, now())
        _state.value = next.copy(deletionSync = rec.toJson())
        persist()
    }

    private fun quiet(next: LibraryState) { _state.value = next; persist() }

    fun isLiked(id: String) = _state.value.liked.any { it.id == id }

    fun toggleLike(track: Track) = synchronized(lock) {
        val s = _state.value
        if (s.liked.any { it.id == track.id }) commit(s.copy(liked = s.liked.filter { it.id != track.id }), listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.LIKED, track.id)))
        else commit(s.copy(liked = listOf(track) + s.liked), listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.LIKED, track.id)))
    }

    fun togglePinSingle(key: PinnedSingleKey) = synchronized(lock) {
        val s = _state.value
        var pins = PinnedSingles(v2 = true)
        for (k in PinnedSingleKey.entries) pins = pins.with(k, isPinned(s.pinnedSingles, k))
        pins = pins.with(key, !isPinned(s.pinnedSingles, key))
        quiet(s.copy(pinnedSingles = pins))
    }

    fun setLibraryOrder(keys: List<String>) = synchronized(lock) { quiet(_state.value.copy(libraryOrder = keys)) }

    fun createPlaylist(name: String): Playlist = synchronized(lock) {
        val s = _state.value
        val p = Playlist(id = uid(), name = name.trim().ifEmpty { "New Playlist" }, createdAt = now())
        commit(s.copy(playlists = listOf(p) + s.playlists), listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.PLAYLISTS, p.id)))
        p
    }

    /** A new playlist holding imported songs — never overwrites an existing one; a name clash gets a number. */
    fun importPlaylist(name: String, tracks: List<Track>, folderId: String? = null): Playlist = synchronized(lock) {
        val s = _state.value
        val taken = s.playlists.map { it.name.trim().lowercase() }.toHashSet()
        val base = name.trim().ifEmpty { "Imported playlist" }
        var unique = base
        var n = 2
        while (unique.lowercase() in taken) { unique = "$base ($n)"; n++ }
        val seen = HashSet<String>()
        val list = tracks.filter { seen.add(it.id) }
        val t = now()
        val p = Playlist(id = uid(), name = unique, tracks = list, createdAt = t, orderedAt = t, folderId = folderId)
        commit(
            s.copy(playlists = listOf(p) + s.playlists),
            listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.PLAYLISTS, p.id)) + list.map { DeletionChange(ChangeKind.ADD, DeletionGroup.TRACKS, it.id, p.id) },
        )
        p
    }

    private fun editPlaylist(id: String, f: (Playlist) -> Playlist) = synchronized(lock) {
        val s = _state.value
        commit(s.copy(playlists = s.playlists.map { if (it.id == id) f(it) else it }), listOf(DeletionChange(ChangeKind.EDIT, DeletionGroup.PLAYLISTS, id)))
    }

    fun renamePlaylist(id: String, name: String) = editPlaylist(id) { it.copy(name = name.trim().ifEmpty { it.name }) }
    fun togglePinPlaylist(id: String) = editPlaylist(id) { it.copy(pinned = !(it.pinned ?: false)) }
    fun setPlaylistCover(id: String, cover: String?) = editPlaylist(id) { it.copy(cover = cover?.ifEmpty { null }) }

    fun deletePlaylist(id: String) = synchronized(lock) {
        // The playlist's own tombstone already drops all of its songs on merge (ids are never reused).
        val s = _state.value
        commit(s.copy(playlists = s.playlists.filter { it.id != id }), listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.PLAYLISTS, id)))
    }

    fun addToPlaylist(playlistId: String, track: Track): Boolean = synchronized(lock) {
        val s = _state.value
        val target = s.playlists.find { it.id == playlistId } ?: return false
        if (target.tracks.any { it.id == track.id }) return false
        commit(
            s.copy(playlists = s.playlists.map { if (it.id == playlistId) it.copy(tracks = it.tracks + track) else it }),
            listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.TRACKS, track.id, playlistId)),
        )
        true
    }

    fun removeFromPlaylist(playlistId: String, trackId: String) = synchronized(lock) {
        val s = _state.value
        val target = s.playlists.find { it.id == playlistId } ?: return@synchronized
        if (target.tracks.none { it.id == trackId }) return@synchronized
        commit(
            s.copy(playlists = s.playlists.map { if (it.id == playlistId) it.copy(tracks = it.tracks.filter { t -> t.id != trackId }) else it }),
            listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.TRACKS, trackId, playlistId)),
        )
    }

    /** Move one song inside a playlist. Only the order changes: `orderedAt` alone carries it to a merge. */
    fun moveInPlaylist(playlistId: String, from: Int, to: Int) = synchronized(lock) {
        val s = _state.value
        val target = s.playlists.find { it.id == playlistId } ?: return@synchronized
        if (from == to || from < 0 || to < 0 || from >= target.tracks.size || to >= target.tracks.size) return@synchronized
        val tracks = target.tracks.toMutableList()
        tracks.add(to, tracks.removeAt(from))
        commit(
            s.copy(playlists = s.playlists.map { if (it.id == playlistId) it.copy(tracks = tracks, orderedAt = maxOf(now(), (it.orderedAt ?: 0) + 1)) else it }),
            emptyList(),
        )
    }

    fun getPlaylist(id: String): Playlist? = _state.value.playlists.find { it.id == id }

    fun createFolder(name: String): LibraryFolder = synchronized(lock) {
        val s = _state.value
        val f = LibraryFolder(uid(), name.trim().ifEmpty { "New Folder" }, now())
        commit(s.copy(folders = s.folders + f), listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.FOLDERS, f.id)))
        f
    }

    fun renameFolder(id: String, name: String) = synchronized(lock) {
        val s = _state.value
        commit(s.copy(folders = s.folders.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it }), listOf(DeletionChange(ChangeKind.EDIT, DeletionGroup.FOLDERS, id)))
    }

    /** The folder goes; its playlists come back to the top level. */
    fun deleteFolder(id: String) = synchronized(lock) {
        val s = _state.value
        if (s.folders.none { it.id == id }) return@synchronized
        commit(
            s.copy(folders = s.folders.filter { it.id != id }, playlists = s.playlists.map { if (it.folderId == id) it.copy(folderId = null) else it }),
            listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.FOLDERS, id)),
        )
    }

    fun setPlaylistFolder(playlistId: String, folderId: String?) = synchronized(lock) {
        val s = _state.value
        val target = s.playlists.find { it.id == playlistId }
        if (target?.folderId == folderId) return@synchronized
        commit(s.copy(playlists = s.playlists.map { if (it.id == playlistId) it.copy(folderId = folderId) else it }), listOf(DeletionChange(ChangeKind.EDIT, DeletionGroup.PLAYLISTS, playlistId)))
    }

    fun pushHistory(track: Track) = synchronized(lock) {
        val s = _state.value
        commit(s.copy(history = (listOf(track) + s.history.filter { it.id != track.id }).take(HISTORY_MAX)), listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.HISTORY, track.id)))
    }

    fun clearHistory() = synchronized(lock) {
        commit(_state.value.copy(history = emptyList()), listOf(DeletionChange(ChangeKind.CLEAR, DeletionGroup.HISTORY)))
    }

    /** Forget one song from Recently played — on every device, via its tombstone. */
    fun removeFromHistory(id: String) = synchronized(lock) {
        val s = _state.value
        commit(s.copy(history = s.history.filter { it.id != id }), listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.HISTORY, id)))
    }

    fun followArtist(id: String, name: String, thumb: String? = null): Boolean = synchronized(lock) {
        if (id.isEmpty()) return false
        val s = _state.value
        if (s.followedArtists.any { it.id == id }) return false
        commit(s.copy(followedArtists = listOf(FollowedArtist(id, name, thumb, now())) + s.followedArtists), listOf(DeletionChange(ChangeKind.ADD, DeletionGroup.FOLLOWED_ARTISTS, id)))
        true
    }

    fun unfollowArtist(id: String) = synchronized(lock) {
        val s = _state.value
        commit(s.copy(followedArtists = s.followedArtists.filter { it.id != id }), listOf(DeletionChange(ChangeKind.DELETE, DeletionGroup.FOLLOWED_ARTISTS, id)))
    }

    // Download registry: no membership versions; saved lazily (progress patches come several times a second).
    fun setDownload(id: String, item: DownloadItem) = synchronized(lock) { quiet(_state.value.let { it.copy(downloads = it.downloads + (id to item)) }) }

    fun patchDownload(id: String, patch: (DownloadItem) -> DownloadItem) = synchronized(lock) {
        val s = _state.value
        val existing = s.downloads[id] ?: return@synchronized
        quiet(s.copy(downloads = s.downloads + (id to patch(existing))))
    }

    fun removeDownload(id: String) = synchronized(lock) { quiet(_state.value.let { it.copy(downloads = it.downloads - id) }) }

    /** Replace the whole library (backup restore / cloud merge result); saved at once. */
    fun replace(next: LibraryState) = synchronized(lock) { quiet(next) }
}
