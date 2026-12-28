package com.blutheist.music.ui.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.DownloadItem
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.ToastKind
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.Easing
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import java.text.Collator
import kotlin.math.roundToInt

private val Red300 = Color(0xFFFCA5A5)
private val Red400 = Color(0xFFF87171)
private val Green400 = Color(0xFF34D399)

/** views/DownloadsView.tsx. */
@Composable
internal fun DownloadsView(container: AppContainer) {
    val library by container.library.state.collectAsStateWithLifecycle()
    val entries = remember(library.downloads) {
        val order = Collator.getInstance()
        library.downloads.values.sortedWith { a, b -> order.compare(a.track.title, b.track.title) }
    }
    val saved = remember(entries) { entries.filter { it.status == DownloadStatus.DONE }.map { it.track } }
    val failed = entries.count { it.status == DownloadStatus.FAILED }
    val active = entries.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val covers = remember(entries) { entries.map<_, String?> { it.track.thumb } }
    val facts = buildAnnotatedString {
        val f = CollectionPages.collectionFacts(saved)
        append(if (saved.isNotEmpty()) listOfNotNull(f.songs, f.length).joinToString(" \u00b7 ") else "Nothing saved yet")
        if (active > 0) withStyle(SpanStyle(color = if (dark) Color.White else c.inkHi)) { append(" \u00b7 $active on the way") }
        if (failed > 0) withStyle(SpanStyle(color = if (dark) Red300 else c.inkHi)) { append(" \u00b7 $failed couldn't download") }
    }

    fun play(index: Int, shuffle: Boolean = false) {
        if (saved.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(saved, index, "__downloads__")
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 56.dp)) {
        item(key = "hero") {
            WallHero("Download", "Saved for offline", "Downloads", covers, scroll, facts) {
                HeroPlay("Play Downloads", saved.isNotEmpty()) { play(0) }
                HeroRound("Shuffle", "Shuffle", saved.isNotEmpty()) { play(saved.indices.random(), true) }
                // the folder is app-private storage: no file manager can open it yet (the original's own failure message)
                HeroRound("FolderOpen", "Open the downloads folder", true) { container.ui.toast("Couldn't open the downloads folder", ToastKind.ERROR) }
            }
        }
        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
        if (entries.isEmpty()) {
            item(key = "empty") {
                EmptyState("Download", "No downloads yet", body = "Right-click any song and choose \"Download\", or use the download arrow on a song row. Its cover joins the wall above once it starts.")
            }
        }
        items(entries, key = { it.track.id }) { item ->
            val at = saved.indexOfFirst { it.id == item.track.id }
            DownloadRow(container, item, item.track.id == currentId, if (item.status == DownloadStatus.DONE) ({ play(at) }) else null)
        }
    }
}

