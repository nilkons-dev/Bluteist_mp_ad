package com.blutheist.music.ui.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.ExplicitBadge
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.launch

@Composable
private fun TopHeading() {
    BasicText(
        "Top result",
        Modifier.padding(top = 12.dp, bottom = 16.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    )
}

/** The card itself: tap, and hold for [menu]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopCard(container: AppContainer, menu: () -> List<MenuItem>, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .background(c.inkHi.copy(alpha = 0.04f), RoundedCornerShape(12.dp))
            .combinedClickable(
                null, null,
                onLongClick = {
                    val items = menu()
                    if (items.isNotEmpty()) container.ui.openContextMenu(at.x / density, at.y / density, items)
                },
                onClick = onClick,
            )
            .padding(16.dp),
    ) { content() }
}

/** `TopResultCard`: the promoted song, with Play and Playlist under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopSongCard(container: AppContainer, song: Track, onPlay: () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var more by remember { mutableStateOf(Offset.Zero) }
    Column(Modifier.fillMaxWidth()) {
        TopHeading()
        TopCard(container, { container.trackActions.trackMenuItems(song) }, onPlay) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(song.thumb, Modifier.size(72.dp), radius = 10.dp)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (song.explicit == true) ExplicitBadge()
                        BasicText(
                            song.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = TextStyle(color = c.inkHi, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
                        )
                    }
                    BasicText(
                        song.artist, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = c.inkDim, fontSize = 13.5.sp),
                    )
                }
                Box(
                    Modifier.size(36.dp)
                        .onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                        .semantics { contentDescription = "More options" }
                        .combinedClickable(null, null, onClick = {
                            container.ui.openContextMenu(more.x / density, more.y / density, container.trackActions.trackMenuItems(song))
                        }),
                    contentAlignment = Alignment.Center,
                ) { LucideIcon("MoreVertical", 20.dp, c.inkFaint) }
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Play", "Play", filled = true, onClick = onPlay)
            OutlineButton("ListPlus", "Playlist", filled = false) { container.ui.navigate(View(ViewName.PLAYLISTS)) }
        }
    }
}

@Composable
internal fun OutlineButton(icon: String, label: String, filled: Boolean, iconTint: Color? = null, onClick: () -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.press(0.98f, onClick = onClick).height(36.dp)
            .border(1.dp, c.inkHi.copy(alpha = 0.25f), CircleShape).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val tint = iconTint ?: c.inkHi
        LucideIcon(icon, 16.dp, tint, fill = if (filled) tint else null)
        BasicText(label, style = TextStyle(color = c.inkHi, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** `TopBrowseCard`: the promoted artist, album or playlist; open it, or play an album or playlist straight away. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopBrowseCard(container: AppContainer, item: BrowseItem, onOpened: () -> Unit) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
    val artist = item.type == "artist"
    fun open() {
        onOpened()
        val name = when {
            artist -> ViewName.ARTIST
            item.type == "album" -> ViewName.ALBUM
            item.type == "podcast" -> ViewName.PODCAST
            else -> ViewName.YTPLAYLIST
        }
        container.ui.navigate(View(name, item.browseId))
    }
    Column(Modifier.fillMaxWidth()) {
        TopHeading()
        TopCard(container, { container.trackActions.browseMenuItems(item) }, ::open) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val shape = if (artist) CircleShape else RoundedCornerShape(10.dp)
                Artwork(item.thumb, Modifier.size(72.dp).clip(shape), radius = if (artist) 36.dp else 10.dp)
                Column(Modifier.weight(1f)) {
                    BasicText(
                        item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = c.inkHi, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
                    )
                    val fallback = when (item.type) { "album" -> "Album"; "artist" -> "Artist"; "playlist" -> "Playlist"; "podcast" -> "Podcast"; else -> "More" }
                    BasicText(
                        item.subtitle?.takeIf { it.isNotEmpty() } ?: fallback, Modifier.padding(top = 2.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = c.inkDim, fontSize = 13.sp),
                    )
                }
                if (!artist && item.type != "podcast") {
                    Box(
                        Modifier.size(44.dp)
                            .semantics { contentDescription = "Play ${item.title}" }
                            .cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, 22.dp)
                            .background(c.primary, CircleShape)
                            .combinedClickable(null, null, onClick = {
                                onOpened()
                                scope.launch {
                                    if (item.type == "album") container.collections.playAlbum(item.browseId)
                                    else container.collections.playPlaylist(item.browseId)
                                }
                            }),
                        contentAlignment = Alignment.Center,
                    ) { LucideIcon("Play", 16.dp, c.onPrimary, Modifier.padding(start = 2.dp), fill = c.onPrimary) }
                }
            }
        }
    }
}
