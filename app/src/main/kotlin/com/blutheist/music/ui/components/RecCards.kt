package com.blutheist.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.MenuSubject
import com.blutheist.music.data.TrackJson
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.recs.Recs
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.shelfCardWidth
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** components/recCards.tsx: the personalized Home feed's cards. Items and sources are `buildHomeSections`' JSON. */
private val PASTELS = listOf(
    0xFFA7BAF5 to 0xFF8EA7EF, 0xFFC99BF2 to 0xFFB57FEE, 0xFFF2A98E to 0xFFEC9377, 0xFFA9E3C3 to 0xFF8FD7AE,
    0xFFD8E07C to 0xFFCBD45F, 0xFFF3B8CF to 0xFFEDA0BD, 0xFFF0CF8E to 0xFFE9BD6E, 0xFF9FD8F0 to 0xFF7FC7E8,
)
private val OnPastel = Color.Black.copy(alpha = 0.82f)

private fun JsonObject.trackList(): List<Track> = (this["tracks"] as? JsonArray).orEmpty()
    .mapNotNull { TrackJson.decode(it) }

@Composable
private fun rememberPastel(id: String): Pair<Color, Color> = remember(id) {
    val (a, b) = PASTELS[Recs.pastelIndex(id)]
    Color(a) to Color(b)
}

/** A CSS `linear-gradient(<deg>deg, …)` over the box it fills. */
internal fun Modifier.gradient(degrees: Float, vararg stops: Pair<Float, Color>): Modifier = drawBehind {
    val rad = Math.toRadians(degrees.toDouble())
    val x = kotlin.math.sin(rad).toFloat()
    val y = -kotlin.math.cos(rad).toFloat()
    val half = (kotlin.math.abs(size.width * x) + kotlin.math.abs(size.height * y)) / 2f
    val mid = Offset(size.width / 2f, size.height / 2f)
    val along = Offset(x * half, y * half)
    drawRect(Brush.linearGradient(*stops, start = mid - along, end = mid + along))
}

/** A Home song's menu: the usual song actions, then "Not interested". */
fun homeTrackMenu(container: AppContainer, track: Track): List<MenuItem> = container.trackActions.trackMenuItems(track) + MenuItem(
    label = "Not interested",
    icon = "EyeOff",
    separatorBefore = true,
    action = {
        container.homeEngagement.hide(track)
        container.ui.toast("Hidden from Home: ${Format.shortTitle(track.title)}")
    },
)

/** The ⋯ menu of a mix / radio card: what can be done with the whole source. */
private fun sourceMenu(container: AppContainer, name: String, thumb: String, source: JsonObject): List<MenuItem> {
    val type = source.str("type").orEmpty()
    if (type == "album") return container.trackActions.browseMenuItems(BrowseItem("album", source.str("albumId").orEmpty(), name, "Album", thumb))
    if (type == "yt-playlist") return container.trackActions.browseMenuItems(BrowseItem("playlist", source.str("playlistId").orEmpty(), name, "Playlist", thumb))
    val items = mutableListOf(
        MenuItem(subject = MenuSubject(name, "Mix", thumb)),
        MenuItem(label = "Play", icon = "Play", action = { container.scope.launch { container.recs.sources.play(source) } }),
    )
    if (type == "tracks") {
        val tracks = source.trackList()
        items += MenuItem(label = "Play next", icon = "ListStart", action = { container.player.addToQueue(tracks, true) })
        items += MenuItem(label = "Add to queue", icon = "ListPlus", action = { container.player.addToQueue(tracks) })
        items += MenuItem(label = "Download all", icon = "Download", separatorBefore = true, action = { container.downloadFlow.downloadAll(tracks, "\"$name\"") })
    }
    return items
}

/** The shared card shell: phone shelf width, 3 dp padding, pressed scale 0.98. */
@Composable
private fun RecCard(onTouch: () -> Unit, onPlay: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val width = shelfCardWidth(LocalConfiguration.current.screenWidthDp.toFloat())
    Column(Modifier.width(width.dp).press(0.98f) { onTouch(); onPlay() }.padding(3.dp)) { content() }
}

@Composable
private fun CardSub(text: String) {
    FitText(text, TextStyle(color = LocalColors.current.inkDim, fontSize = 11.5.sp), Modifier.padding(top = 1.dp).fillMaxWidth())
}

