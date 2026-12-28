package com.blutheist.music.ui.library

import kotlinx.coroutines.coroutineScope
import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.LocalLibraryData
import com.blutheist.music.backend.MediaStoreIndex
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.toTrack
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnSize
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.CoverStack
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.PillOption
import com.blutheist.music.ui.components.Pills
import com.blutheist.music.ui.components.TrackRow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import com.blutheist.music.util.runQuietly
import java.io.File
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An answer with no folders and no songs while songs are known is a failed read, not an empty phone. */
private fun looksLost(cur: LocalLibraryData?, next: LocalLibraryData): Boolean =
    cur != null && cur.tracks.isNotEmpty() && next.tracks.isEmpty() && next.folders.isEmpty()

private enum class LocalTab { SONGS, ALBUMS, ARTISTS }

/**
 * views/LocalMusicView.tsx as the phone shows it: "Local" opens the "All songs" collection (permission, scan, hero,
 * Songs/Albums/Artists, sort, search, delete) and, with nothing on the phone, the folder picker. The original's folder
 * cards and Opened files page are only reached from its desktop list, which the phone never shows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalView(container: AppContainer) {
    val context = LocalContext.current
    val index = remember(context) { MediaStoreIndex(context.applicationContext) }
    var lib by remember { mutableStateOf<LocalLibraryData?>(null) }
    var allowed by remember { mutableStateOf(index.hasPermission()) }
    /** the Rescan button waits on this; it ends once the index's songs are listed */
    var scanning by remember { mutableStateOf(false) }
    /** a scan is still running: the saved list is read again every few seconds */
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun show(next: LocalLibraryData) {
        if (!looksLost(lib, next)) lib = next
    }

    fun scan(quiet: Boolean) {
        if (!allowed) return
        if (busy) {
            if (!quiet) scanning = true
            return
        }
        busy = true
        if (!quiet) scanning = true
        // the app's scope: leaving the page must not stop a scan half way
        container.scope.launch {
            try {
                val filter = container.settings.state.value.filterNonMusicAudio
                suspend fun once(): LocalLibraryData {
                    val files = withContext(Dispatchers.IO) { index.audioFiles() }.orEmpty()
                    if (files.isNotEmpty()) {
                        // the index's songs show at once; the files are read after
                        container.localLibrary.seedFromIndex(files, outermost(files.mapNotNull { File(it.path).parent }), filter)
                        val seeded = container.localLibrary.read()
                        scope.launch { show(seeded); scanning = false }
                    }
                    // covers are made beside the tag scan, not after it, so they arrive with the songs
                    return coroutineScope {
                        val early = launch { runQuietly { makeCovers(container) { fresh -> scope.launch { show(fresh) } } } }
                        val scanned = container.localLibrary.scan(filter)
                        early.join()
                        scanned
                    }
                }
                var done = once()
                // no song at all is asked again before it is believed (storage can still be waking up)
                var again = 1
                while (again <= 2 && done.tracks.isEmpty()) {
                    delay(1500L * again)
                    done = once()
                    again++
                }
                scope.launch { show(done) }
                if (!quiet) container.ui.toast("Local library scanned", ToastKind.SUCCESS)
                try {
                    makeCovers(container) { fresh -> scope.launch { show(fresh) } }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // covers are extra: the songs are already listed
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!quiet) container.ui.toast("Scan failed", ToastKind.ERROR)
            } finally {
                scope.launch { busy = false; scanning = false }
            }
        }
    }

    // the Allow button opens the app's Settings page when Android won't ask any more; the first, automatic ask doesn't
    var fromButton by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        if (granted) {
            scan(false)
        } else if (fromButton) {
            runQuietly { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
        }
    }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    fun fixAccess() {
        fromButton = true
        ask.launch(permission)
    }

    LaunchedEffect(Unit) {
        val saved = container.localLibrary.read()
        lib = saved
        when {
            !allowed -> ask.launch(permission)
            saved.tracks.isEmpty() -> scan(false)
            System.currentTimeMillis() - saved.scannedAt > 15_000 -> scan(true)
        }
    }
    // back from Settings or the system question: look again, and read the music as soon as it is allowed
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = index.hasPermission()
        val known = lib
        if (allowed && known != null && known.tracks.isEmpty()) scan(true)
    }
    LaunchedEffect(busy) {
        while (busy) {
            delay(2500)
            show(container.localLibrary.read())
        }
    }

    // Delete from phone: Android itself confirms (API 30+) or grants the one file (API 29); no "all files" permission.
    var pending by remember { mutableStateOf<String?>(null) }
    fun deleted(ok: Boolean) {
        val gone = pending
        pending = null
        if (ok) {
            container.ui.toast("Deleted from this phone", ToastKind.SUCCESS)
            if (gone != null) scope.launch { lib = container.localLibrary.removeTrack(gone) }
            scan(true)
        } else {
            container.ui.toast("Couldn't delete it: Android did not allow it", ToastKind.ERROR)
        }
    }
    val confirmDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val path = pending
        if (result.resultCode != Activity.RESULT_OK || path == null) {
            deleted(false)
        } else if (Build.VERSION.SDK_INT >= 30) {
            deleted(true)
        } else {
            val ok = try {
                index.uriFor(path)?.let { context.contentResolver.delete(it, null, null) > 0 } == true
            } catch (_: SecurityException) {
                false
            }
            deleted(ok)
        }
    }

    // Android 12+: with "media management" allowed once, later deletes need no question
    var retryDelete by remember { mutableStateOf(false) }
    val askManage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { retryDelete = true }
    fun deleteFile(path: String) {
        pending = path
        val prefs = context.getSharedPreferences("local_delete", android.content.Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 31 && !MediaStore.canManageMedia(context) && !prefs.getBoolean("asked", false)) {
            prefs.edit().putBoolean("asked", true).apply()
            val opened = runCatching {
                askManage.launch(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${context.packageName}")))
            }.isSuccess
            if (opened) return
        }
        val uri = index.uriFor(path)
        if (uri == null) {
            pending = null
            container.ui.toast("Couldn't find the file", ToastKind.ERROR)
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                confirmDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                deleted(context.contentResolver.delete(uri, null, null) > 0)
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                confirmDelete.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            } else {
                deleted(false)
            }
        }
    }
    LaunchedEffect(retryDelete) {
        val path = pending
        if (retryDelete && path != null) {
            retryDelete = false
            deleteFile(path)
        }
    }
    val askWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val path = pending
        if (granted && path != null) deleteFile(path) else deleted(false)
    }

    // "Choose a folder": only the empty page has it on the phone
    var browsing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val askBrowse = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        if (granted) browsing = true
    }
    fun import(dir: String) {
        importing = true
        container.scope.launch {
            try {
                val res = container.localLibrary.addFolders(listOf(dir))
                if (res.added.isEmpty()) {
                    scope.launch { show(res.lib) }
                    container.ui.toast("That folder is already in your library", ToastKind.INFO)
                } else {
                    container.settings.setLocalMusicFolder(dir)
                    val done = container.localLibrary.scan(container.settings.state.value.filterNonMusicAudio)
                    scope.launch { show(done) }
                    val n = res.added.size
                    container.ui.toast(if (n == 1) "Imported \"${res.added[0].name}\"" else "Imported $n folders", ToastKind.SUCCESS)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                container.ui.toast("Couldn't import that folder", ToastKind.ERROR)
            } finally {
                scope.launch { importing = false }
            }
        }
    }
    val openedCount by produceState<Int?>(null) { value = container.localLibrary.openedFiles().size }

    val data = lib ?: return
    if (data.folders.isEmpty() && openedCount == 0) {
        val waiting = scanning || importing
        if (browsing) FolderBrowserSheet(container) { dir ->
            browsing = false
            if (dir != null) import(dir)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 24.dp)) {
            if (!allowed) AccessBanner { fixAccess() }
            EmptyState(
                "FolderOpen", "Play your own files",
                body = "Import one folder or a whole organised parent \u2014 Blutheist keeps each folder as its own collection, " +
                    "with tags and cover art, on your machine only.",
                action = {
                    Btn(
                        if (waiting) "Scanning\u2026" else "Choose a folder",
                        { if (allowed) browsing = true else askBrowse.launch(permission) },
                        modifier = Modifier.height(40.dp), variant = BtnVariant.ACCENT, size = BtnSize.LG, icon = "FolderOpen", enabled = !waiting,
                    )
                },
            )
        }
        return
    }
    val order = remember { Collator.getInstance() }
    val library by container.library.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(LocalTab.SONGS) }
    var sort by remember { mutableStateOf(LocalSort.TITLE) }
    var query by remember { mutableStateOf("") }
    var albumFilter by remember { mutableStateOf<String?>(null) }
    var artistFilter by remember { mutableStateOf<String?>(null) }
    var touched by remember { mutableStateOf<String?>(null) }

    // songs downloaded inside the app are part of the phone's music too
    val downloads = library.downloads
    val downloaded = remember(downloads, data) {
        val have = data.tracks.map { LocalListing.songKey(it.title, it.artist) }.toHashSet()
        val now = System.currentTimeMillis()
        downloads.values.filter { it.status == DownloadStatus.DONE && LocalListing.songKey(it.track.title, it.track.artist) !in have }
            .map { it.track to now }
    }
    val byId = remember(data, downloaded) {
        LinkedHashMap<String, Track>().apply {
            data.tracks.forEach { put(it.id, it.toTrack()) }
            downloaded.forEach { put(it.first.id, it.first) }
        }
    }
    val scoped = remember(data) { data.tracks.map { LocalSong(it.id, it.title, it.artist, it.album, it.mtime, it.art) } }
    val tracks = remember(scoped, downloaded, byId, query, sort, albumFilter, artistFilter) {
        val extra = downloaded.map { (t, at) -> LocalSong(t.id, t.title, t.artist, t.album.orEmpty(), at, t.thumb) }
        LocalListing.list(scoped + extra, query, albumFilter, artistFilter, sort, order).mapNotNull { byId[it.id] }
    }
    val albums = remember(scoped) { LocalListing.albums(scoped, order) }
    val artists = remember(scoped) { LocalListing.artists(scoped, order) }
    val covers = remember(tracks) { tracks.map<Track, String?> { it.thumb } }
    val facts = remember(data) {
        val f = CollectionPages.collectionFacts(data.tracks.map { it.toTrack() })
        val scanned = if (data.scannedAt > 0) "Scanned " + SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(data.scannedAt)) else null
        val left = LocalListing.leftOut(data.unplayable.orEmpty().map { it.format to it.count })
        buildAnnotatedString {
            append(listOfNotNull(f.songs, f.length, scanned).joinToString(" \u00b7 "))
            f.topArtist?.let {
                append(" \u00b7 Top artist: ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(it.name) }
            }
            if (left != null) append("\n$left")
        }
    }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val c = LocalColors.current

    fun play(songs: List<Track>, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(songs, if (shuffle) songs.indices.random() else 0, "__local__")
    }

    fun askDelete(track: Track) {
        val isDownload = !track.id.startsWith("local:") && track.id in downloads
        container.ui.openDialog(
            DialogRequest(
                title = "Delete \"${track.title}\"?",
                body = "The song is deleted from this phone for good. This can't be undone.",
                confirmLabel = "Delete",
                danger = true,
                onConfirm = {
                    val path = data.tracks.firstOrNull { it.id == track.id }?.path
                    if (isDownload) {
                        container.library.removeDownload(track.id)
                        container.ui.toast("Deleted", ToastKind.SUCCESS)
                    } else if (path == null) {
                        container.ui.toast("Couldn't find the file", ToastKind.ERROR)
                    } else if (Build.VERSION.SDK_INT < 29 &&
                        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pending = path
                        askWrite.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        deleteFile(path)
                    }
                },
            ),
        )
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 56.dp)) {
        item(key = "hero") {
            WallHero("ListMusic", "Local Music", "All songs", covers, scroll, facts) {
                HeroPlay("Play All songs", tracks.isNotEmpty()) { play(tracks) }
                HeroRound("Shuffle", "Shuffle", tracks.isNotEmpty()) { play(tracks, true) }
                HeroRound("RefreshCw", "Rescan", !scanning) { if (allowed) scan(false) else fixAccess() }
            }
        }
        item(key = "filters") {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 24.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pills(
                        listOf(
                            PillOption(LocalTab.SONGS, "Songs" + if (scoped.isEmpty()) "" else " \u00b7 ${scoped.size}"),
                            PillOption(LocalTab.ALBUMS, "Albums \u00b7 ${albums.size}"),
                            PillOption(LocalTab.ARTISTS, "Artists \u00b7 ${artists.size}"),
                        ),
                        tab, { tab = it },
                    )
                    if (tab == LocalTab.SONGS) {
                        Pills(listOf(PillOption(LocalSort.TITLE, "Title"), PillOption(LocalSort.ARTIST, "Artist")), sort, { sort = it })
                    }
                }
                SearchFiles(query) { query = it }
                val filter = albumFilter ?: artistFilter
                if (filter != null) {
                    BasicText(
                        "\u2190 Clear filter: $filter",
                        Modifier.padding(top = 16.dp).clickable(null, null) { albumFilter = null; artistFilter = null },
                        style = TextStyle(color = c.inkDim, fontSize = 13.sp),
                    )
                }
            }
        }
        if (!allowed) item(key = "access") { AccessBanner { fixAccess() } }
        if (scanning && data.tracks.isEmpty()) item(key = "scanning") {
            BasicText("Looking for music on your phone\u2026", Modifier.padding(start = 14.dp, top = 24.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp))
        }
        item(key = "gap") { Spacer(Modifier.height(20.dp)) }
        when (tab) {
            LocalTab.SONGS -> {
                if (!scanning && (scoped.isEmpty() || tracks.isEmpty())) item(key = "empty") {
                    if (scoped.isEmpty()) EmptyState("Music2", "No music found in this folder", body = "Drop some audio files in and rescan.")
                    else EmptyState("Music2", "Nothing matches that search")
                }
                items(tracks.size, key = { "song-${tracks[it].id}-$it" }) { i ->
                    val track = tracks[i]
                    Column(Modifier.padding(horizontal = 14.dp)) {
                        TrackRow(container, track, track.id == currentId, { container.player.playQueue(tracks, i, "__local__") }) {
                            container.trackActions.trackMenuItems(it) +
                                MenuItem("Delete from phone", icon = "Trash2", danger = true, separatorBefore = true, action = { askDelete(it) })
                        }
                        if (i < tracks.size - 1) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
                    }
                }
            }
            LocalTab.ALBUMS -> {
                val rows = albums.chunked(3)
                items(rows.size, key = { "albums-$it" }) { r ->
                    Row(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (a in rows[r]) {
                            val id = "${a.name}|${a.artist}"
                            fun inside() = data.tracks.filter { it.album == a.name && it.artist == a.artist }.map { it.toTrack() }
                            CoverStack(
                                covers = listOf(a.art),
                                title = Format.shortTitle(a.name),
                                subtitle = a.artist + " \u00b7 " + Format.plural(a.count, "song", "songs"),
                                onOpen = { albumFilter = a.name; tab = LocalTab.SONGS },
                                modifier = Modifier.weight(1f),
                                active = touched == id,
                                onTouch = { touched = id },
                                onPlay = { play(inside()) },
                            )
                        }
                        repeat(3 - rows[r].size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            LocalTab.ARTISTS -> items(artists.size, key = { "artist-${artists[it].name}" }) { i ->
                val a = artists[i]
                Row(
                    Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp).fillMaxWidth()
                        .clickable(null, null) { artistFilter = a.name; tab = LocalTab.SONGS }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!a.art.isNullOrEmpty()) {
                        Artwork(a.art, Modifier.size(44.dp).clip(CircleShape), radius = 22.dp)
                    } else {
                        Box(Modifier.size(44.dp).background(c.inkHi.copy(alpha = 0.07f), CircleShape), Alignment.Center) {
                            LucideIcon("User", 16.dp, c.inkDim)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        FitText(a.name, TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), Modifier.fillMaxWidth())
                        BasicText(Format.plural(a.count, "song", "songs"), style = TextStyle(color = c.inkDim, fontSize = 12.5.sp))
                    }
                }
            }
        }
    }
}

