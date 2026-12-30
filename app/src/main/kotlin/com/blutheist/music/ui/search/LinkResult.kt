package com.blutheist.music.ui.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.VideoUnavailableException
import com.blutheist.music.backend.YouTubeListLink
import com.blutheist.music.recs.Recs
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.RecentItem
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.ListSkeleton
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `LinkResult`: what a pasted YouTube link points at — a list, a song, or both (a song copied from inside a list). */
@Composable
internal fun LinkResult(container: AppContainer, link: JsonObject?, list: YouTubeListLink?, modifier: Modifier = Modifier) {
    val kind = (link?.get("kind") as? JsonPrimitive)?.content
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 24.dp)) {
        if (list != null) LinkPlaylist(container, list)
        if (kind == "video") {
            if (list != null) Box(Modifier.size(24.dp))
            LinkVideo(container, (link["videoId"] as? JsonPrimitive)?.content.orEmpty())
        }
    }
}

/** A pasted Spotify link: a playlist can be imported, matched to songs on the import page. */
@Composable
internal fun SpotifyLinkResult(container: AppContainer, link: String, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val playlist = remember(link) { Recs.spotPlaylistId(link) != null || Recs.spotIsShortLink(link) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 24.dp)) {
        LinkHeading(if (playlist) "Spotify playlist" else "Spotify link")
        BasicText(
            if (playlist) "Import it: every song is found here before you save."
            else "Only Spotify playlist links can be imported. Copy the link of a playlist.",
            style = TextStyle(color = c.inkDim, fontSize = 14.sp, lineHeight = 20.sp),
        )
        if (playlist) Box(Modifier.padding(top = 16.dp)) {
            OutlineButton("ListPlus", "Import playlist", filled = false) { container.sharing.importFromText(link) }
        }
    }
}

@Composable
private fun LinkHeading(text: String) {
    BasicText(
        text, Modifier.padding(bottom = 16.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    )
}

private val CardShape = RoundedCornerShape(12.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkPlaylist(container: AppContainer, list: YouTubeListLink) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
    val browseId = remember(list) { container.music.openListLink(list) }
    val noun = if (list.isMix) "Mix" else "playlist"
    Column(Modifier.fillMaxWidth().slideUpOnce()) {
        LinkHeading(if (list.isMix) "Mix" else "Playlist")
        Row(
            Modifier.fillMaxWidth().background(c.inkHi.copy(alpha = 0.04f), CardShape).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.size(72.dp).background(c.inkHi.copy(alpha = 0.06f), RoundedCornerShape(10.dp)), Alignment.Center) {
                LucideIcon("Link2", 24.dp, c.inkFaint)
            }
            Column(Modifier.weight(1f)) {
                BasicText(
                    "${if (list.isMix) "Mix" else "Playlist"} from your link",
                    style = TextStyle(color = c.inkHi, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
                )
                BasicText(
                    "Open it to see every song, then play or save it.", Modifier.padding(top = 4.dp),
                    style = TextStyle(color = c.inkDim, fontSize = 13.sp),
                )
            }
        }
        FlowRow(
            Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlineButton("ListMusic", "Open $noun", filled = false) { container.ui.navigate(View(ViewName.YTPLAYLIST, browseId)) }
            OutlineButton("Play", "Play", filled = true) { scope.launch { container.collections.playPlaylist(browseId) } }
            OutlineButton("ListPlus", "Save", filled = false) { container.sharing.saveLinkedList(browseId) }
        }
    }
}

private sealed interface LinkState {
    data object Loading : LinkState
    class Failed(val message: String) : LinkState
    class Ready(val track: Track) : LinkState
}

@Composable
private fun LinkVideo(container: AppContainer, videoId: String) {
    val c = LocalColors.current
    var state by remember { mutableStateOf<LinkState>(LinkState.Loading) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(videoId, retry) {
        state = LinkState.Loading
        state = try {
            LinkState.Ready(container.music.resolveVideo(videoId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: VideoUnavailableException) {
            LinkState.Failed(e.message.orEmpty())
        } catch (_: Exception) {
            LinkState.Failed("Couldn't load that video. Check your connection and try again.")
        }
    }
    when (val s = state) {
        LinkState.Loading -> Column(Modifier.fadeInOnce(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spinner()
                BasicText("Finding the song from your link\u2026", style = TextStyle(color = c.inkDim, fontSize = 13.sp))
            }
            ListSkeleton(rows = 1)
        }
        is LinkState.Failed -> ErrorState(Modifier.fillMaxWidth(), title = "Couldn't open that link", body = s.message, onRetry = { retry++ })
        is LinkState.Ready -> Column(Modifier.fillMaxWidth().slideUpOnce()) { LinkSong(container, s.track) }
    }
}

/** `animate-fade-in`: 200 ms, once. */
@Composable
private fun Modifier.fadeInOnce(): Modifier {
    val still = LocalAppearance.current.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = LinearOutSlowInEasing)) }
    return graphicsLayer { alpha = shown.value }
}

/** A 16dp ring with one accent quarter, turning once a second; only the layer moves. */
@Composable
internal fun Spinner() {
    val c = LocalColors.current
    val turn = rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "turn",
    )
    Canvas(Modifier.size(16.dp).semantics { contentDescription = "Loading" }.graphicsLayer { rotationZ = turn.value }) {
        val width = 2.dp.toPx()
        val radius = (size.minDimension - width) / 2f
        drawCircle(c.inkHi.copy(alpha = 0.15f), radius, style = Stroke(width))
        drawArc(
            c.accent, -135f, 90f, false, Offset(width / 2f, width / 2f),
            androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f), style = Stroke(width),
        )
    }
}