/** One side of your taste as a mix: a collage of covers, with a record label naming the side. */
@Composable
fun SideCard(container: AppContainer, item: JsonObject, active: Boolean, onTouch: () -> Unit) {
    val c = LocalColors.current
    val (c1, c2) = rememberPastel(item.str("id").orEmpty())
    val letter = item.str("letter").orEmpty()
    val play = { container.scope.launch { (item["source"] as? JsonObject)?.let { container.recs.sources.play(it) } }; Unit }
    val thumbs = (item["thumbs"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val covers = if (thumbs.size >= 4) thumbs.take(4) else thumbs.take(1)
    RecCard(onTouch, play) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
            if (covers.size == 4) {
                Column(Modifier.fillMaxSize()) {
                    for (row in 0..1) Row(Modifier.weight(1f).fillMaxWidth()) {
                        for (col in 0..1) Artwork(covers[row * 2 + col], Modifier.weight(1f).fillMaxHeight(), radius = 0.dp)
                    }
                }
            } else {
                Artwork(covers.firstOrNull(), Modifier.fillMaxSize(), radius = 0.dp)
            }
            // .side-disc: a grooved record with a pastel label
            Box(
                Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp).size(54.dp)
                    .cssShadow(Color.Black.copy(alpha = 0.55f), 16.dp, 6.dp, 27.dp)
                    .clip(CircleShape)
                    .drawBehind {
                        drawCircle(Color(0xFF111113))
                        val period = 2.4.dp.toPx()
                        var r = period * 0.75f
                        while (r < size.minDimension / 2f) {
                            drawCircle(Color(0xFF1D1D20), r, style = Stroke(period / 2f))
                            r += period
                        }
                        drawCircle(c.inkHi.copy(alpha = 0.08f), size.minDimension / 2f - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    },
                Alignment.Center,
            ) {
                Box(Modifier.size(28.dp).clip(CircleShape).gradient(140f, 0f to c1, 1f to c2), Alignment.Center) {
                    BasicText(letter, style = TextStyle(color = OnPastel, fontSize = 14.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold))
                }
            }
            PlayOverlay(active, play, Modifier.align(Alignment.BottomEnd), "Play Side $letter")
        }
        TwoLineTitle("Side $letter", Modifier.padding(top = 6.dp))
        CardSub(item.str("caption").orEmpty())
        val fresh = item.str("fresh").orEmpty().toIntOrNull() ?: 0
        BasicText(
            "${item.str("count").orEmpty()} songs" + if (fresh != 0) " · $fresh new" else "",
            Modifier.padding(top = 2.dp),
            style = TextStyle(color = c.inkFaint, fontSize = 12.sp, fontFeatureSettings = "tnum"),
        )
    }
}

/** Square artwork with a pastel name band across the lower third. */
@Composable
fun MixCard(container: AppContainer, item: JsonObject, active: Boolean, onTouch: () -> Unit) {
    val (c1, c2) = rememberPastel(item.str("id").orEmpty())
    val name = item.str("name").orEmpty()
    val thumb = item.str("thumb").orEmpty()
    val source = item["source"] as? JsonObject ?: return
    val play = { container.scope.launch { container.recs.sources.play(source) }; Unit }
    RecCard(onTouch, play) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
            Artwork(thumb, Modifier.fillMaxSize(), radius = 12.dp)
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = maxHeight * 0.13f).fillMaxWidth().height(maxHeight * 0.21f)
                    .gradient(90f, 0f to c1, 1f to c2).padding(horizontal = 10.dp),
                Alignment.CenterStart,
            ) { FitText(name, TextStyle(color = OnPastel, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em), Modifier.fillMaxWidth()) }
            CardMore(container.ui, { sourceMenu(container, name, thumb, source) }, Modifier.align(Alignment.TopEnd))
            PlayOverlay(active, play, Modifier.align(Alignment.BottomEnd), "Play $name")
        }
        TwoLineTitle(name, Modifier.padding(top = 6.dp))
        CardSub(item.str("caption").orEmpty())
    }
}

