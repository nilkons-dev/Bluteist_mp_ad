package com.blutheist.music.ui.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.HeroSkeleton
import com.blutheist.music.ui.components.ListSkeleton
import com.blutheist.music.ui.components.PlayOverlay
import com.blutheist.music.ui.components.ShelfScroller
import com.blutheist.music.ui.components.ShelfSkeleton
import com.blutheist.music.ui.components.TwoLineTitle
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.components.str
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.shelfCardWidth
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/*
 * views/PodcastsView.tsx and views/PodcastView.tsx. Episodes play like songs but carry `episode = true`, so they stay
 * out of Replay, recommendations and AutoPlay.
 */

/** The popular shelves move daily; an hour keeps revisits instant. */
private const val PODCASTS_TTL_MS = 3_600_000L
private var podcastCache: Pair<List<PodShelf>, Long>? = null

private class PodShow(val id: String, val title: String, val author: String, val thumb: String)
private class PodShelf(val title: String, val shows: List<PodShow>, val episodes: List<Track>)
private class Episode(val track: Track, val published: String?, val description: String?)
private class ShowPage(val title: String, val author: String, val thumb: String, val description: String?, val episodes: List<Episode>)

private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private suspend fun loadPodcasts(container: AppContainer): List<PodShelf> {
    podcastCache?.let { if (System.currentTimeMillis() - it.second < PODCASTS_TTL_MS) return it.first }
    return try {
        val shelves = container.music.getPodcasts().filterIsInstance<JsonObject>().map { s ->
            PodShelf(
                s.str("title").orEmpty(),
                s.objects("shows").map { PodShow(it.str("id").orEmpty(), it.str("title").orEmpty(), it.str("author").orEmpty(), it.str("thumb").orEmpty()) },
                s.objects("episodes").mapNotNull { TrackJson.decode(it) },
            )
        }
        if (shelves.isNotEmpty()) podcastCache = shelves to System.currentTimeMillis()
        shelves
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        podcastCache?.first.orEmpty()
    }
}

