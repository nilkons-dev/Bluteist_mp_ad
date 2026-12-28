package com.blutheist.music.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format

/** TrackList.tsx `DownloadBadge`: nothing until a download exists. */
@Composable
fun DownloadBadge(container: AppContainer, id: String) {
    val library by container.library.state.collectAsState()
    val status = library.downloads[id]?.status ?: return
    Box(Modifier.padding(6.dp)) {
        when (status) {
            DownloadStatus.DOWNLOADING -> {
                val turn = rememberInfiniteTransition(label = "dl").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "turn")
                Box(Modifier.graphicsLayer { rotationZ = turn.value }) { LucideIcon("Loader2", 16.dp, LocalColors.current.inkHi) }
            }
            DownloadStatus.DONE -> LucideIcon("Check", 16.dp, Color(0xFF34D399))
            else -> LucideIcon("AlertCircle", 16.dp, Color(0xFFF87171))
        }
    }
}

/**
 * A song row as the phone shows it (`.platform-android .tl-row`): no number, time, like or album column;
 * 60px high, art, title and artist, download badge and ⋯.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    container: AppContainer,
    track: Track,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    height: androidx.compose.ui.unit.Dp = 60.dp,
    menuFor: (Track) -> List<com.blutheist.music.data.MenuItem>,
) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var rowAt by remember { mutableStateOf(Offset.Zero) }
    var moreAt by remember { mutableStateOf(Offset.Zero) }
    // CSS px = dp
    fun menu(at: Offset) = container.ui.openContextMenu(at.x / density, at.y / density, menuFor(track))
    Row(
        Modifier.fillMaxWidth().height(height)
            .onGloballyPositioned { rowAt = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .then(if (isCurrent) Modifier.background(c.tint.copy(alpha = 0.07f), RoundedCornerShape(12.dp)) else Modifier)
            .combinedClickable(null, null, onLongClick = { menu(rowAt) }, onClick = onPlay),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(track.thumb, Modifier.size(52.dp), radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (track.explicit == true) ExplicitBadge()
                FitText(
                    Format.shortTitle(track.title),
                    TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
                    Modifier.weight(1f), full = track.title,
                )
            }
            FitText(track.artist, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
        }
        Row(Modifier.widthIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            DownloadBadge(container, track.id)
            Box(
                Modifier.size(44.dp).onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                    .combinedClickable(null, null, onClickLabel = "More options", onClick = { menu(moreAt) }),
                Alignment.Center,
            ) { LucideIcon("MoreHorizontal", 16.dp, c.inkFaint) }
        }
    }
}

/**
 * TrackList.tsx inside a screen's LazyColumn. The caller reads the player's current id and shows
 * `EmptyState("Play", …)` for an empty list. The phone hides the header row.
 */
fun LazyListScope.trackList(
    container: AppContainer,
    tracks: List<Track>,
    currentId: String?,
    from: String? = null,
    menuFor: (Track) -> List<com.blutheist.music.data.MenuItem> = { container.trackActions.trackMenuItems(it) },
    onPlay: (Int) -> Unit = { container.player.playQueue(tracks, it, from) },
) {
    itemsIndexed(tracks, key = { i, t -> "${t.id}-$i" }) { i, track ->
        Column {
            TrackRow(container, track, track.id == currentId, { onPlay(i) }, menuFor = menuFor)
            // hairline, inset to the title column
            if (i < tracks.size - 1) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(LocalColors.current.inkHi.copy(alpha = 0.05f)))
        }
    }
}
