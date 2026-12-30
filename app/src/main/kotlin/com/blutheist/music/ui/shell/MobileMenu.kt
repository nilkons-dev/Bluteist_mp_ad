package com.blutheist.music.ui.shell

import com.blutheist.music.util.LibraryOrder
import com.blutheist.music.ui.components.rememberDragReorder
import com.blutheist.music.ui.components.DragHandle
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.covers.playlistCovers
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.Floating
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.data.shownName
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.LibIcon
import com.blutheist.music.ui.components.PlaylistThumb
import com.blutheist.music.ui.components.ProfileAvatar
import com.blutheist.music.ui.components.SpotifyIcon
import com.blutheist.music.ui.components.YtMusicIcon
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Artwork as ArtworkUrl

/** `.m-tap` (and, with [pressedFill], the row's own `:active` colour). */
@Composable
private fun Modifier.tap(
    radius: Dp,
    fill: Color,
    pressedFill: Color = fill,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    return graphicsLayer {
        val s = if (pressed) 0.97f else 1f
        scaleX = s
        scaleY = s
    }
        .background(if (pressed) pressedFill else fill, RoundedCornerShape(radius))
        .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
}

@Composable
private fun Line(text: String, color: Color, size: TextUnit, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier) {
    BasicText(
        text,
        modifier,
        style = TextStyle(color = color, fontSize = size, lineHeight = size * 1.5f, fontWeight = weight),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private class Tile(val tint: Color, val icon: String, val label: String, val note: String, val onClick: () -> Unit)

/** mobile/MobileMenu.tsx: profile, shortcut tiles, Spotify, the listener's folders and playlists, Settings and About. */
@Composable
fun MobileMenu(container: AppContainer, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val ui = container.ui
    val library by container.library.state.collectAsStateWithLifecycle()
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    val ytMusic by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val session by container.session.info.collectAsStateWithLifecycle()
    val name = shownName(session) ?: if (session.mode == "guest") "Guest" else "Profile"

    val close = { container.shellNav.mobile.setDrawer(false) }
    fun go(action: () -> Unit): () -> Unit = { close(); action() }
    fun open(view: ViewName, param: String? = null) = go { ui.navigate(View(view, param)) }

    // Folders first, then loose playlists: pinned first, newest first.
    val loose = remember(library.playlists) {
        library.playlists.filter { it.folderId.isNullOrEmpty() }
            .sortedWith(compareByDescending<com.blutheist.music.data.Playlist> { it.pinned == true }.thenByDescending { it.createdAt })
    }
    val liked = library.liked.size
    val downloaded = remember(library.downloads) { library.downloads.values.count { it.status == DownloadStatus.DONE } }
    val tiles = listOf(
        Tile(Color(0xFFE0457B), "liked", "Liked Songs", "$liked song${if (liked == 1) "" else "s"}", open(ViewName.LIBRARY, "liked")),
        Tile(Color(0xFF2F9E6F), "downloads", "Downloads", "$downloaded downloaded", open(ViewName.DOWNLOADS)),
        Tile(Color(0xFFD98B2B), "local", "Local Music", "On this device", open(ViewName.LOCAL)),
        Tile(Color(0xFF7A5AF8), "replay", "Encore", "Your listening stats", open(ViewName.REPLAY)),
        Tile(Color(0xFF2B8FD9), "Compass", "Explore", "Moods and genres", open(ViewName.EXPLORE)),
        Tile(Color(0xFF1DB954), "Link2", "Import", "Paste a playlist link", go { container.sharing.askToImportPlaylist() }),
    )
    val green = Color(29, 185, 84)
    val spotifyMax = (LocalConfiguration.current.screenHeightDp * 0.36f).dp

    Box(modifier.fillMaxWidth()) {
        // folders and unfiled playlists in the listener's own order (lib/libraryOrder), as the desktop sidebar keeps them
        val movable = remember(library.folders, loose, library.libraryOrder) {
            LibraryOrder.arrange(library.folders.map { "folder:${it.id}" } + loose.map { "playlist:${it.id}" }, library.libraryOrder)
        }
        val list = rememberLazyListState()
        val reorder = rememberDragReorder(list, movable) { from, to ->
            val next = LibraryOrder.moveKey(movable, from, to)
            container.library.setLibraryOrder(next + library.libraryOrder.filter { it !in next })
        }
        reorder.canDropInto = { dragged, over -> dragged.startsWith("playlist:") && over.startsWith("folder:") }
        reorder.onDropInto = { dragged, over ->
            val id = dragged.removePrefix("playlist:")
            container.library.setPlaylistFolder(id, over.removePrefix("folder:"))
            container.ui.toast("Moved into the folder")
        }
        val handleWidth = with(LocalDensity.current) { 60.dp.toPx() }
        LazyColumn(
            Modifier.fillMaxSize().then(reorder.handles(handleWidth)),
            state = list,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 76.dp),
        ) {
            item("profile") {
                Row(
                    Modifier.padding(bottom = 12.dp).fillMaxWidth()
                        .tap(14.dp, Color.Transparent, onClick = go { ui.openSettings() })
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProfileAvatar(container, 46.dp)
                    Column(Modifier.weight(1f)) {
                        Line(name, c.inkHi, 17.sp, FontWeight.Bold)
                        Line("Settings and account", c.inkFaint, 12.5.sp)
                    }
                    LucideIcon("ChevronRight", 20.dp, c.inkFaint)
                }
            }
            item("tiles") {
                Column(Modifier.padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tiles.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { TileCard(it, Modifier.weight(1f)) }
                        }
                    }
                }
            }
            item("spotify") {
                if (spotify.status.connected) {
                    Column(Modifier.padding(bottom = 14.dp)) {
                        AccountHead(
                            "Spotify",
                            spotify.status.problem ?: "Connected as ${spotify.status.name ?: "your account"}",
                            green, { SpotifyIcon(24.dp) },
                            onClick = open(ViewName.SPOTIFY),
                        )
                        if (spotify.playlists.isNotEmpty()) {
                            LazyColumn(
                                Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = spotifyMax),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                items(spotify.playlists, key = { it.id }) { p ->
                                    val sub = "Spotify" + if (p.owner.isNullOrEmpty()) "" else " · ${p.owner}"
                                    PlaylistRow(p.name, sub, open(ViewName.SPOTIFY, p.id)) {
                                        Box(
                                            Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)).background(c.tint.copy(alpha = 0.07f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            val thumb = p.thumb
                                            if (thumb.isNullOrEmpty()) LibIcon("playlist", 28.dp, c.inkDim)
                                            else Artwork(ArtworkUrl.spotifyHiRes(thumb, true), Modifier.fillMaxSize(), radius = 0.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    AccountHead(
                        if (spotify.connecting) "Connecting…" else "Connect Spotify",
                        "See all your Spotify playlists here",
                        green, { SpotifyIcon(24.dp) },
                        Modifier.padding(bottom = 14.dp),
                        enabled = !spotify.connecting,
                        onClick = container::connectSpotify,
                    )
                }
            }
            item("ytmusic") {
                val red = Color(0xFFFF0000)
                if (ytMusic.status.connected) {
                    Column(Modifier.padding(bottom = 14.dp)) {
                        AccountHead(
                            "YouTube Music",
                            ytMusic.status.problem ?: "Connected as ${ytMusic.status.name ?: "your account"}",
                            red, { YtMusicIcon(24.dp) },
                            onClick = open(ViewName.YTMUSIC),
                        )
                        if (ytMusic.playlists.isNotEmpty()) {
                            LazyColumn(
                                Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = spotifyMax),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                items(ytMusic.playlists, key = { it.id }) { p ->
                                    PlaylistRow(p.name, "YouTube Music", open(ViewName.YTMUSIC, p.id)) {
                                        Box(
                                            Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)).background(c.tint.copy(alpha = 0.07f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (p.thumb.isEmpty()) LibIcon("playlist", 28.dp, c.inkDim)
                                            else Artwork(p.thumb, Modifier.fillMaxSize(), radius = 0.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    AccountHead(
                        if (ytMusic.connecting) "Connecting…" else "Connect YouTube Music",
                        "See all your YouTube Music playlists here",
                        red, { YtMusicIcon(24.dp) },
                        Modifier.padding(bottom = 14.dp),
                        enabled = !ytMusic.connecting,
                        onClick = container::connectYtMusic,
                    )
                }
            }
            item("head") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        "YOUR PLAYLISTS",
                        style = TextStyle(color = c.inkFaint, fontSize = 13.sp, lineHeight = 19.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.em),
                    )
                    CreatePill(container)
                }
            }
            val order = reorder.order
            items(order.size, key = { order[it] }) { i ->
                val key = order[i]
                val folder = library.folders.firstOrNull { "folder:${it.id}" == key }
                val playlist = loose.firstOrNull { "playlist:${it.id}" == key }
                val lit = key == reorder.into || key == reorder.dragged
                Row(
                    reorder.row(key).padding(bottom = 2.dp)
                        .background(if (lit) c.tint.copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(12.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (folder != null) {
                        val count = library.playlists.count { it.folderId == folder.id }
                        PlaylistRow(folder.name, "Folder · $count playlists", open(ViewName.FOLDER, folder.id), Modifier.weight(1f)) {
                            Box(
                                Modifier.size(46.dp).background(c.tint.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) { LibIcon("folder", 24.dp, c.inkDim) }
                        }
                    } else if (playlist != null) {
                        val covers = remember(playlist.cover, playlist.artistThumb, playlist.tracks) {
                            playlistCovers(playlist.cover, playlist.artistThumb, playlist.tracks.map { it.thumb })
                        }
                        val n = playlist.tracks.size
                        PlaylistRow(playlist.name, "Playlist · $n song${if (n == 1) "" else "s"}", open(ViewName.PLAYLIST, playlist.id), Modifier.weight(1f)) {
                            PlaylistThumb(covers, 46.dp, 8.dp)
                        }
                    }
                    DragHandle()
                }
            }
            if (library.folders.isEmpty() && loose.isEmpty()) item("empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 22.dp)) {
                    val center = TextStyle(textAlign = TextAlign.Center, lineHeight = 22.sp)
                    BasicText(
                        "No playlists yet",
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        style = center.copy(color = c.inkDim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    )
                    BasicText(
                        "Tap Create to make your first, or import one with a link.",
                        Modifier.fillMaxWidth(),
                        style = center.copy(color = c.inkFaint, fontSize = 13.sp, lineHeight = 19.5.sp),
                    )
                }
            }
        }
        // the sticky foot
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to c.drawer.copy(alpha = 0f), 0.3f to c.drawer))
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FootButton("Settings", "Settings", Modifier.weight(1f), go { ui.openSettings() })
            FootButton("Info", "About", Modifier.weight(1f), go { ui.openFloating(Floating.ABOUT) })
        }
    }
}

@Composable
private fun TileCard(tile: Tile, modifier: Modifier) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val edge = Color(58, 44, 18)
    val look = if (dark) Modifier else Modifier.cssShadow(edge.copy(alpha = 0.07f), 6.dp, 2.dp, 14.dp).cssShadow(edge.copy(alpha = 0.10f), 2.dp, 1.dp, 14.dp)
    Row(
        modifier.then(look)
            .tap(14.dp, if (dark) c.tint.copy(alpha = 0.06f) else c.panel, if (dark) c.tint.copy(alpha = 0.11f) else c.surface, onClick = tile.onClick)
            .then(if (dark) Modifier else Modifier.border(1.dp, edge.copy(alpha = 0.10f), RoundedCornerShape(14.dp)))
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).background(lerp(tile.tint, Color.Black, 0.18f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // lucide names are capitalised, the library's own icons are not
            if (tile.icon[0].isUpperCase()) LucideIcon(tile.icon, 20.dp, Color.White) else LibIcon(tile.icon, 22.dp, Color.White)
        }
        Column(Modifier.weight(1f)) {
            Line(tile.label, c.inkHi, 14.sp, FontWeight.Bold)
            Line(tile.note, c.inkFaint, 11.5.sp)
        }
    }
}

@Composable
private fun AccountHead(title: String, sub: String, tint: Color, mark: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalColors.current
    Row(
        modifier.fillMaxWidth()
            .tap(14.dp, tint.copy(alpha = 0.12f), tint.copy(alpha = 0.22f), enabled, onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape), contentAlignment = Alignment.Center) { mark() }
        Column(Modifier.weight(1f)) {
            Line(title, c.inkHi, 15.sp, FontWeight.SemiBold)
            Line(sub, c.inkFaint, 12.5.sp)
        }
        LucideIcon("ChevronRight", 20.dp, c.inkFaint)
    }
}

@Composable
private fun PlaylistRow(title: String, sub: String, onClick: () -> Unit, modifier: Modifier = Modifier, lead: @Composable () -> Unit) {
    val c = LocalColors.current
    Row(
        modifier.fillMaxWidth()
            .tap(12.dp, Color.Transparent, c.tint.copy(alpha = 0.07f), onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lead()
        Column(Modifier.weight(1f)) {
            Line(title, c.inkHi, 15.sp, FontWeight.SemiBold)
            Line(sub, c.inkFaint, 12.5.sp)
        }
    }
}

@Composable
private fun FootButton(icon: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalColors.current
    val fill = c.tint.copy(alpha = 0.07f)
    Row(
        modifier.tap(12.dp, fill, onClick = onClick).height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).background(c.tint.copy(alpha = 0.10f), RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) { LucideIcon(icon, 17.dp, c.inkHi) }
        BasicText(label, style = TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** components/CreateMenu.tsx, `variant="pill"`: Playlist, Folder and the two imports, in the shared menu. */
@Composable
internal fun CreatePill(container: AppContainer, owner: String = "create-drawer", fill: Color = Color.White, ink: Color = Color.Black) {
    val ui = container.ui
    val bounds = LocalMenuBounds.current
    val density = LocalDensity.current.density
    val spot = remember { arrayOf(Rect.Zero) }

    fun newPlaylist() {
        val suggested = "My Playlist #${container.library.state.value.playlists.size + 1}"
        ui.openDialog(
            DialogRequest(
                title = "New playlist",
                body = "Give your playlist a name.",
                initialValue = suggested,
                placeholder = "Playlist name",
                confirmLabel = "Create",
                onConfirm = { value ->
                    val p = container.library.createPlaylist(value.trim().ifEmpty { suggested })
                    ui.navigate(View(ViewName.PLAYLIST, p.id))
                },
            ),
        )
    }

    fun toggle() {
        if (ui.state.value.contextMenu?.owner == owner) {
            ui.closeContextMenu()
            return
        }
        val items = listOf(
            MenuItem(label = "Playlist", note = "Create a playlist with songs", icon = "ListPlus", action = { newPlaylist() }),
            MenuItem(label = "Folder", note = "Organize your playlists", icon = "Folder", action = { container.collectionPages.askForNewFolder() }),
            MenuItem(label = "Import from Spotify or YouTube", note = "Spotify, YT Music, Mix link or song list", icon = "ClipboardList", action = { container.sharing.askToImportPlaylist() }),
            MenuItem(label = "Import a file", note = ".csv, .txt, .m3u8 or Blutheist .json", icon = "FileUp", action = { container.sharing.importPlaylistFile() }),
        )
        val at = spot[0]
        ui.openContextMenu(maxOf(12f, at.left / density), at.bottom / density + 8f, items, owner = owner)
    }

    Row(
        Modifier
            .onGloballyPositioned { spot[0] = it.boundsInWindow(); bounds?.anchors?.set(owner, spot[0]) }
            .cssShadow(Color.Black.copy(alpha = 0.35f), 30.dp, 10.dp, 24.dp)
            .tap(24.dp, fill, onClick = { toggle() })
            .height(48.dp)
            .padding(start = 20.dp, end = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon("Plus", 20.dp, ink)
        BasicText("Create", style = TextStyle(color = ink, fontSize = 15.sp, lineHeight = 22.5.sp, fontWeight = FontWeight.SemiBold))
    }
}