/** The status sits under the artist: the original's 176 px column would leave a phone no room for the title. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadRow(container: AppContainer, item: DownloadItem, isCurrent: Boolean, onPlay: (() -> Unit)?) {
    val c = LocalColors.current
    val track = item.track
    val density = LocalDensity.current.density
    var rowAt by remember { mutableStateOf(Offset.Zero) }
    val busy = item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp).height(66.dp)
            .onGloballyPositioned { rowAt = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .then(if (isCurrent) Modifier.background(c.inkHi.copy(alpha = 0.07f), RoundedCornerShape(14.dp)) else Modifier)
            .combinedClickable(
                null, null,
                onLongClick = {
                    container.ui.openContextMenu(rowAt.x / density, rowAt.y / density, container.trackActions.downloadMenuItems(track, item.path))
                },
                onClick = { onPlay?.invoke() },
            )
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DownloadCover(item)
        Column(Modifier.weight(1f)) {
            FitText(
                Format.shortTitle(track.title),
                TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
                Modifier.fillMaxWidth(), full = track.title,
            )
            FitText(track.artist, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.fillMaxWidth())
            StatusText(item)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.status == DownloadStatus.FAILED) RowButton("RotateCcw", "Retry download", c.inkDim) { container.downloadFlow.startDownload(track) }
            if (busy) RowButton("X", "Cancel download", Red400) { container.downloadFlow.cancelDownload(track.id) }
            val path = item.path
            if (item.status == DownloadStatus.DONE && !path.isNullOrEmpty()) RowButton("FolderOpen", "Show in folder", c.inkDim) { container.revealPath(path) }
            if (!busy) RowButton("X", "Remove from list", Red400) { container.library.removeDownload(track.id) }
        }
        BasicText(
            if (track.duration > 0) Format.fmtTime(track.duration.toDouble()) else "\u2014",
            style = TextStyle(color = c.inkFaint, fontSize = 12.sp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowButton(icon: String, label: String, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).semantics { contentDescription = label }.combinedClickable(null, null, onClick = onClick),
        Alignment.Center,
    ) { LucideIcon(icon, 16.dp, ink) }
}

@Composable
private fun StatusText(item: DownloadItem) {
    val c = LocalColors.current
    val (text, ink) = when (item.status) {
        DownloadStatus.DOWNLOADING -> "Downloading \u00b7 ${(item.progress * 100).roundToInt()}%" to c.accent
        DownloadStatus.QUEUED -> "Waiting to download" to c.inkDim
        DownloadStatus.FAILED -> "Couldn't download" to Red400
        DownloadStatus.DONE -> "Saved" to c.inkFaint
    }
    BasicText(AnnotatedString(text), style = TextStyle(color = ink, fontSize = 12.sp), maxLines = 1)
}

/** `.dl-cover`: grey until the song is saved, filling with its colour from the bottom as it comes in. */
@Composable
private fun DownloadCover(item: DownloadItem) {
    val c = LocalColors.current
    val pct = (item.progress * 100).roundToInt()
    val downloading = item.status == DownloadStatus.DOWNLOADING
    val fill = animateFloatAsState(if (downloading) pct / 100f else 0f, tween(600, easing = Easing.popIn), label = "fill")
    // grayscale(1) brightness(0.45)
    val grey = remember {
        Paint().apply {
            colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }.apply {
                for (row in 0..2) for (col in 0..2) this[row, col] = this[row, col] * 0.45f
            })
        }
    }
    Box(Modifier.size(52.dp)) {
        Box(
            if (item.status == DownloadStatus.DONE) Modifier
            else Modifier.drawWithContent {
                drawIntoCanvas {
                    it.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), grey)
                    drawContent()
                    it.restore()
                }
            },
        ) { Artwork(item.track.thumb, Modifier.size(52.dp), radius = 8.dp) }
        if (downloading) {
            if (item.track.thumb.isNotEmpty()) Box(
                Modifier.drawWithContent { clipRect(top = size.height * (1f - fill.value)) { this@drawWithContent.drawContent() } },
            ) { Artwork(item.track.thumb, Modifier.size(52.dp), radius = 8.dp) }
            BasicText(
                "$pct%", Modifier.align(Alignment.Center),
                style = TextStyle(color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, shadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), 6f)),
            )
        }
        val badge = when (item.status) {
            DownloadStatus.DONE -> Triple("Check", Green400, Color(0xFF03140D))
            DownloadStatus.FAILED -> Triple("AlertCircle", Red400, Color(0xFF1D0606))
            DownloadStatus.QUEUED -> Triple("Clock3", Color(0xFF52525B), Color.White)
            DownloadStatus.DOWNLOADING -> null
        }
        if (badge != null) Box(
            Modifier.align(Alignment.BottomEnd).offset(5.dp, 5.dp).size(24.dp).background(c.surface, CircleShape)
                .padding(2.5.dp).background(badge.second, CircleShape),
            Alignment.Center,
        ) { LucideIcon(badge.first, 12.dp, badge.third, strokeWidth = 3f) }
    }
}
