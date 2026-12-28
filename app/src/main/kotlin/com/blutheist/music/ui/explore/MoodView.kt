package com.blutheist.music.ui.explore

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.RecordArt
import com.blutheist.music.ui.components.ShelfItemCard
import com.blutheist.music.ui.components.ShelfScroller
import com.blutheist.music.ui.components.ShelfSkeleton
import com.blutheist.music.ui.home.Crate
import com.blutheist.music.ui.search.MoodMemory
import com.blutheist.music.ui.search.moodCoverKey
import com.blutheist.music.ui.search.tone
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.serialization.json.JsonObject

private const val UP_FIRST = 10
private const val WALL_FIRST = 15

/**
 * views/MoodView.tsx: a turntable header that plays the category's own mix, the mix's first songs, its playlists
 * as a crate, its albums as a wall of records and its artists.
 */
@Composable
internal fun MoodView(container: AppContainer, params: String) {
    val c = LocalColors.current
    val mood = remember(params) { MoodMemory.moods?.find { it.params == params } }
    // loaded is false while the page loads; a null page afterwards could not be had
    var page by remember(params) { mutableStateOf(MoodCache.pages[params]?.first) }
    var loaded by remember(params) { mutableStateOf(page != null) }
    var mix by remember(params) { mutableStateOf(MoodCache.mixes[params]?.first.orEmpty()) }
    var mixing by remember(params) { mutableStateOf(false) }
    LaunchedEffect(params) {
        container.ready.await()
        page = loadMoodPage(container, params)
        loaded = true
    }
    val parts = remember(page) { moodItems(page) }
    LaunchedEffect(page) {
        val p = page ?: return@LaunchedEffect
        if (parts.playlists.isEmpty() && parts.songs.isEmpty()) return@LaunchedEffect
        mixing = true
        mix = loadMoodMix(container, params, p, parts.playlists)
        mixing = false
    }
    val saved by container.exploreCovers.state.collectAsState()
    val player = container.player.state.collectAsStateWithLifecycle()
    val ids = remember(mix) { mix.mapTo(HashSet()) { it.id } }
    val playingId by remember { derivedStateOf { player.value.takeIf { it.playing }?.let { it.queue.getOrNull(it.index)?.id } } }
    var touched by remember { mutableStateOf(false) }
    var all by remember(params) { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 48.dp)) {
        item(key = "head") {
            Turntable(
                title = mood?.title ?: page?.string("title").orEmpty(),
                section = mood?.section,
                tone = tone(mood?.color),
                // the page's own link once it's here: Explore's saved one can be a signed link that has since died
                cover = parts.playlists.firstOrNull()?.string("thumb")?.ifEmpty { null }
                    ?: saved.byKey[moodCoverKey(params)]?.covers?.firstOrNull(),
                count = mix.size,
                mixing = mixing,
                spinning = playingId?.let { it in ids } == true,
                onPlay = { container.player.playQueue(mix, 0) },
                onShuffle = {
                    if (!container.player.state.value.shuffle) container.player.toggleShuffle()
                    container.player.playQueue(mix, mix.indices.random())
                },
            )
        }
        if (!loaded) {
            item(key = "skeleton") {
                Column(Modifier.padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(36.dp)) {
                    ShelfSkeleton()
                    ShelfSkeleton()
                }
            }
        } else if (page == null || parts.isEmpty) {
            item(key = "failed") {
                BasicText(
                    "This page couldn't be loaded right now. Try again in a moment.", Modifier.padding(top = 40.dp),
                    style = TextStyle(color = c.inkDim, fontSize = 14.sp),
                )
            }
        } else {
            if (mix.isNotEmpty()) {
                item(key = "upTitle") { SectionHead("Up first in the mix", Modifier.padding(top = 40.dp, bottom = 12.dp)) }
                // one column on the phone: the web page's two columns leave no room for the titles
                val shown = mix.take(UP_FIRST)
                items(shown.size, key = { "up:$it" }) { n ->
                    val t = shown[n]
                    UpRow(container, t, n, t.id == playingId, Modifier.fillMaxWidth()) { container.player.playQueue(mix, n) }
                }
            }
            if (parts.playlists.isNotEmpty()) item(key = "crate") {
                Box(Modifier.padding(top = 40.dp)) { Crate(container, "Playlists", parts.playlists, touched) { touched = true } }
            }
            if (parts.albums.isNotEmpty()) {
                item(key = "albumsTitle") {
                    Row(Modifier.padding(top = 40.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHead("Albums", Modifier.alignByBaseline())
                        BasicText(
                            parts.albums.size.toString(), Modifier.alignByBaseline(),
                            style = TextStyle(color = c.inkFaint, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        )
                    }
                }
                val rows = (if (all) parts.albums else parts.albums.take(WALL_FIRST)).chunked(2)
                itemsIndexed(rows, key = { i, _ -> "wall:$i" }) { _, row ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (a in row) AlbumRecord(container, a, Modifier.weight(1f))
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (parts.albums.size > WALL_FIRST) item(key = "wallMore") {
                    Btn(if (all) "Show fewer" else "Show all ${parts.albums.size}", { all = !all }, Modifier.padding(top = 2.dp), variant = BtnVariant.GLASS)
                }
            }
            if (parts.artists.isNotEmpty()) item(key = "artists") {
                Column(Modifier.padding(top = 40.dp)) {
                    SectionHead("Artists", Modifier.padding(bottom = 16.dp))
                    var touchedArtist by remember { mutableStateOf<String?>(null) }
                    ShelfScroller {
                        itemsIndexed(parts.artists) { _, a ->
                            val id = a.string("id")
                            ShelfItemCard(container, "artist", JsonObject(mapOf("artist" to a)), touchedArtist == id, { touchedArtist = id })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHead(text: String, modifier: Modifier) {
    BasicText(
        text, modifier,
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
    )
}

/** `.uf-row`: number, art, title over artist, length; a tap plays the mix from there. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpRow(container: AppContainer, t: Track, index: Int, playing: Boolean, modifier: Modifier, onPlay: () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    Row(
        modifier.height(60.dp).clip(RoundedCornerShape(10.dp))
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .combinedClickable(
                null, null,
                onLongClick = { container.ui.openContextMenu(at.x / density, at.y / density, container.trackActions.trackMenuItems(t)) },
                onClick = onPlay,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(28.dp), Alignment.CenterEnd) {
            if (playing) EqBars()
            else BasicText((index + 1).toString().padStart(2, '0'), style = TextStyle(color = c.inkFaint, fontSize = 14.sp, fontFeatureSettings = "tnum"))
        }
        Artwork(t.thumb, Modifier.size(44.dp), radius = 6.dp)
        Column(Modifier.weight(1f)) {
            FitText(Format.shortTitle(t.title), TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), Modifier.fillMaxWidth(), full = t.title)
            FitText(t.artist, TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth())
        }
        if (t.duration > 0) {
            BasicText(Format.fmtTime(t.duration.toDouble()), style = TextStyle(color = c.inkFaint, fontSize = 13.sp, fontFeatureSettings = "tnum"), maxLines = 1)
        }
    }
}

/** `.rw-item`: an album's sleeve with its record peeking out. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumRecord(container: AppContainer, album: JsonObject, modifier: Modifier) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    val id = album.string("id")
    val title = album.string("title")
    val artist = album.string("artist")
    val thumb = album.string("thumb")
    Column(
        modifier
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .combinedClickable(
                null, null,
                onLongClick = {
                    container.ui.openContextMenu(
                        at.x / density, at.y / density,
                        container.trackActions.browseMenuItems(BrowseItem("album", id, title, artist, thumb)),
                    )
                },
                onClick = { container.ui.navigate(View(ViewName.ALBUM, id)) },
            ),
    ) {
        RecordArt(thumb, Modifier.fillMaxWidth(0.82f).aspectRatio(1f))
        FitLines(
            Format.shortTitle(title),
            TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
            Modifier.padding(top = 12.dp), full = title,
        )
        FitText(artist, TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth())
    }
}
