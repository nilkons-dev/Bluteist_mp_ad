package com.blutheist.music.ui.search

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.blutheist.music.backend.YouTubeListLink
import com.blutheist.music.backend.JsSpace
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.RecentItem
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.recs.Recs
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.ExplicitBadge
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.ListSkeleton
import com.blutheist.music.ui.components.PillOption
import com.blutheist.music.ui.components.Pills
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

private val Filters = listOf(
    PillOption("all", "All", icon = "LayoutGrid"),
    PillOption("songs", "Songs", icon = "Music2"),
    PillOption("albums", "Albums", icon = "Disc3"),
    PillOption("artists", "Artists", icon = "User"),
    PillOption("playlists", "Playlists", icon = "ListMusic"),
)

private class SearchRowItem(val kind: String, val song: Track?, val item: BrowseItem?, val top: Boolean) {
    val key: String = item?.let { "b:${it.browseId}" } ?: "v:${song?.id}"
}

private class SearchPage(val rows: List<SearchRowItem>, val continuation: String?)

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun parsePage(o: JsonObject): SearchPage {
    val rows = (o["rows"] as? JsonArray).orEmpty().mapNotNull { e ->
        val row = e as? JsonObject ?: return@mapNotNull null
        val kind = row["kind"].text() ?: return@mapNotNull null
        if (kind == "browse") {
            val b = row["item"] as? JsonObject ?: return@mapNotNull null
            val item = BrowseItem(
                b["type"].text() ?: "other", b["browseId"].text() ?: return@mapNotNull null,
                b["title"].text().orEmpty(), b["subtitle"].text(), b["thumb"].text(),
            )
            SearchRowItem(kind, null, item, (row["top"] as? JsonPrimitive)?.booleanOrNull == true)
        } else {
            val song = TrackJson.decode(row["song"] as? JsonObject) ?: return@mapNotNull null
            SearchRowItem(kind, song, null, kind == "top")
        }
    }
    return SearchPage(rows, o["continuation"].text())
}

/**
 * views/SearchView.tsx: a pasted YouTube link opens its song or playlist, anything else is a search.
 */
@Composable
fun SearchView(container: AppContainer, modifier: Modifier = Modifier) {
    val ui = container.ui.state.collectAsStateWithLifecycle()
    val typed by remember { derivedStateOf { ui.value.searchQuery } }
    val found = remember(typed) { Recs.youtubeLink(typed) }
    val list = remember(typed) { YouTubeListLink.parse(typed)?.takeUnless { it.isPrivate } }
    val spotifyLink = remember(typed) { Recs.isSpotifyLink(typed) }
    if (spotifyLink) key(typed.trim()) { SpotifyLinkResult(container, typed.trim(), modifier) }
    else if (found == null && list == null) SearchResults(container, modifier)
    else key(found.toString(), list) { LinkResult(container, found, list, modifier) }
}

