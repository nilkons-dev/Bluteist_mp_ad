package com.blutheist.music.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** mobile/QuickPicks.tsx: pages of four song rows that swipe sideways. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuickPicks(container: AppContainer, tracks: List<Track>, subtitle: String) {
    if (tracks.size < 4) return
    val c = LocalColors.current
    val now by remember {
        container.player.state.map { it.queue.getOrNull(it.index)?.id to it.playing }.distinctUntilChanged()
    }.collectAsState(null to false)
    Column(Modifier.fillMaxWidth().slideUpOnce()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                BasicText("Quick picks", style = TextStyle(color = c.inkHi, fontSize = 21.sp, lineHeight = 24.15.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em))
                BasicText(subtitle, Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkFaint, fontSize = 13.sp))
            }
            Row(
                Modifier.height(38.dp).press(0.97f) { container.player.playQueue(tracks, 0, "home") }
                    .background(c.inkHi, CircleShape).padding(start = 14.dp, end = 16.dp)
                    .semantics { contentDescription = "Play all" },
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                LucideIcon("Play", 18.dp, c.onPrimary, fill = c.onPrimary)
                BasicText("Play", style = TextStyle(color = c.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold))
            }
        }
        val state = rememberLazyListState()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val column = maxWidth - 30.dp
            LazyRow(
                // margin 0 -gutter; padding 0 gutter
                Modifier.layout { measurable, constraints ->
                    val g = 14.dp.roundToPx()
                    val p = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * g, maxWidth = constraints.maxWidth + 2 * g))
                    layout(constraints.maxWidth, p.height) { p.place(-g, 0) }
                },
                state = state,
                flingBehavior = rememberSnapFlingBehavior(state),
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(tracks.chunked(4)) { n, rows ->
                    Column(Modifier.width(column), Arrangement.spacedBy(2.dp)) {
                        rows.forEachIndexed { r, t ->
                            val current = t.id == now.first
                            QuickRow(container, t, current, current && now.second) {
                                if (current) container.player.toggle() else container.player.playQueue(tracks, n * 4 + r, "home")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickRow(container: AppContainer, track: Track, current: Boolean, playing: Boolean, onPlay: () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var centre by remember { mutableStateOf(Offset.Zero) }
    var more by remember { mutableStateOf(Offset.Zero) }
    Row(
        Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(12.dp))
            .onGloballyPositioned { centre = it.boundsInWindow().center }
            .combinedClickable(
                null, null,
                onLongClick = { container.ui.openContextMenu(centre.x / density, centre.y / density, container.trackActions.trackMenuItems(track)) },
                onClick = onPlay,
            ),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(c.inkHi.copy(alpha = 0.07f))) {
            Artwork(track.thumb, Modifier.fillMaxSize(), radius = 10.dp)
            if (current && playing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.36f)), Alignment.Center) { EqBars(color = Color.White) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (track.explicit == true) ExplicitBadge()
                FitText(
                    Format.shortTitle(track.title),
                    TextStyle(color = if (current) c.accent else c.inkHi, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
                    Modifier.weight(1f), full = track.title,
                )
            }
            FitText(track.artist, TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth())
        }
        Box(
            Modifier.size(40.dp, 44.dp)
                .onGloballyPositioned { more = it.boundsInWindow().bottomLeft }
                .press(0.94f) { container.ui.openContextMenu(more.x / density, more.y / density, container.trackActions.trackMenuItems(track)) }
                .semantics { contentDescription = "More options" },
            Alignment.Center,
        ) { LucideIcon("MoreHorizontal", 20.dp, c.inkFaint) }
    }
}
