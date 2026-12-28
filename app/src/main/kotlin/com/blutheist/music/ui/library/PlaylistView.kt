package com.blutheist.music.ui.library

import com.blutheist.music.ui.components.rememberDragReorder
import com.blutheist.music.ui.components.DragHandle
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.TrackRow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.delay

/** views/PlaylistView.tsx as the phone shows it. Rows move through their menu; drag-reorder is not ported. */
@Composable
internal fun PlaylistView(container: AppContainer, playlistId: String) {
    val library by container.library.state.collectAsStateWithLifecycle()
    val playlist = library.playlists.firstOrNull { it.id == playlistId }
    if (playlist == null) {
        EmptyState(
            "ListMusic", "This playlist no longer exists", Modifier.padding(top = 40.dp),
            body = "It may have been deleted. Head back to your playlists to find the rest.",
        )
        return
    }
    val tracks = playlist.tracks
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val density = LocalDensity.current.density
    val onDevice = container.devicePlaylists.staysOnDevice(playlist)
    // keys stay with the song (id and which copy), so a moved row moves rather than being made anew
    val keys = remember(tracks) {
        val copies = HashMap<String, Int>()
        tracks.map { t ->
            val n = copies[t.id] ?: 0
            copies[t.id] = n + 1
            "${t.id}#$n"
        }
    }
    // useWarmTracks: the first songs are resolved ahead, after the page has drawn
    val warmKey = remember(tracks) { tracks.take(12).joinToString(",") { it.id } }
    LaunchedEffect(warmKey) {
        delay(250)
        container.playback.prewarmStreams(tracks, 12, front = true)
    }
    val covers = remember(playlist) { listOf(playlist.cover ?: playlist.artistThumb) + tracks.map { it.thumb } }
    val strong = if (dark) Color.White else c.inkHi
    val facts = remember(playlist, strong) {
        val f = CollectionPages.collectionFacts(tracks)
        val local = tracks.count { container.devicePlaylists.isLocalSong(it) }
        buildAnnotatedString {
            append(if (tracks.isEmpty()) "No songs yet" else listOfNotNull(f.songs, f.length).joinToString(" \u00b7 "))
            f.topArtist?.let {
                append(" \u00b7 Top artist: ")
                withStyle(SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)) { append(it.name) }
            }
            if (local > 0) {
                val note = if (onDevice) "All its songs are from this computer, so it stays here and doesn't sync."
                else (if (local == 1) "1 song is" else "$local songs are") + " from this computer and " +
                    (if (local == 1) "stays" else "stay") + " on this device. The rest of the playlist syncs."
                withStyle(SpanStyle(color = strong.copy(alpha = if (dark) 0.6f else 0.72f), fontSize = 13.sp)) { append("\n" + note) }
            }
        }
    }

    val byKey = remember(keys) { keys.zip(tracks).toMap() }
    val reorder = rememberDragReorder(list, keys) { from, to -> container.library.moveInPlaylist(playlistId, from, to) }
    val handleWidth = 54f * density

    fun play(shuffle: Boolean) {
        if (tracks.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(tracks, if (shuffle) tracks.indices.random() else 0, playlistId)
    }

    fun openHeaderMenu(x: Float, y: Float) {
        val (rename, delete) = container.trackActions.playlistHeaderItems(playlist)
        container.ui.openContextMenu(
            x, y,
            listOf(
                com.blutheist.music.data.MenuItem(label = "Add all to queue", icon = "ListPlus", action = {
                    container.player.addToQueue(tracks)
                    container.ui.toast("Playlist added to queue")
                }),
                com.blutheist.music.data.MenuItem(label = "Download all", icon = "Download", action = { container.downloadFlow.downloadAll(tracks, "\"${playlist.name}\"") }),
                com.blutheist.music.data.MenuItem(label = "Export playlist", icon = "FileDown", action = { container.sharing.exportPlaylist(playlist.name, tracks) }),
                rename.copy(separatorBefore = true),
                delete,
            ),
        )
    }

    LazyColumn(Modifier.fillMaxSize().then(reorder.handles(handleWidth)), state = list, contentPadding = PaddingValues(bottom = 56.dp)) {
        item(key = "hero") {
            var moreAt by remember { mutableStateOf(Offset.Zero) }
            WallHero(
                if (onDevice) "HardDrive" else "ListMusic", if (onDevice) "On this device" else "Your playlist",
                playlist.name, covers, scroll, facts,
            ) {
                // not dimmed when empty: grey buttons made new playlists look broken
                HeroPlay("Play ${playlist.name}", true) { play(false) }
                HeroRound("Shuffle", "Shuffle", true) { play(true) }
                Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                    HeroRound("MoreHorizontal", "More options", true) { openHeaderMenu(moreAt.x / density, moreAt.y / density) }
                }
            }
        }
        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
        if (tracks.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    "ListMusic", "Let's find something for your playlist",
                    body = "Search for songs you love, or browse Explore to discover something new, then right-click any song to add it here. Its cover joins the wall above.",
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Btn("Search for songs", {
                                container.ui.navigate(View(ViewName.HOME))
                                container.shellNav.mobile.wantSearch(true)
                            }, variant = BtnVariant.WHITE)
                            Btn("Browse Explore", { container.ui.navigate(View(ViewName.EXPLORE)) })
                        }
                    },
                )
            }
        }
        val order = reorder.order
        items(order.size, key = { order[it] }) { i ->
            val track = byKey[order[i]] ?: return@items
            Column(reorder.row(order[i]).then(if (order[i] == reorder.dragged) Modifier.background(c.base) else Modifier).padding(horizontal = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                TrackRow(container, track, track.id == currentId, { container.player.playQueue(tracks, keys.indexOf(order[i]).coerceAtLeast(0), playlistId) }, 64.dp) {
                    container.trackActions.playlistMenuItems(playlist, it)
                }
                }
                if (tracks.size > 1) DragHandle()
                }
                if (i < tracks.size - 1) Box(Modifier.padding(start = 112.dp, end = 12.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
            }
        }
    }
}
