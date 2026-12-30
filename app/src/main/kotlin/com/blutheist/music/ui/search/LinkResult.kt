package com.blutheist.music.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import com.blutheist.music.playback.Collections
import com.blutheist.music.playback.MatchState
import com.blutheist.music.recs.Recs
import com.blutheist.music.data.ImportedPlaylist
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
import com.blutheist.music.ui.library.MatchRow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The songs of a pasted YouTube list, as far as they have been read. */
private sealed interface ListState {
    data object Loading : ListState
    data object Failed : ListState
    class Ready(val tracks: List<Track>) : ListState
}

/** `LinkResult`: what a pasted YouTube link points at — a list, a song, or both (a song copied from inside a list). */
@Composable
internal fun LinkResult(container: AppContainer, link: JsonObject?, list: YouTubeListLink?, modifier: Modifier = Modifier) {
    val kind = (link?.get("kind") as? JsonPrimitive)?.content
    val videoId = if (kind == "video") (link?.get("videoId") as? JsonPrimitive)?.content.orEmpty() else null
    // Both reads are held here, not in a list item, so scrolling an item away does not start them again.
    val browseId = remember(list) { list?.let { container.music.openListLink(it) } }
    var songs by remember { mutableStateOf<ListState>(ListState.Loading) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(browseId, retry) {
        if (browseId == null) return@LaunchedEffect
        songs = ListState.Loading
        songs = try {
            val tracks = Collections.tracksIn(container.music.getPlaylistPage(browseId))
            container.playback.prewarmStreams(tracks, 8)
            ListState.Ready(tracks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ListState.Failed
        }
    }
    var videoRetry by remember { mutableIntStateOf(0) }
    var video by remember { mutableStateOf<LinkState>(LinkState.Loading) }
    LaunchedEffect(videoId, videoRetry) {
        if (videoId == null) return@LaunchedEffect
        video = LinkState.Loading
        video = try {
            LinkState.Ready(container.music.resolveVideo(videoId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: VideoUnavailableException) {
            LinkState.Failed(e.message.orEmpty())
        } catch (_: Exception) {
            LinkState.Failed("Couldn't load that video. Check your connection and try again.")
        }
    }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val tracks = (songs as? ListState.Ready)?.tracks.orEmpty()

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 24.dp)) {
        if (list != null && browseId != null) item(key = "list") { LinkPlaylist(container, list, browseId, (songs as? ListState.Ready)?.tracks?.size) }
        if (videoId != null) item(key = "video") {
            Column {
                if (list != null) Box(Modifier.size(24.dp))
                LinkVideo(container, video) { videoRetry++ }
            }
        }
        if (list != null) {
            item(key = "gap") { Box(Modifier.size(24.dp)) }
            when (songs) {
                ListState.Loading -> item(key = "loading") { ListSkeleton(rows = 7) }
                ListState.Failed -> item(key = "error") {
                    ErrorState(Modifier.fillMaxWidth(), title = "Couldn't load these songs", body = "Check your connection and try again.", onRetry = { retry++ })
                }
                is ListState.Ready -> itemsIndexed(tracks, key = { i, t -> "$i:${t.id}" }) { i, song ->
                    SongRow(container, song) { container.player.playQueue(tracks, i) }
                }
            }
        }
    }
}

/** A pasted Spotify link: a playlist's songs are listed and matched right here, and it can be imported. */
@Composable
internal fun SpotifyLinkResult(container: AppContainer, link: String, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val playlist = remember(link) { Recs.spotPlaylistId(link) != null || Recs.spotIsShortLink(link) }
    val prefer = container.settings.state.collectAsStateWithLifecycle().value.matchLanguage
    var loaded by remember { mutableStateOf<ImportedPlaylist?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        if (!playlist) return@LaunchedEffect
        error = null
        delay(300) // a link being typed or edited is not read on every keystroke
        try {
            loaded = withContext(Dispatchers.IO) { container.spotify.publicPlaylist(link) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.ifEmpty { null } ?: "Couldn't read that playlist."
        }
    }
    val songs = loaded?.songs.orEmpty()
    val matches = remember(loaded, prefer, attempt) { container.songMatches.states(loaded?.songs, prefer) }
    val states by matches.collectAsState(emptyList())
    val found = songs.indices.map { (states.getOrNull(it) as? MatchState.Matched)?.track }
    val matched = found.filterNotNull()
    val gone = songs.indices.map { states.getOrNull(it) == MatchState.Missing }
    val numbers = gone.runningFold(0) { n, out -> if (out) n else n + 1 }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val playing by remember { derivedStateOf { player.value.playing } }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                LinkHeading(if (playlist) "Spotify playlist" else "Spotify link")
                BasicText(
                    if (playlist) "Import it: every song is found here before you save."
                    else "Only Spotify playlist links can be imported. Copy the link of a playlist.",
                    style = TextStyle(color = c.inkDim, fontSize = 14.sp, lineHeight = 20.sp),
                )
                if (playlist) Box(Modifier.padding(top = 16.dp)) {
                    OutlineButton("ListPlus", "Import playlist", filled = false) { container.sharing.importFromText(link) }
                }
                loaded?.let {
                    val count = if (it.total > songs.size) "first ${songs.size} of ${it.total} songs" else Format.plural(songs.size, "song", "songs")
                    BasicText(
                        "${it.name} \u00b7 $count", Modifier.padding(top = 24.dp, bottom = 6.dp),
                        style = TextStyle(color = c.inkHi, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
                    )
                }
            }
        }
        val failure = error
        if (failure != null) item(key = "error") {
            ErrorState(Modifier.fillMaxWidth(), title = "Couldn't load this playlist", body = failure, onRetry = { retry++ })
        } else if (playlist && loaded == null) item(key = "loading") {
            ListSkeleton(Modifier.padding(start = 14.dp, end = 14.dp, top = 24.dp), 7)
        }
        itemsIndexed(songs, key = { i, s -> "${s.spotifyId ?: s.title}-$i" }) { i, song ->
            AnimatedVisibility(!gone[i], exit = shrinkVertically(tween(380)) + fadeOut(tween(380))) {
                MatchRow(container, song, states.getOrNull(i), numbers[i] + 1, found[i]?.id != null && found[i]?.id == currentId, playing, { attempt++ }) {
                    found[i]?.let { container.player.playQueue(matched, matched.indexOf(it)) }
                }
            }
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
private fun LinkPlaylist(container: AppContainer, list: YouTubeListLink, browseId: String, count: Int?) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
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
                    if (count == null) "Open it to see every song, then play or save it." else Format.plural(count, "song", "songs"), Modifier.padding(top = 4.dp),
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
private fun LinkVideo(container: AppContainer, state: LinkState, onRetry: () -> Unit) {
    val c = LocalColors.current
    when (state) {
        LinkState.Loading -> Column(Modifier.fadeInOnce(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spinner()
                BasicText("Finding the song from your link\u2026", style = TextStyle(color = c.inkDim, fontSize = 13.sp))
            }
            ListSkeleton(rows = 1)
        }
        is LinkState.Failed -> ErrorState(Modifier.fillMaxWidth(), title = "Couldn't open that link", body = state.message, onRetry = onRetry)
        is LinkState.Ready -> Column(Modifier.fillMaxWidth().slideUpOnce()) { LinkSong(container, state.track) }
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
