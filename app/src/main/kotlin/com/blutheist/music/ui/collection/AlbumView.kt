package com.blutheist.music.ui.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.ExplicitBadge
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.HeroSkeleton
import com.blutheist.music.ui.components.Skeleton
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private class AlbumPage(
    val title: String, val artist: String, val artistId: String?, val year: String?, val releaseType: String?,
    val thumb: String, val description: String?, val tracks: List<Track>,
)

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun parse(o: JsonObject): AlbumPage {
    val a = o["album"] as? JsonObject ?: JsonObject(emptyMap())
    return AlbumPage(
        a.text("title").orEmpty(), a.text("artist").orEmpty(), a.text("artistId")?.takeIf { it.isNotEmpty() },
        a.text("year"), a.text("releaseType"), a.text("thumb").orEmpty(), a.text("description")?.takeIf { it.isNotEmpty() },
        (o["tracks"] as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it as? JsonObject) },
    )
}

/** views/AlbumView.tsx: cover hero, shuffle and play, "About the album" and the release's own track rows. */
@Composable
fun AlbumView(container: AppContainer, albumId: String, modifier: Modifier = Modifier) {
    var page by remember(albumId) { mutableStateOf<AlbumPage?>(null) }
    var failed by remember(albumId) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(albumId, retry) {
        page = null
        failed = false
        try {
            val loaded = parse(container.music.getAlbum(albumId))
            page = loaded
            container.playback.prewarmStreams(loaded.tracks, 4)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    val shown = page
    when {
        failed -> ErrorState(
            modifier.fillMaxWidth().padding(top = 40.dp), title = "Couldn't load this album",
            body = "Check your connection and try again \u2014 the album page will be right here.", onRetry = { retry++ },
        )
        shown == null -> Column(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp)) {
            HeroSkeleton()
            repeat(7) {
                Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Skeleton(Modifier.size(40.dp))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Skeleton(Modifier.fillMaxWidth(0.36f).height(14.dp))
                        Skeleton(Modifier.padding(top = 8.dp).fillMaxWidth(0.2f).height(12.dp))
                    }
                }
            }
        }
        else -> AlbumBody(container, albumId, shown, modifier)
    }
}

@Composable
private fun AlbumBody(container: AppContainer, albumId: String, album: AlbumPage, modifier: Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val palette by produceState(remember { container.coverColors.initial(album.thumb, light) }, album.thumb, light) {
        container.coverColors.palettes(album.thumb, light).collect { value = it }
    }
    val pageBg = Color(palette.background)
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item(key = "hero") { Hero(container, albumId, album, pageBg) }
        val about = album.description
        if (about != null) item(key = "about") {
            AboutSection("About the album", about, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp))
        }
        val tracks = album.tracks
        items(tracks.size, key = { "${tracks[it].id}-$it" }) { i ->
            val song = tracks[i]
            Column(Modifier.padding(horizontal = 20.dp)) {
                AlbumRow(container, song, album.thumb, song.id == currentId) { container.player.playQueue(tracks, i) }
                if (i < tracks.size - 1) Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
            }
        }
    }
}

@Composable
private fun Hero(container: AppContainer, albumId: String, album: AlbumPage, pageBg: Color) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val tracks = album.tracks
    val meta = listOfNotNull(
        album.releaseType ?: "Album",
        album.year?.takeIf { it.isNotEmpty() },
        if (tracks.isEmpty()) null else Format.plural(tracks.size, "track", "tracks"),
    ).joinToString(" \u2022 ").uppercase()
    val title = Format.shortTitle(album.title)
    val source = Format.titleSource(album.title)
    val shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, density), 6f * density)

    fun openArtist() { album.artistId?.let { container.ui.navigate(View(ViewName.ARTIST, it)) } }
    fun play(shuffle: Boolean) {
        if (tracks.isEmpty()) return
        if (shuffle) {
            if (!container.player.state.value.shuffle) container.player.toggleShuffle()
            container.player.playQueue(tracks, tracks.indices.random())
        } else {
            container.player.playQueue(tracks, 0)
        }
    }

    CollectionHero(
        album.thumb, pageBg, listOf(0f to 0.20f, 0.5f to 0.45f, 0.8f to 0.90f, 1f to 1f), 240.dp,
        placeholderIcon = "Disc3",
    ) {
        val size = when (Format.titleStep(title)) { 0 -> 34.sp; 1 -> 28.sp; else -> 24.sp }
        BasicText(
            title,
            style = TextStyle(
                color = Color.White, fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.ExtraBold,
                letterSpacing = size * -0.03f, textAlign = TextAlign.Center, shadow = shadow,
            ),
        )
        if (source != null) BasicText(
            "From $source", Modifier.padding(top = 4.dp),
            style = TextStyle(color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, textAlign = TextAlign.Center, shadow = shadow),
        )
        BasicText(
            album.artist,
            Modifier.padding(top = 8.dp).then(if (album.artistId != null) Modifier.tap(::openArtist) else Modifier),
            style = TextStyle(color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, shadow = shadow),
        )
        BasicText(
            meta, Modifier.padding(top = 6.dp),
            style = TextStyle(
                color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.7.sp, textAlign = TextAlign.Center, shadow = shadow,
            ),
        )
        HeroActions(
            enabled = tracks.isNotEmpty(), onShuffle = { play(true) }, onPlay = { play(false) },
            onMore = { x, y ->
                container.ui.openContextMenu(
                    x, y,
                    listOf(
                        MenuItem(label = "Go to artist", icon = "User", disabled = album.artistId == null, action = { openArtist() }),
                        MenuItem(label = "Add all to queue", icon = "ListPlus", disabled = tracks.isEmpty(), action = {
                            container.scope.launch { container.collections.queueAlbum(albumId, false) }
                        }),
                        MenuItem(label = "Download all", disabled = tracks.isEmpty(), action = {
                            container.downloadFlow.downloadAll(tracks, "\"${album.title}\"")
                        }),
                    ),
                )
            },
        )
    }
}

/** The phone's album row: cover, title and artist, ⋯; hold for the song's menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumRow(container: AppContainer, song: Track, cover: String, current: Boolean, onPlay: () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    var more by remember { mutableStateOf(Offset.Zero) }
    fun menu(where: Offset) = container.ui.openContextMenu(where.x / density, where.y / density, container.trackActions.trackMenuItems(song))
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .background(if (current) c.inkHi.copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(8.dp))
            .combinedClickable(null, null, onLongClick = { menu(at) }, onClick = onPlay)
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(song.thumb.ifEmpty { cover }, Modifier.size(52.dp), radius = 8.dp)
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
        Box(
            Modifier.size(44.dp)
                .onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                .semantics { contentDescription = "More options for ${song.title}" }
                .tap { menu(more) },
            contentAlignment = Alignment.Center,
        ) { LucideIcon("MoreHorizontal", 16.dp, c.inkFaint) }
    }
}