/** YouTube Music's podcasts page for the device market: popular shows, popular episodes and topic shelves. */
@Composable
internal fun PodcastsView(container: AppContainer) {
    val c = LocalColors.current
    // null while the page loads; empty when it couldn't be had
    var shelves by remember { mutableStateOf(podcastCache?.first) }
    LaunchedEffect(Unit) {
        container.ready.await()
        shelves = loadPodcasts(container)
    }
    var touched by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 48.dp)) {
        item(key = "head") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LucideIcon("Mic", 28.dp, c.inkHi.copy(alpha = 0.8f))
                BasicText(
                    "Podcasts",
                    style = TextStyle(color = c.inkHi, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
                )
            }
            BasicText("Popular in your region", Modifier.padding(top = 4.dp, bottom = 28.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp))
        }
        val list = shelves
        if (list == null) {
            item(key = "skeleton") {
                Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
                    ShelfSkeleton()
                    ShelfSkeleton()
                }
            }
        } else if (list.isEmpty()) {
            item(key = "failed") {
                BasicText("Podcasts couldn't be loaded right now. Try again in a moment.", style = TextStyle(color = c.inkDim, fontSize = 14.sp))
            }
        } else {
            itemsIndexed(list, key = { i, s -> "$i:${s.title}" }) { i, shelf ->
                Column(Modifier.slideUpOnce().padding(bottom = 32.dp)) {
                    BasicText(
                        shelf.title, Modifier.padding(bottom = 12.dp),
                        style = TextStyle(color = c.inkHi, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                    )
                    ShelfScroller {
                        itemsIndexed(shelf.shows) { j, show ->
                            val key = "$i:s$j"
                            PodcastCard(
                                container, show.thumb, show.title, show.author.ifEmpty { "Podcast" }, null, touched == key,
                            ) {
                                touched = key
                                container.ui.navigate(View(ViewName.PODCAST, show.id))
                            }
                        }
                        itemsIndexed(shelf.episodes) { j, ep ->
                            // just the episode: AutoPlay never follows one
                            val key = "$i:e$j"
                            PodcastCard(container, ep.thumb, ep.title, ep.artist, ep, touched == key) {
                                touched = key
                                container.player.playQueue(listOf(ep), 0)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Home's shelf tile: a show opens its page; an episode plays, and a long press has the track menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PodcastCard(
    container: AppContainer,
    thumb: String,
    title: String,
    subtitle: String,
    episode: Track?,
    active: Boolean,
    open: () -> Unit,
) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val width = shelfCardWidth(LocalConfiguration.current.screenWidthDp.toFloat())
    var at by remember { mutableStateOf(Offset.Zero) }
    Column(
        Modifier.width(width.dp)
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .combinedClickable(
                null, null,
                onLongClick = episode?.let { e ->
                    { container.ui.openContextMenu(at.x / density, at.y / density, container.trackActions.trackMenuItems(e)) }
                },
                onClick = open,
            )
            .padding(3.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
            Artwork(thumb, Modifier.fillMaxSize(), radius = 12.dp)
            if (episode != null) PlayOverlay(active, open, Modifier.align(Alignment.BottomEnd))
        }
        TwoLineTitle(title, Modifier.padding(top = 6.dp))
        FitText(subtitle, TextStyle(color = c.inkDim, fontSize = 11.5.sp), Modifier.padding(top = 1.dp).fillMaxWidth())
    }
}

/** A podcast show: who makes it, what it is about, and its episodes, newest first. */
@Composable
internal fun PodcastView(container: AppContainer, id: String) {
    val c = LocalColors.current
    var page by remember(id) { mutableStateOf<ShowPage?>(null) }
    var error by remember(id) { mutableStateOf(false) }
    var nonce by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, nonce) {
        page = null
        error = false
        container.ready.await()
        try {
            val o = container.music.getPodcast(id)
            val title = o.str("title")
            if (title == null) {
                error = true
            } else {
                page = ShowPage(
                    title, o.str("author").orEmpty(), o.str("thumb").orEmpty(), o.str("description"),
                    o.objects("episodes").mapNotNull { e ->
                        TrackJson.decode(e)?.let { Episode(it, e.str("published"), e.str("description")) }
                    }.distinctBy { it.track.id },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val playing by remember { derivedStateOf { player.value.playing } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 48.dp)) {
        val show = page
        if (error) {
            item(key = "error") { ErrorState(title = "This podcast didn't load", body = "Give it another try.", onRetry = { nonce++ }) }
        } else if (show == null) {
            item(key = "skeleton") {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    HeroSkeleton()
                    ListSkeleton()
                }
            }
        } else {
            item(key = "head") { ShowHeader(container, show) }
            item(key = "episodes") {
                BasicText(
                    "Episodes", Modifier.padding(top = 24.dp, bottom = 8.dp),
                    style = TextStyle(color = c.inkHi, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                )
                if (show.episodes.isEmpty()) BasicText("No episodes to play yet.", style = TextStyle(color = c.inkDim, fontSize = 13.sp))
            }
            items(show.episodes, key = { "ep:${it.track.id}" }) { ep ->
                val current = ep.track.id == currentId
                EpisodeRow(container, ep, current, current && playing)
            }
        }
    }
}

@Composable
private fun ShowHeader(container: AppContainer, show: ShowPage) {
    val c = LocalColors.current
    Column(Modifier.fillMaxWidth().slideUpOnce(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Box(Modifier.size(176.dp).cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, 16.dp)) {
            Artwork(show.thumb, Modifier.fillMaxSize(), radius = 16.dp)
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LucideIcon("Mic", 14.dp, c.inkDim)
                BasicText(
                    "PODCAST",
                    style = TextStyle(color = c.inkDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.14.em),
                )
            }
            val size = when (Format.titleStep(show.title)) { 0 -> 34.sp; 1 -> 28.sp; else -> 24.sp }
            BasicText(
                show.title, Modifier.padding(top = 4.dp),
                style = TextStyle(
                    color = c.inkHi, fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.ExtraBold, letterSpacing = size * -0.03f,
                ),
            )
            if (show.author.isNotEmpty()) BasicText(
                show.author, Modifier.padding(top = 4.dp), style = TextStyle(color = c.inkHi.copy(alpha = 0.75f), fontSize = 14.sp),
            )
            if (show.description != null) BasicText(
                show.description, Modifier.padding(top = 12.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            show.episodes.firstOrNull()?.let { latest ->
                Row(
                    Modifier.padding(top = 16.dp)
                        .press(0.98f) { container.player.playQueue(listOf(latest.track), 0) }
                        .height(40.dp).background(c.primary, CircleShape).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LucideIcon("Play", 16.dp, c.onPrimary, fill = c.onPrimary)
                    BasicText("Play latest episode", style = TextStyle(color = c.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeRow(container: AppContainer, episode: Episode, current: Boolean, playing: Boolean) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val track = episode.track
    var at by remember { mutableStateOf(Offset.Zero) }
    var more by remember { mutableStateOf(Offset.Zero) }
    fun menu(where: Offset) = container.ui.openContextMenu(where.x / density, where.y / density, container.trackActions.trackMenuItems(track))
    Row(
        Modifier.padding(bottom = 4.dp).fillMaxWidth()
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .clip(RoundedCornerShape(12.dp))
            .background(if (current) c.inkHi.copy(alpha = 0.08f) else Color.Transparent)
            .combinedClickable(null, null, onLongClick = { menu(at) }, onClick = { container.player.playQueue(listOf(track), 0) })
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(96.dp)) {
            Artwork(track.thumb, Modifier.fillMaxSize(), radius = 8.dp)
            if (playing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp)), Alignment.Center) {
                EqBars()
            }
        }
        Column(Modifier.weight(1f)) {
            FitLines(
                track.title,
                TextStyle(color = c.inkHi, fontSize = 15.sp, lineHeight = 20.6.sp, fontWeight = FontWeight.SemiBold),
            )
            if (episode.published != null) BasicText(episode.published, Modifier.padding(top = 4.dp), style = TextStyle(color = c.inkDim, fontSize = 12.5.sp))
            if (episode.description != null) BasicText(
                episode.description, Modifier.padding(top = 6.dp), style = TextStyle(color = c.inkHi.copy(alpha = 0.6f), fontSize = 13.sp),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.size(28.dp)
                .onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                .semantics { contentDescription = "More options for ${track.title}" }
                .press(0.94f) { menu(more) },
            Alignment.Center,
        ) { LucideIcon("MoreHorizontal", 16.dp, c.inkFaint) }
    }
}
