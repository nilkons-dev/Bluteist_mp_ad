package com.blutheist.music.ui.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.RecentItem
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.ProximitySnap
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private val TypeWord = Regex("^(artist|album|single|ep|playlist|song)\\s*\u2022\\s*", RegexOption.IGNORE_CASE)

/** The rows run edge to edge (margin 0 -14px; padding 0 14px) so a swipe isn't cut at the page gutter. */
private fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val side = 14.dp.roundToPx()
    val wide = constraints.maxWidth + 2 * side
    val placed = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placed.height) { placed.place(-side, 0) }
}

/** A tap, and a hold that opens [menu] at the middle of the thing held. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.held(container: AppContainer, menu: () -> List<MenuItem>, onClick: () -> Unit): Modifier {
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
        .combinedClickable(
            null, null,
            onLongClick = { container.ui.openContextMenu(at.x / density, at.y / density, menu()) },
            onClick = onClick,
        )
}

@Composable
private fun Modifier.recentTile(radius: Int): Modifier {
    val c = LocalColors.current
    val shape = RoundedCornerShape(radius.dp)
    return if (LocalAppearance.current.dark) {
        clip(shape).background(c.inkHi.copy(alpha = 0.04f), shape)
    } else {
        cssShadow(Color(58, 44, 18).copy(alpha = 0.1f), 2.dp, 1.dp, radius.dp)
            .background(c.surface, shape).border(1.dp, Color(58, 44, 18).copy(alpha = 0.1f), shape).clip(shape)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Header(title: String, onClear: () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f), style = TextStyle(color = c.inkHi, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp))
        BasicText("Clear all", Modifier.combinedClickable(null, null, onClick = onClear), style = TextStyle(color = c.inkFaint, fontSize = 12.sp))
    }
}

/** Songs, artists, albums and playlists you opened from search, one tap away. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentlyOpened(container: AppContainer, items: List<RecentItem>) {
    val c = LocalColors.current
    fun open(item: RecentItem) {
        val name = when (item.kind) {
            "song" -> null
            "artist" -> ViewName.ARTIST
            "album" -> ViewName.ALBUM
            else -> ViewName.YTPLAYLIST
        }
        val track = item.track
        if (name != null) container.ui.navigate(View(name, item.id))
        else if (track != null) container.player.playQueue(listOf(track), 0)
    }
    fun menu(item: RecentItem): List<MenuItem> {
        val track = item.track
        val base = if (item.kind == "song") {
            if (track != null) container.trackActions.trackMenuItems(track) else emptyList()
        } else {
            container.trackActions.browseMenuItems(BrowseItem(item.kind, item.id, item.title, item.subtitle, item.thumb))
        }
        return base + MenuItem(
            label = "Remove from recently opened", icon = "X", separatorBefore = true,
            action = { container.recentItems.remove(item.kind, item.id) },
        )
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Header("Recently opened") { container.recentItems.clear() }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tile = min(maxWidth * 0.46f, 188.dp)
            val strip = rememberScrollState()
            val step = with(LocalDensity.current) { (tile + 10.dp).toPx() }
            ProximitySnap(strip, { strip.value.toFloat() }, step)
            Row(
                Modifier.bleed().horizontalScroll(strip).padding(start = 14.dp, end = 14.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (column in RecentColumns.of(items.size)) {
                    Column(Modifier.width(tile), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in column) {
                            val item = items[i]
                            Row(
                                Modifier.fillMaxWidth().height(64.dp).recentTile(8).held(container, { menu(item) }, { open(item) }),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                val artist = item.kind == "artist"
                                Artwork(
                                    item.thumb,
                                    if (artist) Modifier.size(64.dp).scale(0.8f).clip(CircleShape) else Modifier.size(64.dp),
                                    radius = if (artist) 32.dp else 0.dp,
                                )
                                val kind = when (item.kind) { "song" -> "Song"; "artist" -> "Artist"; "album" -> "Album"; else -> "Playlist" }
                                val rest = item.subtitle.replaceFirst(TypeWord, "")
                                Column(Modifier.weight(1f)) {
                                    FitLines(
                                        item.title,
                                        style = TextStyle(color = c.inkHi, fontSize = 13.sp, lineHeight = 16.9.sp, fontWeight = FontWeight.Medium),
                                    )
                                    BasicText(
                                        if (item.subtitle.isEmpty()) kind else "$kind \u00B7 $rest",
                                        Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(color = c.inkFaint, fontSize = 12.sp),
                                    )
                                }
                                Box(
                                    Modifier.padding(end = 6.dp).size(26.dp)
                                        .semantics { contentDescription = "Remove \"${item.title}\" from recently opened" }
                                        .combinedClickable(null, null, onClick = { container.recentItems.remove(item.kind, item.id) }),
                                    contentAlignment = Alignment.Center,
                                ) { LucideIcon("X", 14.dp, c.inkFaint) }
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
fun RecentSearches(container: AppContainer, searches: List<String>) {
    val c = LocalColors.current
    fun run(q: String) {
        container.ui.setSearchQuery(q)
        container.recents.pushSearch(q)
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Header("Recent searches") { container.recents.clearSearches() }
        Row(
            Modifier.bleed().horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (column in RecentColumns.of(searches.size)) {
                Column(Modifier.width(IntrinsicSize.Max), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (i in column) {
                        val q = searches[i]
                        Row(
                            Modifier.fillMaxWidth().height(38.dp).recentTile(19)
                                .held(
                                    container,
                                    {
                                        listOf(
                                            MenuItem(label = "Search \"$q\"", icon = "Search", action = { run(q) }),
                                            MenuItem(
                                                label = "Remove from recent searches", icon = "X", separatorBefore = true,
                                                action = { container.recents.removeSearch(q) },
                                            ),
                                        )
                                    },
                                    { run(q) },
                                )
                                .padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            BasicText(q, Modifier.weight(1f), style = TextStyle(color = c.ink, fontSize = 13.sp), maxLines = 1, softWrap = false)
                            Box(
                                Modifier.size(20.dp).semantics { contentDescription = "Remove \"$q\" from recent searches" }
                                    .combinedClickable(null, null, onClick = { container.recents.removeSearch(q) }),
                                contentAlignment = Alignment.Center,
                            ) { LucideIcon("X", 12.dp, c.inkGhost) }
                        }
                    }
                }
            }
        }
    }
}
