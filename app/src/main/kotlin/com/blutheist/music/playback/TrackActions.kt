package com.blutheist.music.playback

import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.Track
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.MenuSubject
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.RepeatMode
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** An album / playlist / artist result row (src/types.ts BrowseItem, the fields menus use). */
data class BrowseItem(val type: String, val browseId: String, val title: String, val subtitle: String? = null, val thumb: String? = null)

/**
 * Menu rows for tracks, playlists, history and browse results (src/lib/trackActions.ts). UI-agnostic: `icon` carries the
 * original lucide icon name, Stage 5 maps it to a drawable. [reveal] opens a finished download's location (Android: the
 * Downloads view / file manager) — supplied by the UI layer.
 */
class TrackActions(
    private val scope: CoroutineScope,
    private val library: LibraryStore,
    private val player: PlayerStore,
    private val ui: UiStore,
    private val music: MusicService,
    private val collections: Collections,
    private val devicePlaylists: DevicePlaylists,
    private val downloads: DownloadFlow,
    private val reveal: (String) -> Unit = {},
) {
    /** The song playing now: "Play next" can only mean go on to the next one. */
    fun nowPlayingMenuItems(track: Track): List<MenuItem> = trackMenuItems(track).map { item ->
        if (item.label == "Play next") item.copy(action = {
            val s = player.state.value
            if (s.index + 1 >= s.queue.size && s.repeat != RepeatMode.ALL) ui.toast("Finding something to play next…")
            player.next(true)
        }) else item
    }

    fun trackMenuItems(track: Track): List<MenuItem> {
        val lib = library.state.value
        val liked = library.isLiked(track.id)
        val dl = lib.downloads[track.id]
        val done = dl?.status == DownloadStatus.DONE

        val items = ArrayList<MenuItem>()
        items += MenuItem(label = "Play now", icon = "Play", action = { player.playTrack(track) })
        items += MenuItem(label = "Play next", icon = "ListStart", action = { player.addToQueue(listOf(track), true); ui.toast("Playing next") })
        items += MenuItem(label = "Add to queue", icon = "ListPlus", action = {
            val added = player.addToQueue(listOf(track))
            ui.toast(if (added > 0) "Added to queue" else "Already in your queue")
        })
        items += MenuItem(separatorBefore = true, label = if (liked) "Remove from Liked" else "Add to Liked", icon = "Heart", action = { library.toggleLike(track) })

        for (p in lib.playlists.take(6)) {
            items += MenuItem(label = "Add to \"${p.name}\"", action = {
                val (added, told) = devicePlaylists.addSongsToPlaylists(listOf(p.id), listOf(track))
                if (!told) ui.toast(if (added > 0) "Added to \"${p.name}\"" else "Already in this playlist")
            })
        }
        if (lib.playlists.size > 1) {
            items += MenuItem(label = "Add to playlists", icon = "ListPlus", action = { ui.openPlaylistPicker(listOf(PlayerStore.trackToJson(track))) })
        }
        items += MenuItem(label = "New playlist", icon = "ListMusic", action = {
            // Named before it exists — cancel creates nothing; a blank confirm keeps the numbered default.
            val suggested = "Playlist ${library.state.value.playlists.size + 1}"
            ui.openDialog(
                DialogRequest(
                    title = "New playlist",
                    body = "Add \"${track.title}\" to a new playlist.",
                    initialValue = suggested,
                    placeholder = "Playlist name",
                    confirmLabel = "Create",
                    onConfirm = { value ->
                        val playlist = devicePlaylists.newPlaylistWith(value.trim().ifEmpty { suggested }, listOf(track))
                        ui.navigate(View(ViewName.PLAYLIST, playlist.id))
                    },
                ),
            )
        })

        // A local file is already on disk and has no YouTube page: no Download.
        val local = !track.localPath.isNullOrEmpty() || track.id.startsWith("local:")
        if (!local) {
            items += MenuItem(
                separatorBefore = true,
                label = if (done) "Show in folder" else "Download",
                icon = if (done) "FolderOpen" else "Download",
                action = { if (done && !dl?.path.isNullOrEmpty()) reveal(dl!!.path!!) else downloads.startDownload(track) },
            )
        }
        track.artistId?.takeIf { it.isNotEmpty() }?.let { id ->
            items += MenuItem(separatorBefore = true, label = "Go to artist", icon = "User", action = { ui.navigate(View(ViewName.ARTIST, id)) })
        }
        track.albumId?.takeIf { it.isNotEmpty() }?.let { id ->
            items += MenuItem(separatorBefore = track.artistId.isNullOrEmpty(), label = "Go to album", icon = "Disc3", action = { ui.navigate(View(ViewName.ALBUM, id)) })
        }
        // The song itself, drawn at the menu's top; last so menus that add rows before these keep them first.
        items += MenuItem(subject = MenuSubject(track.title, track.artist, track.thumb))
        return items
    }

    fun playlistMenuItems(playlist: Playlist, track: Track): List<MenuItem> {
        val tracks = library.getPlaylist(playlist.id)?.tracks ?: playlist.tracks
        val at = tracks.indexOfFirst { it.id == track.id }
        val last = tracks.size - 1
        fun move(to: Int) = library.moveInPlaylist(playlist.id, at, to)
        val moves = if (at < 0 || tracks.size < 2) emptyList() else listOf(
            MenuItem(label = "Move up", icon = "ArrowUp", disabled = at == 0, action = { move(at - 1) }),
            MenuItem(label = "Move down", icon = "ArrowDown", disabled = at == last, action = { move(at + 1) }),
            MenuItem(label = "Move to top", disabled = at == 0, action = { move(0) }),
            MenuItem(label = "Move to bottom", disabled = at == last, action = { move(last) }),
        )
        return moves + MenuItem(
            label = "Remove from this playlist", icon = "Trash2", danger = true, separatorBefore = moves.isNotEmpty(),
            action = { library.removeFromPlaylist(playlist.id, track.id); ui.toast("Removed from playlist") },
        ) + trackMenuItems(track)
    }

    /** [rename, delete, subject] — PlaylistView takes Rename and Delete by position. */
    fun playlistHeaderItems(playlist: Playlist): List<MenuItem> = listOf(
        MenuItem(label = "Rename", icon = "Pencil", action = {
            ui.openDialog(
                DialogRequest(
                    title = "Rename playlist", initialValue = playlist.name, placeholder = "Playlist name", confirmLabel = "Rename",
                    onConfirm = { v -> if (v.trim().isNotEmpty()) library.renamePlaylist(playlist.id, v) },
                ),
            )
        }),
        MenuItem(label = "Delete playlist", icon = "Trash2", danger = true, action = {
            ui.openDialog(
                DialogRequest(
                    title = "Delete \"${playlist.name}\"?", body = "This can't be undone. The tracks themselves aren't affected.",
                    confirmLabel = "Delete", danger = true,
                    onConfirm = {
                        library.deletePlaylist(playlist.id)
                        ui.navigate(View(ViewName.PLAYLISTS))
                        ui.toast("Playlist deleted", ToastKind.INFO)
                    },
                ),
            )
        }),
        MenuItem(subject = MenuSubject(playlist.name, "Playlist · ${Format.plural(playlist.tracks.size, "song", "songs")}", playlist.artistThumb ?: playlist.tracks.firstOrNull()?.thumb)),
    )

    /** File a playlist into a library folder (current one checked; another moves it there). */
    fun playlistFolderItems(playlist: Playlist): List<MenuItem> {
        val folders = library.state.value.folders
        if (folders.isEmpty()) return emptyList()
        return listOf(MenuItem(label = "Folder", header = true, separatorBefore = true)) + folders.map { f ->
            MenuItem(label = f.name, icon = "FolderOpen", checked = f.id == playlist.folderId, action = { library.setPlaylistFolder(playlist.id, f.id) })
        }
    }

    /** Rename, Delete, the folder choice; inside a folder "Remove from folder" takes Delete's place (red), Delete goes to the bottom (white). */
    fun playlistOwnItems(playlist: Playlist): List<MenuItem> {
        val (rename, remove, subject) = playlistHeaderItems(playlist)
        val folder = playlistFolderItems(playlist)
        if (playlist.folderId == null || folder.isEmpty()) return listOf(rename, remove, subject) + folder
        return listOf(
            rename,
            MenuItem(label = "Remove from folder", icon = "FolderOpen", danger = true, action = { library.setPlaylistFolder(playlist.id, null) }),
            subject,
        ) + folder + remove.copy(danger = false, separatorBefore = true)
    }

    fun historyMenuItems(track: Track): List<MenuItem> = listOf(
        MenuItem(label = "Remove from Recently played", icon = "Trash2", danger = true, action = { library.removeFromHistory(track.id) }),
    ) + trackMenuItems(track)

    /** "Clear recently played", behind a confirm — it clears every signed-in device too. */
    fun confirmClearHistory() {
        ui.openDialog(
            DialogRequest(
                title = "Clear Recently played?", body = "Your recently played songs will be removed. Encore keeps its stats.",
                confirmLabel = "Clear", danger = true, onConfirm = { library.clearHistory() },
            ),
        )
    }

    fun downloadMenuItems(track: Track, path: String?): List<MenuItem> = listOf(
        MenuItem(label = "Show in folder", icon = "FolderOpen", action = { if (!path.isNullOrEmpty()) reveal(path) }),
        MenuItem(label = "Retry download", icon = "RotateCcw", action = { downloads.startDownload(track) }),
    )

    /** Menu of an album, playlist or artist result: play, queue, download. */
    fun browseMenuItems(item: BrowseItem): List<MenuItem> {
        if (item.type == "artist") return listOf(
            MenuItem(label = "Open artist", icon = "User", action = { ui.navigate(View(ViewName.ARTIST, item.browseId)) }),
            MenuItem(subject = MenuSubject(item.title, "Artist", item.thumb, round = true)),
        )
        if (item.type != "album" && item.type != "playlist") return emptyList()
        val album = item.type == "album"
        suspend fun tracksOf(): List<Track> = Collections.tracksIn(if (album) music.getAlbum(item.browseId) else music.getPlaylist(item.browseId))
        fun withTracks(block: (List<Track>) -> Unit) {
            scope.launch {
                try { block(tracksOf()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { ui.toast("Couldn't load those songs", ToastKind.ERROR) }
            }
        }
        return listOf(
            MenuItem(subject = MenuSubject(item.title, item.subtitle?.ifEmpty { null } ?: if (album) "Album" else "Playlist", item.thumb)),
            MenuItem(label = "Play", icon = "Play", action = { scope.launch { if (album) collections.playAlbum(item.browseId) else collections.playPlaylist(item.browseId) } }),
            MenuItem(label = "Play next", icon = "ListStart", action = { withTracks { player.addToQueue(it, true) } }),
            MenuItem(label = "Add to queue", icon = "ListPlus", action = { withTracks { player.addToQueue(it) } }),
            MenuItem(label = "Download all", icon = "Download", separatorBefore = true, action = { withTracks { downloads.downloadAll(it, "\"${item.title}\"") } }),
        )
    }
}
