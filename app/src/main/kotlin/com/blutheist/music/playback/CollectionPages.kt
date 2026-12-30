package com.blutheist.music.playback

import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.Track
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.LibraryFolder
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A playlist or album being dragged (src/lib/dnd.ts payloads, the fields a folder drop uses). */
data class DragRef(val id: String, val title: String)

data class TopArtist(val name: String, val songs: Int)

/** [length] is "7 hr 12 min", null when no song's length is known; [topArtist] needs 3 songs or more. */
data class CollectionFacts(val songs: String, val length: String?, val topArtist: TopArtist?)

/** The collection pages and library folders (src/lib/collection.ts). */
class CollectionPages(
    private val scope: CoroutineScope,
    private val library: LibraryStore,
    private val ui: UiStore,
    private val music: MusicService,
) {
    fun folderMenuItems(folder: LibraryFolder, afterDelete: (() -> Unit)? = null): List<MenuItem> = listOf(
        MenuItem(label = "Rename folder", icon = "Pencil", action = {
            ui.openDialog(
                DialogRequest(
                    title = "Rename folder", initialValue = folder.name, placeholder = "Folder name", confirmLabel = "Save",
                    onConfirm = { value -> library.renameFolder(folder.id, value) },
                ),
            )
        }),
        MenuItem(label = "Delete folder", icon = "Trash2", danger = true, action = {
            library.deleteFolder(folder.id)
            afterDelete?.invoke()
        }),
    )

    /** Asks for a name (the numbered default filled in), then makes the folder and opens it to be filled. */
    fun askForNewFolder() {
        val suggested = "New Folder ${library.state.value.folders.size + 1}"
        ui.openDialog(
            DialogRequest(
                title = "New folder", body = "Give your folder a name.", initialValue = suggested,
                placeholder = "Folder name", confirmLabel = "Create",
                onConfirm = { value ->
                    val folder = library.createFolder(value.trim().ifEmpty { suggested })
                    ui.navigate(View(ViewName.FOLDER, folder.id))
                },
            ),
        )
    }

    /** A playlist or album dropped on a folder: one of yours is filed in it; one from YouTube is imported into it. */
    fun dropOnFolder(folder: LibraryFolder, playlist: DragRef?, album: DragRef?) {
        if (playlist != null) {
            val own = library.state.value.playlists.find { it.id == playlist.id }
            if (own != null) {
                if (own.folderId == folder.id) return
                library.setPlaylistFolder(playlist.id, folder.id)
                ui.toast("Moved “${playlist.title}” into “${folder.name}”", ToastKind.SUCCESS)
                return
            }
            ui.toast("Importing “${playlist.title}”…")
            import(folder, "Couldn't import “${playlist.title}”") {
                val page = music.getPlaylist(playlist.id)
                text(page, "title").ifEmpty { playlist.title }.trim().ifEmpty { "Imported playlist" } to Collections.tracksIn(page)
            }
            return
        }
        if (album == null) return
        val short = Format.shortTitle(album.title)
        ui.toast("Importing “$short”…")
        import(folder, "Couldn't import “$short”") {
            val page = music.getAlbum(album.id)
            text(page["album"] as? JsonObject, "title").ifEmpty { album.title }.trim().ifEmpty { "Imported album" } to Collections.tracksIn(page)
        }
    }

    private fun text(o: JsonObject?, key: String): String = (o?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""

    private fun import(folder: LibraryFolder, failed: String, read: suspend () -> Pair<String, List<Track>>) {
        scope.launch {
            try {
                val (title, tracks) = read()
                val unique = tracks.distinctBy { it.id }
                check(unique.isNotEmpty()) { "no tracks" }
                val created = library.importPlaylist(title, unique, folder.id)
                ui.toast("“${created.name}” · ${unique.size} songs added to “${folder.name}”", ToastKind.SUCCESS)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ui.toast(failed, ToastKind.ERROR)
            }
        }
    }

    companion object {
        /** Up to [count] covers for a cover wall: each distinct cover once, in order, then round again. */
        fun wallCovers(thumbs: List<String?>, count: Int): List<String> {
            val distinct = thumbs.filterNot { it.isNullOrEmpty() }.filterNotNull().distinct()
            return if (distinct.isEmpty()) emptyList() else List(count) { distinct[it % distinct.size] }
        }

        /** How many songs, how long, and who's in it most (by artist id; the shortest credit names them). */
        fun collectionFacts(tracks: List<Track>): CollectionFacts {
            val seconds = tracks.sumOf { if (it.duration > 0) it.duration else 0 }
            val artists = LinkedHashMap<String, TopArtist>()
            for (t in tracks) {
                if (t.artist.isEmpty()) continue
                val key = t.artistId?.ifEmpty { null } ?: t.artist
                val seen = artists[key]
                artists[key] = if (seen == null) TopArtist(t.artist, 1)
                else TopArtist(if (t.artist.length < seen.name.length) t.artist else seen.name, seen.songs + 1)
            }
            var top: TopArtist? = null
            for (a in artists.values) if (a.songs >= 3 && a.songs > (top?.songs ?: 0)) top = a
            return CollectionFacts(Format.plural(tracks.size, "song", "songs"), if (seconds > 0) Format.fmtTotal(seconds.toDouble()) else null, top)
        }

        /** Whether a left-panel row is the page open in the middle panel. */
        fun rowIsOpen(rowId: String, rowKind: String, rowArtistId: String?, view: View): Boolean = when (view.name) {
            ViewName.LIBRARY -> (view.param == "liked" && rowId == "__liked__") || (view.param == "downloaded" && rowKind == "downloads")
            ViewName.DOWNLOADS, ViewName.LOCAL, ViewName.REPLAY, ViewName.SPOTIFY, ViewName.YTMUSIC -> rowKind == view.name.id
            ViewName.PLAYLIST, ViewName.FOLDER -> rowKind == view.name.id && rowId == view.param
            ViewName.ARTIST -> (rowKind == "artist" && rowId == view.param) ||
                (rowKind == "playlist" && !rowArtistId.isNullOrEmpty() && rowArtistId == view.param)
            else -> false
        }
    }
}
