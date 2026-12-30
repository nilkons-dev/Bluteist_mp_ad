package com.blutheist.music.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.covers.playlistCovers
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.components.ProximitySnap
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors

private class Door(val key: String, val label: String, val icon: String, val from: Color, val to: Color, val view: View)

/** mobile/HomeShortcuts.tsx: four fixed doors, then every playlist in a two-row strip that scrolls sideways. */
@Composable
fun HomeShortcuts(container: AppContainer) {
    val c = LocalColors.current
    val library by container.library.state.collectAsStateWithLifecycle()
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    val ytMusic by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val downloaded = remember(library.downloads) { library.downloads.values.count { it.status == DownloadStatus.DONE } }
    val doors = listOf(
        Door("liked", "Liked Songs", "Heart", Color(0xFF4B3FE0), Color(0xFF9EA3FF), View(ViewName.LIBRARY, "liked")),
        Door("downloads", if (downloaded > 0) "Downloads · $downloaded" else "Downloads", "Download", Color(0xFF0F8F5F), Color(0xFF53D6A0), View(ViewName.DOWNLOADS)),
        Door("replay", "Encore", "Sparkles", Color(0xFF7A3FE0), Color(0xFFE08FFF), View(ViewName.REPLAY)),
        Door("explore", "Explore", "Compass", Color(0xFF1F78D9), Color(0xFF6FD0FF), View(ViewName.EXPLORE)),
    )
    val mine = remember(library.playlists) {
        library.playlists.filter { it.folderId.isNullOrEmpty() }
            .sortedWith(compareByDescending<com.blutheist.music.data.Playlist> { it.pinned == true }.thenByDescending { it.createdAt })
    }
    val theirs = if (spotify.status.connected) spotify.playlists else emptyList()
    val tube = if (ytMusic.status.connected) ytMusic.playlists else emptyList()
    val count = mine.size + theirs.size + tube.size

    Column(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (pair in doors.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in pair) ShortcutTile(d.label, Modifier.weight(1f), { container.ui.navigate(d.view) }) {
                    Box(Modifier.size(56.dp).gradient(135f, 0f to d.from, 1f to d.to), Alignment.Center) {
                        LucideIcon(d.icon, 20.dp, Color.White, fill = if (d.key == "liked") Color.White else null)
                    }
                }
            }
        }
        if (count == 0) return@Column
        Row(Modifier.padding(start = 2.dp, top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val head = TextStyle(color = c.inkDim, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.06.em)
            BasicText("YOUR PLAYLISTS", Modifier.alignByBaseline(), style = head)
            BasicText("$count", Modifier.alignByBaseline(), style = head.copy(color = c.inkFaint, fontWeight = FontWeight.SemiBold))
        }
        val rows = if (count <= 2) 1 else 2
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // two columns fill the page; the strip runs 12 dp past its right edge
            val column = (maxWidth - 8.dp) / 2
            val grid = rememberLazyGridState()
            val step = with(LocalDensity.current) { (column + 8.dp).toPx() }
            ProximitySnap(grid, { grid.firstVisibleItemScrollOffset.toFloat() }, step)
            LazyHorizontalGrid(
                GridCells.Fixed(rows),
                Modifier.height(if (rows == 1) 56.dp else 120.dp).layout { measurable, constraints ->
                    val extra = 12.dp.roundToPx()
                    val w = constraints.maxWidth + extra
                    val p = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                    layout(constraints.maxWidth, p.height) { p.place(0, 0) }
                },
                state = grid,
                contentPadding = PaddingValues(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(mine, key = { it.id }) { p ->
                    val covers = remember(p.cover, p.artistThumb, p.tracks) { playlistCovers(p.cover, p.artistThumb, p.tracks.map { it.thumb }) }
                    ShortcutTile(p.name, Modifier.width(column), { container.ui.navigate(View(ViewName.PLAYLIST, p.id)) }) {
                        PlaylistThumb(covers, 56.dp, 0.dp)
                    }
                }
                items(theirs, key = { "sp:" + it.id }) { p ->
                    ShortcutTile(p.name, Modifier.width(column), { container.ui.navigate(View(ViewName.SPOTIFY, p.id)) }) {
                        Box(Modifier.size(56.dp).background(Color(0xFF1B1B1F)), Alignment.Center) {
                            val thumb = p.thumb
                            if (thumb.isNullOrEmpty()) SpotifyIcon(24.dp) else Artwork(thumb, Modifier.fillMaxSize(), radius = 0.dp)
                            Box(Modifier.align(Alignment.BottomEnd).padding(3.dp).size(16.dp).clip(CircleShape).background(Color.Black)) {
                                SpotifyIcon(16.dp)
                            }
                        }
                    }
                }
                items(tube, key = { "yt:" + it.id }) { p ->
                    ShortcutTile(p.name, Modifier.width(column), { container.ui.navigate(View(ViewName.YTMUSIC, p.id)) }) {
                        Box(Modifier.size(56.dp).background(Color(0xFF1B1B1F)), Alignment.Center) {
                            if (p.thumb.isEmpty()) YtMusicIcon(24.dp) else Artwork(p.thumb, Modifier.fillMaxSize(), radius = 0.dp)
                            Box(Modifier.align(Alignment.BottomEnd).padding(3.dp).size(16.dp)) { YtMusicIcon(16.dp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutTile(label: String, modifier: Modifier, onClick: () -> Unit, cover: @Composable () -> Unit) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    Row(
        modifier.height(56.dp)
            .graphicsLayer {
                val s = if (down) 0.97f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(8.dp))
            .background(c.inkHi.copy(alpha = if (down) 0.16f else 0.09f))
            .clickable(source, null, onClick = onClick)
            .padding(end = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        cover()
        BasicText(
            label, Modifier.weight(1f),
            style = TextStyle(color = c.inkHi, fontSize = 13.5.sp, lineHeight = 16.2.sp, fontWeight = FontWeight.Bold),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