/** `LinkSong`: the song a link resolved to, with everything a search result offers. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun LinkSong(container: AppContainer, song: Track) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val player = container.player.state.collectAsStateWithLifecycle()
    val playing by remember(song.id) {
        derivedStateOf { player.value.playing && player.value.queue.getOrNull(player.value.index)?.id == song.id }
    }
    val library = container.library.state.collectAsStateWithLifecycle()
    val liked by remember(song.id) { derivedStateOf { library.value.liked.any { it.id == song.id } } }
    var at by remember { mutableStateOf(Offset.Zero) }
    var more by remember { mutableStateOf(Offset.Zero) }
    fun menu(where: Offset) = container.ui.openContextMenu(where.x / density, where.y / density, container.trackActions.trackMenuItems(song))
    fun play() {
        container.recentItems.add(RecentItem("song", song.id, song.title, song.artist, song.thumb, song))
        container.player.playQueue(listOf(song), 0)
    }

    LinkHeading("From your link")
    Row(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .background(c.inkHi.copy(alpha = 0.04f), CardShape)
            .combinedClickable(null, null, onLongClick = { menu(at) }, onClick = ::play)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(72.dp)) {
            Artwork(song.thumb, Modifier.size(72.dp), radius = 10.dp)
            if (playing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(10.dp)), Alignment.Center) { EqBars() }
        }
        Column(Modifier.weight(1f)) {
            FitLines(
                song.title,
                style = TextStyle(color = c.inkHi, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
            )
            BasicText(
                song.artist, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = c.inkDim, fontSize = 13.5.sp),
            )
        }
        if (song.duration > 0) {
            BasicText(Format.fmtTime(song.duration.toDouble()), style = TextStyle(color = c.inkFaint, fontSize = 13.sp, fontFeatureSettings = "tnum"), maxLines = 1)
        }
        Box(
            Modifier.size(36.dp)
                .onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                .semantics { contentDescription = "More options" }
                .combinedClickable(null, null, onClick = { menu(more) }),
            contentAlignment = Alignment.Center,
        ) { LucideIcon("MoreVertical", 20.dp, c.inkFaint) }
    }
    FlowRow(
        Modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlineButton("Play", "Play", filled = true, onClick = ::play)
        OutlineButton("Heart", if (liked) "Liked" else "Like", filled = liked, iconTint = if (liked) c.accent else null) {
            container.library.toggleLike(song)
        }
        OutlineButton("ListPlus", "Add to playlist", filled = false) {
            container.ui.openPlaylistPicker(listOf(PlayerStore.trackToJson(song)))
        }
        OutlineButton("ListStart", "Add to queue", filled = false) {
            val added = container.player.addToQueue(listOf(song))
            container.ui.toast(if (added > 0) "Added to queue" else "Already in your queue")
        }
    }
}
