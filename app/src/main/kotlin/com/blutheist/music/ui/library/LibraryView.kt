package com.blutheist.music.ui.library

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.blutheist.music.util.runQuietly
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.playback.AccountCoverSet
import com.blutheist.music.backend.LocalTrack
import com.blutheist.music.backend.toTrack
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.LibraryFolder
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.PinnedSingleKey
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.data.isPinned
import com.blutheist.music.ui.components.CoverStack
import com.blutheist.music.ui.components.DOWNLOADS_COVER
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.LIKED_COVER
import com.blutheist.music.ui.components.LOCAL_COVER
import com.blutheist.music.ui.components.PlaylistStack
import com.blutheist.music.ui.shell.CreatePill
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format

/** Liked Songs and Downloads are pages of their own; the library's `?liked` / `?downloaded` open them. */
@Composable
fun LibraryRoute(container: AppContainer, view: View) {
    when {
        view.name == ViewName.DOWNLOADS || view.param == "downloaded" -> DownloadsView(container)
        view.name == ViewName.LOCAL -> LocalView(container)
        view.name == ViewName.PLAYLIST -> PlaylistView(container, view.param.orEmpty())
        view.name == ViewName.FOLDER -> FolderView(container, view.param.orEmpty())
        view.param == "liked" -> LikedView(container)
        else -> LibraryView(container)
    }
}

/** How far the hero (the list's first item) has scrolled, for the wall's sink. */
@Composable
internal fun heroScroll(list: LazyListState): () -> Float {
    val far = with(LocalDensity.current) { 420.dp.toPx() }
    return remember(list, far) { { if (list.firstVisibleItemIndex > 0) far else list.firstVisibleItemScrollOffset.toFloat() } }
}

internal class Entry(val key: String, val content: @Composable (Modifier) -> Unit)

/** views/LibraryView.tsx. Dragging onto folders and the Spotify shelf (step 5-16) are not ported. */
@Composable
private fun LibraryView(container: AppContainer) {
    val library by container.library.state.collectAsStateWithLifecycle()
    val local by produceState(emptyList<LocalTrack>()) { value = container.localLibrary.read().tracks }
    var touched by remember { mutableStateOf<String?>(null) }
    // the connected Spotify account's Liked Songs and playlists show here by themselves
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    LaunchedEffect(spotify.status.connected) { if (spotify.status.connected) runQuietly { container.spotifyHub.refresh() } }
    val ytMusic by container.ytMusicHub.state.collectAsStateWithLifecycle()
    LaunchedEffect(ytMusic.status.connected) { if (ytMusic.status.connected) runQuietly { container.ytMusicHub.refresh() } }
    val hidden by container.hiddenLists.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val screen = LocalDensity.current.density
    val list = rememberLazyListState()
    val saved = remember(library.downloads) { library.downloads.values.filter { it.status == DownloadStatus.DONE }.map { it.track } }
    val unfiled = library.playlists.filter { it.folderId.isNullOrEmpty() }
    val playlists = unfiled.filter { it.pinned == true } + unfiled.filter { it.pinned != true }
    // every song on the page floats up top: your own, and those of the connected accounts
    val fromSpotify = spotifyCovers(container)
    val fromYtMusic = ytMusicCovers(container)
    val wall = remember(library.liked, library.playlists, saved, local, fromSpotify, fromYtMusic) {
        val own = (library.liked + library.playlists.flatMap { it.tracks } + saved).map { it.thumb } + local.map { it.art }
        AccountCoverSet.interleave(listOf(own.filterNotNull().filter { it.isNotEmpty() }.distinct(), fromSpotify, fromYtMusic))
    }
    val facts = listOfNotNull(
        Format.plural(library.playlists.size, "playlist", "playlists"),
        Format.plural(library.folders.size, "folder", "folders"),
        Format.plural(library.liked.size, "liked song", "liked songs"),
        if (saved.isEmpty()) null else Format.plural(saved.size, "download", "downloads"),
    ).joinToString(" \u00b7 ")

    fun collection(
        key: PinnedSingleKey, covers: List<String?>, title: String, subtitle: String, fallback: String,
        onOpen: () -> Unit, onPlay: (() -> Unit)?,
    ): Pair<Boolean, Entry> {
        val pinned = isPinned(library.pinnedSingles, key)
        return pinned to Entry(key.key) { modifier ->
            val density = LocalDensity.current.density
            var at by remember { mutableStateOf(Offset.Zero) }
            fun menu(x: Float, y: Float) = container.ui.openContextMenu(
                x, y,
                listOf(MenuItem(if (pinned) "Unpin" else "Pin to top", icon = if (pinned) "PinOff" else "Pin", action = { container.library.togglePinSingle(key) })),
            )
            CoverStack(
                covers = covers, title = title, subtitle = (if (pinned) "Pinned \u00b7 " else "") + subtitle, fallback = fallback,
                onOpen = onOpen, onPlay = onPlay,
                modifier = modifier.anchor { at = it },
                onMenu = { menu(at.x / density, at.y / density) },
                onMenuAt = ::menu,
                active = touched == key.key,
                onTouch = { touched = key.key },
            )
        }
    }
    val collections = listOf(
        collection(
            PinnedSingleKey.LIKED, listOf<String?>(LIKED_COVER) + library.liked.map { it.thumb }, "Liked Songs",
            Format.plural(library.liked.size, "song", "songs"), "Heart",
            { container.ui.navigate(View(ViewName.LIBRARY, "liked")) },
            if (library.liked.isEmpty()) null else ({ container.player.playQueue(library.liked, 0, "__liked__") }),
        ),
        collection(
            PinnedSingleKey.DOWNLOADS, listOf<String?>(DOWNLOADS_COVER) + saved.map { it.thumb }, "Downloads",
            Format.plural(saved.size, "song", "songs"), "Download",
            { container.ui.navigate(View(ViewName.DOWNLOADS)) },
            if (saved.isEmpty()) null else ({ container.player.playQueue(saved, 0, "__downloads__") }),
        ),
        collection(
            PinnedSingleKey.LOCAL, listOf<String?>(LOCAL_COVER) + local.map { it.art }, "Local Music",
            if (local.isEmpty()) "On this device" else Format.plural(local.size, "song", "songs"), "FolderOpen",
            { container.ui.navigate(View(ViewName.LOCAL)) },
            if (local.isEmpty()) null else ({ container.player.playQueue(local.map { it.toTrack() }, 0, "__local__") }),
        ),
    ).sortedByDescending { it.first }.map { it.second }

    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val scroll = heroScroll(list)
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 64.dp)) {
        item(key = "hero") {
            WallHero("Library", "Everything you keep", "Your Library", wall, scroll, AnnotatedString(facts)) {
                CreatePill(container, "create-library", if (light) c.inkHi else Color.White, if (light) c.onPrimary else Color.Black)
            }
        }
        shelf("Collections", 14, collections)
        if (library.folders.isNotEmpty()) {
            shelf("Folders", 20, library.folders.map { f ->
                folderEntry(container, f, library.playlists.filter { it.folderId == f.id }, touched) { touched = it }
            })
        }
        val shownSpotify = spotify.playlists.filter { "sp:${it.id}" !in hidden }
        if (spotify.status.connected && shownSpotify.isNotEmpty()) {
            shelf("From Spotify", 20, shownSpotify.sortedByDescending { it.id == "liked" }.map { sp ->
                spotifyEntry(container, sp, spotify.status.name, screen, inLibrary = true) { id ->
                    val url = if (id == null || id == "liked") "https://open.spotify.com/collection/tracks"
                    else "https://open.spotify.com/playlist/" + android.net.Uri.encode(id)
                    runQuietly { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                }
            })
        }
        val shownYtMusic = ytMusic.playlists.filter { "yt:${it.id}" !in hidden }
        if (ytMusic.status.connected && shownYtMusic.isNotEmpty()) {
            shelf("From YouTube Music", 20, shownYtMusic.map { ytMusicEntry(container, it, context, screen, inLibrary = true) })
        }
        if (playlists.isNotEmpty()) {
            shelf("Playlists", 20, playlists.map { p -> playlistEntry(container, p, touched) { touched = it } })
        } else {
            item(key = "Playlists") { ShelfTitle("Playlists", 20) }
            item(key = "none") {
                if (library.folders.isNotEmpty()) {
                    BasicText("All your playlists are in folders.", Modifier.padding(horizontal = 14.dp), style = TextStyle(color = c.inkDim, fontSize = 14.sp))
                } else {
                    EmptyState("ListMusic", "No playlists yet", body = "Use Create above to make a playlist or a folder, or right-click any song and choose \"New playlist\" to start one from a song you like.")
                }
            }
        }
    }
}

