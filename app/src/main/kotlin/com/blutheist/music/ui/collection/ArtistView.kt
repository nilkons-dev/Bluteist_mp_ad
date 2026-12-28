package com.blutheist.music.ui.collection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.ExplicitBadge
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.HeroSkeleton
import com.blutheist.music.ui.components.ListSkeleton
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Mobile's MAX_ARTIST_SONGS: "Top songs" stops at twenty. */
private const val MAX_ARTIST_SONGS = 20

private class ShelfCard(val kind: String, val id: String, val title: String, val subtitle: String, val thumb: String, val track: Track?)
private class ArtistShelf(val title: String, val items: List<ShelfCard>)
private class ArtistPage(
    val id: String, val name: String, val thumb: String, val description: String?,
    val subscribers: String?, val listeners: String?, val songs: List<Track>, val shelves: List<ArtistShelf>,
)

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun card(o: JsonObject): ShelfCard? {
    val kind = o.text("kind") ?: return null
    val body = o[kind] as? JsonObject ?: return null
    if (kind == "track") {
        val t = TrackJson.decode(body) ?: return null
        return ShelfCard(kind, t.id, t.title, "", t.thumb, t)
    }
    if (kind != "album" && kind != "artist" && kind != "playlist") return null
    val id = body.text("id") ?: return null
    val subtitle = when (kind) {
        "album" -> body.text("artist").orEmpty()
        "playlist" -> body.text("subtitle")?.takeIf { it.isNotEmpty() } ?: "Playlist"
        else -> body.text("subtitle").orEmpty()
    }
    val title = body.text(if (kind == "artist") "name" else "title").orEmpty()
    return ShelfCard(kind, id, title, subtitle, body.text("thumb").orEmpty(), null)
}

