package com.blutheist.music.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format

/** views/FolderView.tsx. Dropping a playlist or album on the page is not ported. */
@Composable
internal fun FolderView(container: AppContainer, folderId: String) {
    val library by container.library.state.collectAsStateWithLifecycle()
    val folder = library.folders.firstOrNull { it.id == folderId }
    if (folder == null) {
        EmptyState(
            "FolderX", "This folder isn't here anymore",
            body = "It was deleted, here or on another device. Its playlists are back in Your Library.",
            action = { Btn("Open Your Library", { container.ui.navigate(View(ViewName.LIBRARY)) }, variant = BtnVariant.WHITE) },
        )
        return
    }
    val inside = library.playlists.filter { it.folderId == folder.id }
    val others = library.playlists.filter { it.folderId != folder.id }
    val tracks = remember(inside) { inside.flatMap { it.tracks } }
    val covers = remember(inside) { inside.flatMap { p -> listOf(p.cover ?: p.artistThumb) + p.tracks.map { it.thumb } } }
    val facts = remember(inside) {
        val f = CollectionPages.collectionFacts(tracks)
        listOfNotNull(Format.plural(inside.size, "playlist", "playlists"), if (tracks.isEmpty()) null else f.songs, f.length).joinToString(" \u00b7 ")
    }
    var touched by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val c = LocalColors.current
    val density = LocalDensity.current.density

    fun play(shuffle: Boolean) {
        if (tracks.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(tracks, if (shuffle) tracks.indices.random() else 0, folder.id)
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 64.dp)) {
        item(key = "hero") {
            var moreAt by remember { mutableStateOf(Offset.Zero) }
            WallHero("Folder", "Folder", folder.name, covers, scroll, AnnotatedString(facts)) {
                HeroPlay("Play ${folder.name}", tracks.isNotEmpty()) { play(false) }
                HeroRound("Shuffle", "Shuffle", tracks.isNotEmpty()) { play(true) }
                Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                    HeroRound("MoreHorizontal", "Folder options", true) {
                        container.ui.openContextMenu(
                            moreAt.x / density, moreAt.y / density,
                            // deleted from its own page: back to Your Library, where its playlists now are
                            container.collectionPages.folderMenuItems(folder) { container.ui.navigate(View(ViewName.LIBRARY)) },
                        )
                    }
                }
            }
        }
        item(key = "gap") { Spacer(Modifier.height(32.dp)) }
        if (inside.isNotEmpty()) {
            stackRows("inside", inside.map { p -> playlistEntry(container, p, touched) { touched = it } })
        } else {
            item(key = "empty") { EmptyBox(if (others.isEmpty()) "Drag a playlist or an album here, or make a playlist first." else "Add your playlists below, or drag one here.") }
        }
        if (others.isNotEmpty()) {
            item(key = "add") {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 48.dp, bottom = 16.dp)) {
                    BasicText("Add playlists", style = TextStyle(color = c.inkHi, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em))
                    BasicText(
                        if (inside.isEmpty()) "Pick the playlists this folder keeps." else "More of yours to keep in this folder.",
                        Modifier.padding(top = 4.dp), style = TextStyle(color = c.inkDim, fontSize = 13.5.sp),
                    )
                }
            }
            items(others, key = { "other:${it.id}" }) { p ->
                val elsewhere = p.folderId?.let { id -> library.folders.firstOrNull { it.id == id }?.name }
                OtherRow(p, elsewhere, folder.name) { container.library.setPlaylistFolder(p.id, folder.id) }
            }
        }
    }
}

/** The dashed box of a folder with nothing in it. */
@Composable
private fun EmptyBox(body: String) {
    val c = LocalColors.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).drawBehind {
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            drawRoundRect(c.inkHi.copy(alpha = 0.15f), cornerRadius = CornerRadius(16.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = dash))
        }.padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText("Nothing in here yet", style = TextStyle(color = c.inkHi, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
        BasicText(body, Modifier.padding(top = 4.dp), style = TextStyle(color = c.inkDim, fontSize = 14.sp, textAlign = TextAlign.Center))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OtherRow(p: Playlist, elsewhere: String?, folderName: String, onAdd: () -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(p.cover ?: p.artistThumb ?: p.tracks.firstOrNull()?.thumb, Modifier.size(44.dp), radius = 6.dp)
        Column(Modifier.weight(1f)) {
            FitText(p.name, TextStyle(color = c.inkHi, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), Modifier.fillMaxWidth())
            BasicText(
                if (elsewhere != null) "In \u201c$elsewhere\u201d" else Format.plural(p.tracks.size, "song", "songs"),
                style = TextStyle(color = c.inkDim, fontSize = 12.5.sp),
            )
        }
        Row(
            Modifier.height(36.dp).border(1.dp, c.inkHi.copy(alpha = 0.15f), CircleShape)
                .semantics { contentDescription = "Add ${p.name} to $folderName" }
                .combinedClickable(null, null, onClick = onAdd).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LucideIcon("Plus", 16.dp, c.inkHi)
            BasicText("Add", style = TextStyle(color = c.inkHi, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}