/** Shown when Android has not let the app read the phone's music: the one thing that makes a scan find nothing. */
@Composable
private fun AccessBanner(onFix: () -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.padding(start = 14.dp, end = 14.dp, top = 24.dp).fillMaxWidth()
            .background(c.inkHi.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
            .border(1.dp, c.inkHi.copy(alpha = 0.15f), RoundedCornerShape(16.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText("Allow access to your music", style = TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
            BasicText(
                "Android hasn't let Blutheist read the songs on this phone yet.",
                Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkDim, fontSize = 12.5.sp),
            )
        }
        Btn("Allow", onFix, variant = BtnVariant.ACCENT)
    }
}

/** "Search your files": the phone's full-width, 44 dp pill. */
@Composable
private fun SearchFiles(query: String, onChange: (String) -> Unit) {
    val c = LocalColors.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        query,
        onValueChange = onChange,
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Search your files" },
        singleLine = true,
        textStyle = TextStyle(color = c.inkHi, fontSize = 13.sp),
        cursorBrush = SolidColor(c.inkHi),
        decorationBox = { field ->
            Row(
                Modifier.height(44.dp)
                    .background(c.inkHi.copy(alpha = if (focused) 0.07f else 0.05f), CircleShape)
                    .border(1.dp, c.inkHi.copy(alpha = if (focused) 0.25f else 0.10f), CircleShape)
                    .padding(start = 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LucideIcon("Search", 14.dp, c.inkFaint)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) BasicText("Search your files", style = TextStyle(color = c.inkFaint, fontSize = 13.sp))
                    field()
                }
            }
        },
    )
}

/** androidBridge `startCoverPass`: covers for the songs that have none yet, forty at a time. */
private suspend fun makeCovers(container: AppContainer, changed: (LocalLibraryData) -> Unit) {
    container.localLibrary.artTargets().chunked(12).forEachIndexed { i, batch ->
        val (done, missed) = container.localArt.extract(batch, reset = i == 0)
        if (container.localLibrary.attachArt(done, missed) > 0) changed(container.localLibrary.read())
    }
}

/** The folders that are not inside another of the list (androidBridge `dropNested`). */
private fun outermost(dirs: List<String>): List<String> {
    val out = ArrayList<String>()
    for (d in dirs.distinct().sortedBy { it.length }) if (out.none { d.startsWith("$it/") }) out.add(d)
    return out
}