private fun parse(o: JsonObject, artistId: String): ArtistPage {
    val a = o["artist"] as? JsonObject ?: JsonObject(emptyMap())
    val shelves = (o["shelves"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { s ->
        ArtistShelf(s.text("title").orEmpty(), (s["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { card(it) })
    }
    return ArtistPage(
        artistId, a.text("name").orEmpty(), a.text("thumb").orEmpty(), o.text("description")?.takeIf { it.isNotEmpty() },
        o.text("subscriberCount")?.takeIf { it.isNotEmpty() }, o.text("monthlyListeners")?.takeIf { it.isNotEmpty() },
        (o["songs"] as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it as? JsonObject) }.take(MAX_ARTIST_SONGS), shelves,
    )
}

/** views/ArtistView.tsx: photo header, About, Top songs, then the page's own shelves in the order it ships them. */
@Composable
fun ArtistView(container: AppContainer, artistId: String, modifier: Modifier = Modifier) {
    var page by remember(artistId) { mutableStateOf<ArtistPage?>(null) }
    var failed by remember(artistId) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(artistId, retry) {
        page = null
        failed = false
        try {
            page = parse(container.music.getArtistPage(artistId), artistId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val shown = page
    when {
        failed -> ErrorState(
            modifier.fillMaxWidth(), title = "Couldn't load this artist",
            body = "This is usually a connection hiccup. Give it another try.", onRetry = { retry++ },
        )
        shown == null -> Column(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp)) {
            HeroSkeleton()
            ListSkeleton(rows = 6)
        }
        else -> ArtistBody(container, shown, modifier)
    }
}

@Composable
private fun ArtistBody(container: AppContainer, artist: ArtistPage, modifier: Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val palette by produceState(remember { container.coverColors.initial(artist.thumb, light) }, artist.thumb, light) {
        container.coverColors.palettes(artist.thumb, light).collect { value = it }
    }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val playing by remember { derivedStateOf { player.value.playing } }
    val songs = artist.songs

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item(key = "hero") { ArtistHero(container, artist, Color(palette.background)) }
        val about = artist.description
        if (about != null) item(key = "about") {
            AboutSection("About the artist", about, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp))
        }
        if (songs.isNotEmpty()) item(key = "topTitle") { ShelfTitle("Top songs") }
        items(songs.size, key = { "${songs[it].id}-$it" }) { i ->
            val song = songs[i]
            val current = song.id == currentId
            Column(Modifier.padding(horizontal = 20.dp)) {
                TopSongRow(container, song, current, current && playing) { container.player.playQueue(songs, i, artist.id) }
                if (i < songs.size - 1) Box(Modifier.padding(start = 80.dp, end = 12.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
            }
        }
        artist.shelves.forEachIndexed { s, shelf ->
            item(key = "shelf:$s") {
                Column(Modifier.padding(top = 28.dp)) {
                    ShelfTitle(shelf.title)
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(shelf.items.size) { i -> SectionCard(container, shelf.items[i]) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfTitle(text: String) {
    BasicText(
        text, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistHero(container: AppContainer, artist: ArtistPage, pageBg: Color) {
    val density = LocalDensity.current.density
    val songs = artist.songs
    val shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 2f * density), 12f * density)

    fun openMore(x: Float, y: Float) {
        val followed = container.library.state.value.followedArtists.any { it.id == artist.id }
        container.ui.openContextMenu(
            x, y,
            listOf(
                MenuItem(label = "Add all top songs to queue", icon = "ListPlus", disabled = songs.isEmpty(), action = {
                    container.player.addToQueue(songs)
                    container.ui.toast("Added ${Format.plural(songs.size, "song", "songs")} to queue")
                }),
                MenuItem(label = if (followed) "Unfollow artist" else "Follow artist", icon = "Heart", separatorBefore = true, action = {
                    if (followed) {
                        container.library.unfollowArtist(artist.id)
                        container.ui.toast("Removed from your library", ToastKind.INFO)
                    } else {
                        container.library.followArtist(artist.id, artist.name, artist.thumb)
                        container.ui.toast("Added to your library", ToastKind.INFO)
                    }
                }),
            ),
        )
    }

    CollectionHero(
        artist.thumb, pageBg, listOf(0f to 0.25f, 0.55f to 0.45f, 0.82f to 0.88f, 1f to 1f), 300.dp, placeholderIcon = null,
    ) {
        val size = when (Format.titleStep(artist.name)) { 0 -> 40.sp; 1 -> 32.sp; else -> 26.sp }
        BasicText(
            artist.name,
            style = TextStyle(
                color = Color.White, fontSize = size, lineHeight = size * 1.1f, fontWeight = FontWeight.ExtraBold,
                letterSpacing = size * -0.03f, textAlign = TextAlign.Center, shadow = shadow,
            ),
        )
        if (artist.subscribers != null || artist.listeners != null) {
            FlowRow(
                Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                artist.subscribers?.let { StatChip("${it.substringBefore(' ')} subscribers") { LucideIcon("User", 14.dp, ChipInk) } }
                artist.listeners?.let { StatChip("${it.substringBefore(' ')} monthly listeners") { ListenerBars() } }
            }
        }
        HeroActions(
            enabled = songs.isNotEmpty(),
            onShuffle = {
                if (!container.player.state.value.shuffle) container.player.toggleShuffle()
                container.player.playQueue(songs, songs.indices.random(), artist.id)
            },
            onPlay = { container.player.playQueue(songs, 0, artist.id) },
            onMore = ::openMore,
        )
    }
}

private val ChipInk = Color.White.copy(alpha = 0.85f)

@Composable
private fun StatChip(text: String, icon: @Composable () -> Unit) {
    Row(
        Modifier.height(28.dp)
            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        BasicText(text, style = TextStyle(color = ChipInk, fontSize = 12.sp, fontWeight = FontWeight.Medium))
    }
}

/** The four bars before "monthly listeners". */
@Composable
private fun ListenerBars() {
    Canvas(Modifier.size(14.dp)) {
        val u = size.width / 24f
        for ((x, top, height) in listOf(Triple(4f, 10f, 4f), Triple(9f, 6f, 12f), Triple(14f, 9f, 6f), Triple(19f, 4f, 16f))) {
            drawLine(ChipInk, Offset(x * u, top * u), Offset(x * u, (top + height) * u), strokeWidth = 2f * u, cap = StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopSongRow(container: AppContainer, song: Track, current: Boolean, playing: Boolean, onPlay: () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    var more by remember { mutableStateOf(Offset.Zero) }
    fun menu(where: Offset) = container.ui.openContextMenu(where.x / density, where.y / density, container.trackActions.trackMenuItems(song))
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .background(if (current) c.inkHi.copy(alpha = 0.08f) else Color.Transparent, RoundedCornerShape(8.dp))
            .combinedClickable(null, null, onLongClick = { menu(at) }, onClick = onPlay)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(52.dp)) {
            Artwork(song.thumb, Modifier.size(52.dp), radius = 8.dp)
            if (playing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp)), Alignment.Center) { EqBars() }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (song.explicit == true) ExplicitBadge()
                FitText(
                    Format.shortTitle(song.title),
                    TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
                    Modifier.weight(1f), full = song.title,
                )
            }
            FitText(song.artist, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
        }
        if (song.duration > 0) {
            BasicText(Format.fmtTime(song.duration.toDouble()), style = TextStyle(color = c.inkFaint, fontSize = 13.sp, fontFeatureSettings = "tnum"), maxLines = 1)
        }
        Box(
            Modifier.size(28.dp)
                .onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                .semantics { contentDescription = "More options for ${song.title}" }
                .tap { menu(more) },
            contentAlignment = Alignment.Center,
        ) { LucideIcon("MoreVertical", 16.dp, c.inkFaint) }
    }
}

/** Square (round for artists) art, title and subtitle, one per shelf slot. */
@Composable
private fun SectionCard(container: AppContainer, item: ShelfCard) {
    val c = LocalColors.current
    val round = item.kind == "artist"
    Column(
        Modifier.width(172.dp).tap {
            when (item.kind) {
                "album" -> container.ui.navigate(View(ViewName.ALBUM, item.id))
                "artist" -> container.ui.navigate(View(ViewName.ARTIST, item.id))
                "playlist" -> container.ui.navigate(View(ViewName.YTPLAYLIST, item.id))
                else -> item.track?.let { container.player.playTrack(it) }
            }
        },
    ) {
        Artwork(item.thumb, Modifier.size(172.dp).clip(if (round) CircleShape else RoundedCornerShape(10.dp)), radius = if (round) 86.dp else 10.dp)
        FitLines(
            Format.shortTitle(item.title), TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 19.25.sp, fontWeight = FontWeight.SemiBold),
            Modifier.padding(top = 8.dp).fillMaxWidth(), full = item.title,
        )
        FitText(item.subtitle, TextStyle(color = c.inkDim, fontSize = 12.5.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
    }
}