/**
 * `SearchResults`: filter chips, the promoted card, sectioned rows and paging; before anything is typed, the recents
 * and PhoneSearchHome.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResults(container: AppContainer, modifier: Modifier) {
    val c = LocalColors.current
    val ui = container.ui.state.collectAsStateWithLifecycle()
    val typed by remember { derivedStateOf { JsSpace.trim(ui.value.searchQuery) } }
    val filter by remember { derivedStateOf { ui.value.searchFilter.takeIf { f -> Filters.any { it.key == f } } ?: "all" } }

    // Typing on this page searches once the query settles, not per keystroke.
    var query by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) {
        if (typed != query) {
            if (typed.isNotEmpty()) delay(300)
            query = typed
        }
    }

    val cache = remember { LinkedHashMap<String, SearchPage>() }
    var rows by remember { mutableStateOf<List<SearchRowItem>>(emptyList()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(query.isNotEmpty()) }
    var loadingMore by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    /** the search the rows on screen belong to */
    var session by remember { mutableStateOf("") }

    // A search that failed for lack of a connection runs again the moment the connection is back.
    LaunchedEffect(Unit) { container.online.reconnected.collect { if (failed) retry++ } }

    LaunchedEffect(query, filter, retry) {
        val key = "$filter:${query.lowercase()}"
        session = key
        failed = false
        loadingMore = false
        rows = emptyList()
        continuation = null
        loading = false
        if (query.isEmpty()) return@LaunchedEffect
        val cached = cache[key]
        val page = cached ?: run {
            loading = true
            try {
                parsePage(container.recs.searchOnce.page(query, filter))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                loading = false
                return@LaunchedEffect
            }
        }
        if (cached == null) {
            cache[key] = page
            if (cache.size > 60) cache.keys.firstOrNull()?.let { cache.remove(it) }
        }
        rows = page.rows
        continuation = page.continuation
        loading = false
        // the songs a search found are the ones likely to be tapped next
        container.playback.prewarmStreams(page.rows.mapNotNull { it.song }, 8)
    }

    val recentItems = container.recentItems.state.collectAsStateWithLifecycle()
    val recents = container.recents.state.collectAsStateWithLifecycle()
    val library = container.library.state.collectAsStateWithLifecycle()
    val starter = container.recs.starter.content.collectAsStateWithLifecycle()
    val home = rememberSearchHome(container, library.value.liked, starter.value)
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // the next page when the list nears its end
    val nearEnd by remember {
        derivedStateOf {
            val info = list.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 8
        }
    }
    LaunchedEffect(nearEnd, continuation, loading, loadingMore, failed) {
        val token = continuation
        if (!nearEnd || token == null || loading || loadingMore || failed) return@LaunchedEffect
        val at = session
        val f = filter
        continuation = null
        loadingMore = true
        // outside this effect: changing the keys above must not cancel the request
        scope.launch {
            try {
                val page = parsePage(container.music.searchMore(token, f))
                if (session == at) {
                    val seen = rows.mapTo(HashSet()) { it.key }
                    rows = rows + page.rows.filter { seen.add(it.key) }
                    continuation = page.continuation
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                if (session == at) loadingMore = false
            }
        }
    }

    fun rememberSearch(entry: RecentItem?) {
        if (query.isNotEmpty()) container.recents.pushSearch(query)
        if (entry != null) container.recentItems.add(entry)
    }

    val topSong = remember(rows, filter) { if (filter == "all") rows.firstOrNull { it.kind == "top" }?.song else null }
    val topBrowse = remember(rows, filter) {
        if (filter == "all" && topSong == null) rows.firstOrNull { it.kind == "browse" && it.top && it.item?.type != "other" }?.item else null
    }
    val sections = remember(rows, filter) {
        val rest = rows.filter { it.kind != "top" && !(topBrowse != null && it.item?.browseId == topBrowse.browseId) }
        SearchSections.of(rest.map { it.kind to it.item?.type }, filter).map { (title, at) -> title to at.map { rest[it] } }
    }

    // `animate-fade-in`: each new set of results fades in once; paging and scrolling do not repeat it
    val still = LocalAppearance.current.reduceMotion
    val fade = remember(query, filter, loading) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(fade) { fade.animateTo(1f, tween(200, easing = LinearOutSlowInEasing)) }
    val faded = Modifier.graphicsLayer { alpha = fade.value }

    val behind = rememberGraphicsLayer()
    val glass = rememberGraphicsLayer()
    Box(modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().drawWithContent {
            behind.record { this@drawWithContent.drawContent() }
            drawLayer(behind)
        },
        state = list,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = if (query.isNotEmpty()) 64.dp else 0.dp, bottom = 24.dp),
    ) {
        when {
            query.isEmpty() -> {
                val opened = recentItems.value.items
                val searches = recents.value.searches
                if (opened.isEmpty() && searches.isEmpty()) item(key = "top-gap") { Spacer(Modifier.height(12.dp)) }
                if (opened.isNotEmpty()) item(key = "opened") { Box(Modifier.slideUpOnce()) { RecentlyOpened(container, opened) } }
                if (searches.isNotEmpty()) item(key = "searches") { Box(Modifier.slideUpOnce()) { RecentSearches(container, searches) } }
                searchHome(container, home, currentId)
            }
            failed -> item(key = "error") {
                ErrorState(
                    Modifier.fillMaxWidth(), title = "Search didn't go through",
                    body = "This is usually a connection hiccup. Give it another try.", onRetry = { retry++ },
                )
            }
            loading -> item(key = "loading") { ListSkeleton(rows = 9) }
            rows.isEmpty() -> item(key = "none") {
                Column(faded.fillMaxWidth().padding(vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LucideIcon("SearchX", 40.dp, c.inkGhost)
                    BasicText(
                        "No results for \u201C$query\u201D",
                        Modifier.padding(top = 16.dp),
                        style = TextStyle(color = c.inkHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    )
                    BasicText(
                        "Check the spelling, or try a different keyword.",
                        Modifier.padding(top = 6.dp),
                        style = TextStyle(color = c.inkDim, fontSize = 13.sp, textAlign = TextAlign.Center),
                    )
                }
            }
            else -> {
                if (topBrowse != null) item(key = "topBrowse:$filter:$query") {
                    Box(Modifier.slideUpOnce()) { TopBrowseCard(container, topBrowse) {
                        val type = topBrowse.type
                        rememberSearch(
                            if (type == "artist" || type == "album" || type == "playlist") {
                                RecentItem(type, topBrowse.browseId, topBrowse.title, topBrowse.subtitle.orEmpty(), topBrowse.thumb.orEmpty())
                            } else null,
                        )
                    } }
                }
                if (topSong != null) item(key = "topSong:$filter:$query") {
                    Box(Modifier.slideUpOnce()) { TopSongCard(container, topSong) {
                        rememberSearch(RecentItem("song", topSong.id, topSong.title, topSong.artist, topSong.thumb, topSong))
                        container.player.playQueue(listOf(topSong), 0)
                    } }
                }
                for ((title, group) in sections) {
                    if (title.isNotEmpty()) {
                        item(key = "h:$title") {
                            BasicText(
                                title,
                                faded.padding(top = 16.dp, bottom = 6.dp),
                                style = TextStyle(color = c.inkHi, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
                            )
                        }
                    }
                    items(group.size, key = { "$title:${group[it].key}:$it" }) { i ->
                        Column(faded) {
                            val row = group[i]
                            val song = row.song
                            val item = row.item
                            if (song != null) {
                                SongRow(container, song) {
                                    rememberSearch(RecentItem("song", song.id, song.title, song.artist, song.thumb, song))
                                    // just the song tapped: AutoPlay carries on with songs like it
                                    container.player.playQueue(listOf(song), 0)
                                }
                            } else if (item != null) {
                                BrowseRow(container, item) {
                                    val type = item.type
                                    rememberSearch(
                                        if (type == "artist" || type == "album" || type == "playlist") {
                                            RecentItem(type, item.browseId, item.title, item.subtitle.orEmpty(), item.thumb.orEmpty())
                                        } else null,
                                    )
                                }
                            }
                            if (i < group.size - 1) {
                                Box(Modifier.fillMaxWidth().padding(start = 80.dp, end = 12.dp).height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
                            }
                        }
                    }
                }
                if (loadingMore) item(key = "more") { ListSkeleton(Modifier.padding(top = 8.dp), rows = 3) }
            }
        }
    }
}
        if (query.isNotEmpty()) Row(
            Modifier.fillMaxWidth()
                // liquid glass: the rows under the strip show through, softly blurred
                .drawBehind {
                    val scrolled = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / 48.dp.toPx()).coerceIn(0f, 1f)
                    if (scrolled <= 0f) return@drawBehind
                    val blurs = android.os.Build.VERSION.SDK_INT >= 31
                    if (blurs) {
                        glass.record(size = IntSize(size.width.toInt(), size.height.toInt())) { drawLayer(behind) }
                        glass.clip = true
                        glass.renderEffect = BlurEffect(14.dp.toPx(), 14.dp.toPx(), TileMode.Clamp)
                        drawRect(c.base, alpha = scrolled)
                        drawLayer(glass)
                    }
                    drawRect(c.base, alpha = (if (blurs) 0.45f else 0.82f) * scrolled)
                }
                .horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pills(Filters, filter, { container.ui.setSearchFilter(it) }, small = true, height = 36.dp)
            if (loading) Spinner()
        }
    }

/** A row that taps and, held, opens its menu at its middle. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.tapOrHold(container: AppContainer, menu: () -> List<MenuItem>, onClick: () -> Unit): Modifier {
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
        .combinedClickable(
            null, null,
            onLongClick = {
                val items = menu()
                if (items.isNotEmpty()) container.ui.openContextMenu(at.x / density, at.y / density, items)
            },
            onClick = onClick,
        )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowButton(icon: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(28.dp).semantics { contentDescription = label }.combinedClickable(null, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { LucideIcon(icon, 16.dp, LocalColors.current.inkFaint) }
}

@Composable
internal fun SongRow(container: AppContainer, song: Track, onPlay: () -> Unit) {
    val c = LocalColors.current
    val player = container.player.state.collectAsStateWithLifecycle()
    val current by remember(song.id) { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id == song.id } }
    val playing by remember(song.id) { derivedStateOf { current && player.value.playing } }
    val short = Format.shortTitle(song.title)
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .background(if (current) c.inkHi.copy(alpha = 0.08f) else Color.Transparent, RoundedCornerShape(8.dp))
            .tapOrHold(container, { container.trackActions.trackMenuItems(song) }, onPlay)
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
                // search keeps full titles, so you can see why a song matched
                FitText(song.title, TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp), Modifier.weight(1f))
            }
            FitText(song.artist, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            RowButton("ListStart", "Play next") {
                container.player.addToQueue(listOf(song), true)
                container.ui.toast("\"$short\" plays next")
            }
            RowButton("ListPlus", "Add to queue") {
                val added = container.player.addToQueue(listOf(song))
                container.ui.toast(if (added > 0) "Added to queue" else "Already in your queue")
            }
        }
        if (song.duration > 0) {
            BasicText(Format.fmtTime(song.duration.toDouble()), style = TextStyle(color = c.inkFaint, fontSize = 13.sp, fontFeatureSettings = "tnum"), maxLines = 1)
        }
        val density = LocalDensity.current.density
        var more by remember { mutableStateOf(Offset.Zero) }
        RowButton(
            "MoreVertical", "More options for ${song.title}",
            Modifier.onGloballyPositioned { more = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) },
        ) {
            container.ui.openContextMenu(more.x / density, more.y / density, container.trackActions.trackMenuItems(song))
        }
    }
}

@Composable
private fun BrowseRow(container: AppContainer, item: BrowseItem, onOpened: () -> Unit) {
    val c = LocalColors.current
    val artist = item.type == "artist"
    fun open() {
        onOpened()
        val name = when {
            artist || item.browseId.startsWith("UC") -> ViewName.ARTIST
            item.type == "album" -> ViewName.ALBUM
            item.type == "playlist" -> ViewName.YTPLAYLIST
            item.type == "podcast" -> ViewName.PODCAST
            else -> null
        }
        if (name != null) container.ui.navigate(View(name, item.browseId))
        else container.ui.toast("This result isn't browsable on Blutheist desktop")
    }
    val label = when (item.type) {
        "album" -> "Album"
        "artist" -> "Artist"
        "playlist" -> "Playlist"
        "podcast" -> "Podcast"
        else -> "More"
    }
    Row(
        Modifier.fillMaxWidth().height(68.dp)
            .tapOrHold(container, { container.trackActions.browseMenuItems(item) }, ::open)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val shape = if (artist) CircleShape else RoundedCornerShape(8.dp)
        Artwork(item.thumb.orEmpty(), Modifier.size(52.dp).clip(shape), radius = if (artist) 26.dp else 8.dp)
        Column(Modifier.weight(1f)) {
            FitText(item.title, TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp), Modifier.fillMaxWidth())
            FitText(item.subtitle?.takeIf { it.isNotEmpty() } ?: label, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
        }
    }
}
