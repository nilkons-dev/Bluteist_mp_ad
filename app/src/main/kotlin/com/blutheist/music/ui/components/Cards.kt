package com.blutheist.music.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.platform.LocalConfiguration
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
import com.blutheist.music.ui.shelfCardWidth
import com.blutheist.music.ui.shell.track
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

/** `.fit-lines`: a shelf card's title, two lines at most, the end of the second fading over 3em when more is cut off. */
@Composable
internal fun TwoLineTitle(text: String, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    var over by remember(text) { mutableStateOf(false) }
    Text(
        text,
        modifier.fillMaxWidth()
            .graphicsLayer { compositingStrategy = if (over) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                drawContent()
                if (!over) return@drawWithContent
                val fade = 37.5.sp.toPx()
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - fade, size.width),
                    topLeft = Offset(size.width - fade, size.height / 2f), size = Size(fade, size.height / 2f), blendMode = BlendMode.DstIn,
                )
            },
        maxLines = 2, overflow = TextOverflow.Clip, onTextLayout = { over = it.hasVisualOverflow },
        style = TextStyle(
            color = c.inkHi, fontSize = 12.5.sp, lineHeight = 15.6.sp, fontWeight = FontWeight.SemiBold, lineBreak = LineBreak.Heading,
        ),
    )
}

/** A shelf card (Cards.tsx, phone sizes). [onPlay] shows its button while [active] (the card touched last). */
@Composable
private fun MediaCard(
    container: AppContainer,
    title: String,
    sub: String,
    thumb: String,
    active: Boolean,
    onTouch: () -> Unit,
    onOpen: () -> Unit,
    round: Boolean = false,
    menu: (() -> List<MenuItem>)? = null,
    onPlay: (() -> Unit)? = null,
) {
    val c = LocalColors.current
    val width = shelfCardWidth(LocalConfiguration.current.screenWidthDp.toFloat())
    Column(Modifier.width(width.dp).press(0.98f) { onTouch(); onOpen() }.padding(3.dp)) {
        val shape = if (round) CircleShape else RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)) {
            Artwork(thumb, Modifier.fillMaxSize(), radius = if (round) (width / 2f).dp else 12.dp)
            if (menu != null) CardMore(container.ui, menu, Modifier.align(Alignment.TopEnd))
            if (onPlay != null) PlayOverlay(active, onPlay, Modifier.align(Alignment.BottomEnd))
        }
        TwoLineTitle(title, Modifier.padding(top = 6.dp))
        FitText(sub, TextStyle(color = c.inkDim, fontSize = 11.5.sp), Modifier.padding(top = 1.dp).fillMaxWidth())
    }
}

/** `HomeShelfView`'s items: track, album, artist and playlist cards. */
@Composable
fun HomeShelfView(container: AppContainer, title: String, items: List<JsonObject>, touched: String?, onTouch: (String) -> Unit) {
    Shelf(title) {
        ShelfScroller {
            itemsIndexed(items) { i, item ->
                val kind = item.str("kind") ?: return@itemsIndexed
                val key = "shelf-$title-$i"
                ShelfItemCard(container, kind, item, touched == key, { onTouch(key) })
            }
        }
    }
}

/** One card of a shelf or a Home section; [item] holds the object under the key [kind]. */
@Composable
internal fun ShelfItemCard(
    container: AppContainer,
    kind: String,
    item: JsonObject,
    active: Boolean,
    touch: () -> Unit,
    trackMenu: (Track) -> List<MenuItem> = { container.trackActions.trackMenuItems(it) },
) {
    val scope = rememberCoroutineScope()
    fun open(name: ViewName, id: String) = container.ui.navigate(View(name, id))
    fun play(start: suspend () -> Unit) {
        scope.launch {
            try { start() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    if (kind == "track") {
        val t = item.track() ?: return
        MediaCard(
            container, Format.shortTitle(t.title), t.artist, t.thumb, active, touch,
            onOpen = { container.player.playTrack(t) },
            menu = { trackMenu(t) },
            onPlay = { container.player.playTrack(t) },
        )
        return
    }
    val o = item[kind] as? JsonObject ?: return
    val id = o.str("id") ?: return
    val thumb = o.str("thumb").orEmpty()
    when (kind) {
        "album" -> {
            val name = o.str("title").orEmpty()
            val sub = o.str("artist").orEmpty() + (o.str("year")?.let { " · $it" } ?: "")
            MediaCard(
                container, Format.shortTitle(name), sub, thumb, active, touch,
                onOpen = { open(ViewName.ALBUM, id) },
                menu = { container.trackActions.browseMenuItems(BrowseItem("album", id, name, sub, thumb)) },
                onPlay = { play { container.collections.playAlbum(id) } },
            )
        }
        "artist" -> MediaCard(
            container, o.str("name").orEmpty(), o.str("subtitle") ?: "Artist", thumb, active, touch,
            onOpen = { open(ViewName.ARTIST, id) }, round = true,
        )
        "playlist" -> {
            val name = o.str("title").orEmpty()
            val sub = o.str("subtitle") ?: "Playlist"
            MediaCard(
                container, name, sub, thumb, active, touch,
                onOpen = { open(ViewName.YTPLAYLIST, id) },
                menu = { container.trackActions.browseMenuItems(BrowseItem("playlist", id, name, sub, thumb)) },
                onPlay = { play { container.collections.playPlaylist(id) } },
            )
        }
    }
}