/** Pastel tile, "RADIO" tag, a round photo in the middle. */
@Composable
fun RadioCard(container: AppContainer, item: JsonObject, active: Boolean, onTouch: () -> Unit) {
    val (c1, c2) = rememberPastel(item.str("id").orEmpty())
    val name = item.str("name").orEmpty()
    val thumb = item.str("thumb").orEmpty()
    val source = item["source"] as? JsonObject ?: return
    val play = { container.scope.launch { container.recs.sources.play(source) }; Unit }
    RecCard(onTouch, play) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).gradient(155f, 0.2f to c1, 1f to c2)) {
            val art = maxWidth * 0.56f
            LucideIcon("Radio", 16.dp, Color.Black.copy(alpha = 0.65f), Modifier.padding(start = 12.dp, top = 12.dp))
            BasicText(
                "RADIO", Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp),
                style = TextStyle(color = Color.Black.copy(alpha = 0.7f), fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.2.em),
            )
            Artwork(
                thumb,
                Modifier.offset(x = (maxWidth - art) / 2, y = maxHeight * 0.45f - art / 2).size(art)
                    .cssShadow(Color.Black.copy(alpha = 0.75f), 64.dp, 24.dp, art / 2, (-16).dp),
                radius = art / 2,
            )
            FitText(
                name, TextStyle(color = OnPastel, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em),
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
            CardMore(container.ui, { sourceMenu(container, name, thumb, source) }, Modifier.align(Alignment.TopEnd))
            PlayOverlay(active, play, Modifier.align(Alignment.BottomEnd), "Play the $name radio")
        }
        Box(Modifier.padding(top = 6.dp)) { CardSub(item.str("caption").orEmpty()) }
    }
}

/** A song list four rows deep (row items `{track, note}`), its columns scrolling sideways. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackColumns(container: AppContainer, items: List<JsonObject>) {
    val rows = remember(items) {
        items.mapNotNull { item ->
            TrackJson.decode(item["track"])?.let { it to item.str("note").orEmpty() }
        }
    }
    val tracks = remember(rows) { rows.map { it.first } }
    val columns = remember(rows) { rows.indices.chunked(4) }
    // only the current song and play / pause: the position ticking must not redraw the columns
    val now by remember {
        container.player.state.map { it.queue.getOrNull(it.index)?.id to it.playing }.distinctUntilChanged()
    }.collectAsState(null to false)
    ShelfScroller {
        itemsIndexed(columns) { n, column ->
            // the scroller spaces items 6 dp; the grid's column gap is 24
            Column(Modifier.padding(end = if (n == columns.lastIndex) 0.dp else 18.dp).width(360.dp), Arrangement.spacedBy(4.dp)) {
                for (i in column) {
                    val (track, note) = rows[i]
                    ListRow(container, track, note, track.id == now.first, now.second) { container.player.playQueue(tracks, i) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListRow(
    container: AppContainer,
    track: Track,
    note: String,
    current: Boolean,
    playing: Boolean,
    onPlay: () -> Unit,
) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var centre by remember { mutableStateOf(Offset.Zero) }
    Row(
        Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(8.dp))
            .onGloballyPositioned { centre = it.boundsInWindow().center }
            .combinedClickable(
                null, null,
                onLongClick = { container.ui.openContextMenu(centre.x / density, centre.y / density, homeTrackMenu(container, track)) },
                onClick = onPlay,
            )
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp))) {
            Artwork(track.thumb, Modifier.fillMaxSize(), radius = 6.dp)
            if (current && playing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) { EqBars() }
        }
        Column(Modifier.weight(1f)) {
            FitText(
                Format.shortTitle(track.title),
                TextStyle(color = if (current) c.accent else c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                Modifier.fillMaxWidth(), full = track.title,
            )
            FitText(track.artist, TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth())
        }
        if (note.isNotEmpty()) BasicText(note, style = TextStyle(color = c.inkFaint, fontSize = 12.sp, fontFeatureSettings = "tnum"))
    }
}

/** "More like / The Weeknd": the avatar beside the eyebrow and the artist's name. */
@Composable
fun EyebrowHeader(label: String, name: String, thumb: String?, onOpen: () -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Artwork(thumb, Modifier.size(56.dp).press(1f, onClick = onOpen), radius = 28.dp)
            Column {
                BasicText(label, style = TextStyle(color = c.inkFaint, fontSize = 13.sp, lineHeight = 16.25.sp))
                FitText(
                    name,
                    TextStyle(color = c.inkHi, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                    Modifier.press(1f, onClick = onOpen),
                )
            }
        }
        BasicText(
            "Show all", Modifier.press(1f, onClick = onOpen),
            style = TextStyle(color = c.inkFaint, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        )
    }
}