internal fun playlistEntry(container: AppContainer, p: Playlist, touched: String?, onTouch: (String) -> Unit) =
    Entry("p:${p.id}") { modifier -> PlaylistStack(container, p, touched == "p:${p.id}", { onTouch("p:${p.id}") }, modifier) }

private fun folderEntry(container: AppContainer, folder: LibraryFolder, playlists: List<Playlist>, touched: String?, onTouch: (String) -> Unit) =
    Entry("f:${folder.id}") { modifier ->
        val density = LocalDensity.current.density
        var at by remember { mutableStateOf(Offset.Zero) }
        val tracks = playlists.flatMap { it.tracks }
        fun menu(x: Float, y: Float) = container.ui.openContextMenu(x, y, container.collectionPages.folderMenuItems(folder))
        CoverStack(
            covers = playlists.flatMap { p -> listOf(p.cover ?: p.artistThumb) + p.tracks.map { it.thumb } },
            title = folder.name,
            subtitle = "Folder \u00b7 " + Format.plural(playlists.size, "playlist", "playlists"),
            fallback = "Folder",
            onOpen = { container.ui.navigate(View(ViewName.FOLDER, folder.id)) },
            onPlay = if (tracks.isEmpty()) null else ({ container.player.playQueue(tracks, 0, folder.id) }),
            modifier = modifier.anchor { at = it },
            onMenu = { menu(at.x / density, at.y / density) },
            onMenuAt = ::menu,
            active = touched == "f:${folder.id}",
            onTouch = { onTouch("f:${folder.id}") },
        )
    }

/** Keeps the card's centre in window px, where a long press opens its menu. */
private fun Modifier.anchor(set: (Offset) -> Unit): Modifier = onGloballyPositioned { set(it.boundsInWindow().center) }

@Composable
private fun ShelfTitle(text: String, top: Int) {
    BasicText(
        text, Modifier.padding(start = 14.dp, end = 14.dp, top = top.dp, bottom = 8.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
    )
}

/** A titled .stack-grid: three across on a phone, 12 dp between rows, 8 dp between columns. */
private fun LazyListScope.shelf(title: String, top: Int, entries: List<Entry>) {
    item(key = title) { ShelfTitle(title, top) }
    stackRows(title, entries)
}

internal fun LazyListScope.stackRows(prefix: String, entries: List<Entry>) {
    val rows = entries.chunked(3)
    items(rows.size, key = { "$prefix:${rows[it].first().key}" }) { i ->
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = if (i == 0) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (e in rows[i]) key(e.key) { e.content(Modifier.weight(1f)) }
            repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
