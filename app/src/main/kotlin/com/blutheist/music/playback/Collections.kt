package com.blutheist.music.playback

import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.Track
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.util.Format
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val LENIENT = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

private fun tracksOf(a: JsonElement?): List<Track> =
    (a as? JsonArray).orEmpty().mapNotNull { e -> (e as? JsonObject)?.let { runCatching { LENIENT.decodeFromJsonElement(Track.serializer(), it) }.getOrNull() } }

private fun JsonObject.text(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull

data class AlbumData(val title: String, val artist: String, val year: String?, val thumb: String, val tracks: List<Track>)

/** Album + playlist helpers (src/lib/album.ts, src/lib/playlist.ts): load, then play or queue. */
class Collections(
    private val music: MusicService,
    private val player: PlayerStore,
    private val ui: UiStore,
) {
    companion object {
        /** the `tracks` array of an album / playlist response */
        fun tracksIn(r: JsonObject): List<Track> = tracksOf(r["tracks"])
    }

    suspend fun fetchAlbum(albumId: String): AlbumData {
        val r = music.getAlbum(albumId)
        val a = r["album"] as? JsonObject
        return AlbumData(a?.text("title") ?: "", a?.text("artist") ?: "", a?.text("year"), a?.text("thumb") ?: "", tracksOf(r["tracks"]))
    }

    suspend fun playAlbum(albumId: String) {
        try {
            val tracks = tracksOf(music.getAlbum(albumId)["tracks"])
            if (tracks.isEmpty()) throw IllegalStateException("No playable tracks")
            player.playQueue(tracks, 0)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
            ui.toast("Couldn't load that album", ToastKind.ERROR)
        }
    }

    suspend fun queueAlbum(albumId: String, playNext: Boolean) {
        try {
            val tracks = tracksOf(music.getAlbum(albumId)["tracks"])
            player.addToQueue(tracks, playNext)
            ui.toast(if (playNext) "Album playing next" else "Album added to queue")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
            ui.toast("Couldn't load that album", ToastKind.ERROR)
        }
    }

    suspend fun playPlaylist(playlistId: String) {
        try {
            ui.toast("Loading playlist…")
            val tracks = tracksOf(music.getPlaylist(playlistId)["tracks"])
            if (tracks.isEmpty()) throw IllegalStateException("No playable tracks")
            player.playQueue(tracks, 0)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
            ui.toast("Couldn't load that playlist", ToastKind.ERROR)
        }
    }
}

/**
 * Songs from this device never sync (src/lib/devicePlaylists.ts). Every way of putting songs into a playlist goes through here;
 * signed in, local songs come with a word that they stay on this device.
 */
class DevicePlaylists(
    private val library: LibraryStore,
    private val ui: UiStore,
    private val isAccount: () -> Boolean,
) {
    private var explained = false

    fun isLocalSong(t: Track): Boolean = t.id.startsWith("local:")

    /** Every song is from this device: the playlist stays on it altogether. */
    fun staysOnDevice(p: Playlist): Boolean = p.tracks.isNotEmpty() && p.tracks.all { isLocalSong(it) }

    /** First time in a session a popup, then a toast, so adding ten songs isn't ten popups. */
    private fun tell(body: String) {
        if (explained) { ui.toast(body, ToastKind.INFO, 6000); return }
        explained = true
        ui.openDialog(DialogRequest(title = "Kept on this device", body = body, notice = true, confirmLabel = "OK", onConfirm = {}))
    }

    private fun explain(playlists: List<Playlist>, local: List<Track>) {
        if (playlists.size == 1 && staysOnDevice(playlists[0])) {
            tell("\"${playlists[0].name}\" stays on this device: all its songs are from this computer, so it doesn't sync.")
            return
        }
        val songs = if (local.size == 1) "\"${Format.shortTitle(local[0].title)}\" stays" else "These ${local.size} songs stay"
        val where = if (playlists.size == 1) "\"${playlists[0].name}\" syncs" else "the playlists sync"
        tell("$songs on this device. Songs from this computer don't sync, so $where to your account without ${if (local.size == 1) "it" else "them"}.")
    }

    /** `told` = that message went out, so the caller adds none of its own. */
    fun addSongsToPlaylists(playlistIds: List<String>, tracks: List<Track>): Pair<Int, Boolean> {
        var added = 0
        val gotLocal = ArrayList<Playlist>()
        for (id in playlistIds) {
            val went = tracks.filter { library.addToPlaylist(id, it) }
            added += went.size
            val p = library.state.value.playlists.find { it.id == id }
            if (p != null && went.any { isLocalSong(it) }) gotLocal.add(p)
        }
        if (gotLocal.isEmpty() || !isAccount()) return added to false
        explain(gotLocal, tracks.filter { isLocalSong(it) })
        return added to true
    }

    fun newPlaylistWith(name: String, tracks: List<Track>): Playlist {
        val created = library.createPlaylist(name)
        for (t in tracks) library.addToPlaylist(created.id, t)
        val playlist = library.state.value.playlists.find { it.id == created.id } ?: created
        if (isAccount() && tracks.any { isLocalSong(it) }) explain(listOf(playlist), tracks.filter { isLocalSong(it) })
        return playlist
    }
}
