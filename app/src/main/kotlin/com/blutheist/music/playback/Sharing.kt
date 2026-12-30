package com.blutheist.music.playback

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.YouTubeListLink
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.ImportSong
import com.blutheist.music.data.ImportedPlaylist
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.recs.Recs
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A file the listener picked: [name] without its extension, [ext] lower-case. */
data class PickedFile(val name: String, val ext: String, val text: String)

/** A list waiting on the import page to be matched to songs. */
data class PendingImport(val playlist: ImportedPlaylist, val fromSpotify: Boolean)

/**
 * Sharing playlists without an account, and importing one from outside (src/lib/playlistShare.ts, importSongs.ts and the
 * Android shell's export/import: both files are written, then the share sheet offers them). Parsing is in native/src/share.rs.
 * The UI layer supplies [shareFiles] and [pickFile].
 */
class Sharing(
    private val app: Context,
    private val scope: CoroutineScope,
    private val library: LibraryStore,
    private val ui: UiStore,
    private val spotifyPublic: suspend (String) -> ImportedPlaylist,
    /** Remembers a pasted YouTube list and returns its page id. */
    private val openListLink: (YouTubeListLink) -> String,
    /** The `{title, tracks}` page of a YouTube list. */
    private val readList: suspend (String) -> JsonObject,
) {
    @Volatile var shareFiles: (List<File>) -> Unit = {}
    /** Opens the document picker; null = backed out. Read with [readPicked]. */
    @Volatile var pickFile: suspend () -> PickedFile? = { null }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val imports = LinkedHashMap<String, PendingImport>()
    private var lastImport = 0

    fun youtubePlaylistLink(id: String) = "https://music.youtube.com/playlist?list=${Uri.encode(id.removePrefix("VL"))}"
    fun youtubeAlbumLink(browseId: String) = "https://music.youtube.com/browse/${Uri.encode(browseId)}"

    fun copyLink(url: String) {
        try {
            val board = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            board.setPrimaryClip(ClipData.newPlainText("link", url))
            ui.toast("Link copied")
        } catch (_: RuntimeException) {
            ui.toast("Couldn't copy link", ToastKind.ERROR)
        }
    }

    fun exportPlaylist(name: String, tracks: List<Track>) {
        scope.launch(Dispatchers.IO) {
            if (tracks.none { YT_ID.matches(it.id) }) {
                ui.toast("Nothing to export — songs from your computer can't be shared", ToastKind.INFO)
                return@launch
            }
            try {
                val list = JsonArray(tracks.map { PlayerStore.trackToJson(it) })
                val m3u8 = Recs.playlistM3u8(name, list)
                val body = Recs.playlistJson(name, list)
                require(m3u8.length <= FILE_MAX && body.length <= FILE_MAX) { "Playlist too large to export" }
                val safe = name.replace(UNSAFE, " ").trim().take(100).ifEmpty { "playlist" }
                val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                val files = listOf(File(dir, "$safe.m3u8"), File(dir, "$safe.json"))
                files[0].writeText(m3u8)
                files[1].writeText(body)
                withContext(Dispatchers.Main) { shareFiles(files) }
                ui.toast("Playlist exported", ToastKind.SUCCESS)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ui.toast("Couldn't export: ${e.message ?: "unknown error"}", ToastKind.ERROR)
            }
        }
    }

    /** Pick an .m3u8 / .json file and add it as a new playlist (a .csv / .txt list is matched first). */
    fun importPlaylistFile() {
        scope.launch {
            try {
                val file = pickFile() ?: return@launch
                if (file.ext == "csv" || file.ext == "txt") return@launch importFromText(file.text, file.name)
                val parsed = Recs.parsePlaylistFile(file.text, file.name)
                val tracks = json.decodeFromJsonElement(ListSerializer(Track.serializer()), parsed.getValue("tracks"))
                if (tracks.isEmpty()) {
                    ui.toast("No songs found in that file", ToastKind.ERROR)
                    return@launch
                }
                val playlist = library.importPlaylist(parsed.getValue("name").jsonPrimitive.content, tracks)
                val skipped = parsed.getValue("skipped").jsonPrimitive.int
                ui.toast(
                    if (skipped > 0) "Imported ${tracks.size} songs ($skipped without a usable link were skipped)" else "Imported ${tracks.size} songs",
                    ToastKind.SUCCESS,
                )
                ui.navigate(View(ViewName.PLAYLIST, playlist.id))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ui.toast("Couldn't import: ${e.message ?: "unknown error"}", ToastKind.ERROR)
            }
        }
    }

    /** Reads a picked document, refusing anything too large for a playlist. Call off the main thread. */
    fun readPicked(uri: Uri, fileName: String): PickedFile {
        val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= FILE_MAX) { "That file is too large for a playlist" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: error("Couldn't open that file")
        return PickedFile(
            fileName.replace(Regex("\\.(m3u8?|json|csv|txt)$", RegexOption.IGNORE_CASE), ""),
            fileName.substringAfterLast('.', "").lowercase(),
            String(bytes, Charsets.UTF_8),
        )
    }

    fun pendingImport(id: String): PendingImport? = synchronized(imports) { imports[id] }

    private fun open(playlist: ImportedPlaylist, fromSpotify: Boolean) {
        val id = synchronized(imports) {
            val next = (++lastImport).toString()
            imports[next] = PendingImport(playlist, fromSpotify)
            // the 10 newest imports stay reachable by Back; older pages say "Nothing to import"
            while (imports.size > 10) imports.remove(imports.keys.first())
            next
        }
        ui.navigate(View(ViewName.IMPORT, id))
    }

    /** Opens the page of a pasted YouTube playlist or Mix, where it can be played and saved. */
    private fun openYouTubeList(link: YouTubeListLink) {
        if (link.isPrivate) {
            ui.toast("That list is private to a YouTube account, so a link can't open it.", ToastKind.ERROR)
            return
        }
        ui.navigate(View(ViewName.YTPLAYLIST, openListLink(link)))
    }

    private val saving = HashSet<String>()

    /** Saves a linked YouTube playlist or Mix to Your Library and opens it. A second tap meanwhile does nothing. */
    fun saveLinkedList(browseId: String, title: String? = null, read: suspend () -> JsonObject = { readList(browseId) }) {
        if (!saving.add(browseId)) return
        ui.toast("Saving to Your Library…")
        scope.launch {
            try {
                val page = read()
                val tracks = Collections.tracksIn(page)
                if (tracks.isEmpty()) {
                    ui.toast("No songs to save", ToastKind.ERROR)
                    return@launch
                }
                val name = title ?: (page["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val playlist = library.importPlaylist(name, tracks)
                ui.toast("Saved \"${playlist.name}\"")
                ui.navigate(View(ViewName.PLAYLIST, playlist.id))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ui.toast("Couldn't save that list", ToastKind.ERROR)
            } finally {
                saving.remove(browseId)
            }
        }
    }

    /** What the import dialog was given: a Spotify or YouTube link, or a list of songs. */
    fun importFromText(text: String, name: String = "Imported playlist") {
        val input = text.trim()
        if (input.isEmpty()) return
        YouTubeListLink.parse(input)?.let { return openYouTubeList(it) }
        scope.launch {
            if (Recs.isSpotifyLink(input)) {
                ui.toast("Reading the Spotify playlist…")
                try {
                    open(spotifyPublic(input), true)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    ui.toast(e.message?.ifEmpty { null } ?: "Couldn't read that playlist.", ToastKind.ERROR)
                }
                return@launch
            }
            val songs = json.decodeFromJsonElement(ListSerializer(ImportSong.serializer()), Recs.parseSongList(input))
            if (songs.isEmpty()) {
                ui.toast("No songs found. Paste a Spotify, YouTube Music or YouTube Mix link, or one song per line (Artist - Title).", ToastKind.ERROR)
                return@launch
            }
            open(ImportedPlaylist(name = name, songs = songs, total = songs.size), false)
        }
    }

    /** The "paste a playlist link or a list of songs" dialog — the Create menu and the Spotify row both open it. */
    fun askToImportPlaylist() {
        ui.openDialog(
            DialogRequest(
                title = "Import a playlist",
                body = "Paste a Spotify playlist link, a YouTube Music playlist link, a YouTube Mix link, or songs one per line (Artist - Title). Links are read through unofficial access, which may stop working.",
                initialValue = "",
                placeholder = "https://open.spotify.com/playlist/…\nhttps://music.youtube.com/playlist?list=…\nhttps://youtube.com/watch?v=…&list=RD…\n\nor\n\nTame Impala - Loser\nColdplay - Yellow",
                multiline = true,
                confirmLabel = "Import",
                onConfirm = { value -> importFromText(value) },
            ),
        )
    }

    private companion object {
        const val FILE_MAX = 5 * 1024 * 1024
        val YT_ID = Regex("[A-Za-z0-9_-]{11}")
        val UNSAFE = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+")
    }
}
