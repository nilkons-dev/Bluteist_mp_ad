package com.blutheist.music.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.recs.tasteProfileNow
import com.blutheist.music.ui.HomeMath
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A list scroll position as the one Int that history and tab memory keep. */
private const val INDEX_STEP = 1_000_000
private val SWAP = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun greetingNow() = HomeMath.greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))

private data class FeedKey(val signature: String, val versions: List<Int>)

private class Feed(val sections: List<JsonObject>, val profiled: Boolean)

/** `useHomeFeed`: reruns when the profile signature, a manual refresh or a cache version moves; a newer run cancels the old. */
@Composable
private fun rememberHomeFeed(container: AppContainer): State<Feed> = produceState(Feed(emptyList(), false), container) {
    container.ready.await()
    val profile = combine(
        container.library.state, container.recents.state, container.listening.state,
        container.journal.version, container.homeEngagement.hiddenVersion,
    ) { _, _, _, _, _ -> }.conflate().map { tasteProfileNow(container) }.flowOn(Dispatchers.Default)
    val recs = container.recs
    val versions = combine(
        container.ui.state.map { it.homeReloadNonce }.distinctUntilChanged(),
        recs.bundles.version, recs.feed.version, recs.queries.version, container.homeEngagement.hiddenVersion,
    ) { a, b, c, d, e -> listOf(a, b, c, d, e) }
    combine(profile, versions) { p, v -> FeedKey((p["signature"] as? JsonPrimitive)?.contentOrNull.orEmpty(), v) to p }
        .distinctUntilChangedBy { it.first }
        .collectLatest { (_, p) ->
            try {
                recs.feed.run(p) { next -> value = Feed(next.filterIsInstance<JsonObject>(), true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Home", "feed", e)
                value = Feed(value.sections, true)
            }
        }
}

/** A press inside a section counts for its kind (`onClickCapture`): a finger that lifts without having moved. */
private fun Modifier.countTaps(onTap: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            if (!change.pressed) {
                onTap()
                break
            }
        }
    }
}

/** views/HomeView.tsx as the phone shows it: its song rows live in Quick picks, the artist shelves sit at the bottom. */
@Composable
fun HomeView(container: AppContainer) {
    val c = LocalColors.current
    val feed by rememberHomeFeed(container)
    val sections = feed.sections
    val starter by container.recs.starter.content.collectAsState()
    LaunchedEffect(Unit) {
        container.ready.await()
        // held until the launch intro has handed over
        container.recs.introDone.await()
        container.recs.starter.ensure()
    }
    // artist rows are the page's last
    val shelves = remember(starter) {
        val (artists, rest) = (starter?.get("shelves") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().partition { it.str("kind") == "artists" }
        rest + artists
    }
    var greeting by remember { mutableStateOf(greetingNow()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(300_000)
            greeting = greetingNow()
        }
    }
    val ordered = remember(sections) {
        val (artists, rest) = sections.filter { it.str("layout") != "songrows" }.partition { s ->
            val items = s.objects("items")
            items.isNotEmpty() && items.count { it.str("style") == "artist" } * 2 > items.size
        }
        rest + artists
    }
    val quick = remember(sections, starter) {
        val rows = sections.filter { it.str("layout") == "songrows" }
            .flatMap { (it["rows"] as? JsonArray).orEmpty() }
            .flatMap { (it as? JsonArray).orEmpty() }
            .mapNotNull { TrackJson.decode(it) }
        val others = sections.filter { it.str("layout") != "songrows" }
            .flatMap { it.objects("items") }
            .filter { it.str("style") == "track" }
            .mapNotNull { TrackJson.decode(it["track"]) }
        val pool = (starter?.get("songs") as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it) }
        HomeMath.quickPicks(rows, others, pool, { it.id }, { it.episode == true })
    }
    val personal = remember(sections) { sections.any { it.str("layout") == "songrows" } }

    val mayLikeState by container.recs.mayLike.state.collectAsState()
    val mayLike = remember(mayLikeState.saved?.rows, quick) {
        val rows = mayLikeState.saved?.rows.orEmpty().filterIsInstance<JsonObject>()
        val tracks = rows.map { row -> (row["tracks"] as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it) } }
        HomeMath.mayLikeRows(tracks, quick.map { it.id }, Track::id)
            .map { (n, list) -> (rows[n].str("id") ?: "$n") to list }
    }

    // two provider shelves may share an id, and a lazy list's keys must not
    val drawn = remember(ordered) {
        val seen = HashMap<String, Int>()
        ordered.map { s ->
            val id = s.str("id").orEmpty()
            val n = seen.merge(id, 1, Int::plus) ?: 1
            "s-$id#$n" to s
        }
    }

    // the card touched last shows its Play button (the web app's sticky hover)
    var touched by remember { mutableStateOf<String?>(null) }

    // a refresh: one soft fade now, and once more when the new songs have arrived
    val still = LocalAppearance.current.reduceMotion
    val nonce by remember { container.ui.state.map { it.homeReloadNonce }.distinctUntilChanged() }
        .collectAsState(container.ui.state.value.homeReloadNonce)
    val signature = remember(sections) {
        sections.joinToString("|") { s ->
            val items = s.objects("items")
            val first = items.firstOrNull()
            val id = first?.let { f -> (f[f.str("style")] as? JsonObject)?.str("id") ?: f.str("id") }.orEmpty()
            "${s.str("id")}:${items.size}:$id"
        }
    }
    val swap = remember { Animatable(1f) }
    var waiting by remember { mutableStateOf(false) }
    var fades by remember { mutableIntStateOf(0) }
    LaunchedEffect(nonce) {
        if (nonce != 0) {
            waiting = true
            fades++
        }
    }
    LaunchedEffect(signature) {
        if (waiting) {
            waiting = false
            fades++
        }
    }
    LaunchedEffect(fades) {
        if (fades == 0 || still) return@LaunchedEffect
        swap.snapTo(0f)
        swap.animateTo(1f, tween(550, easing = SWAP))
    }

    val list = rememberLazyListState()
    DisposableEffect(list) {
        container.ui.readViewScroll = { list.firstVisibleItemIndex * INDEX_STEP + list.firstVisibleItemScrollOffset }
        onDispose { container.ui.readViewScroll = { 0 } }
    }
    val pending by remember { container.ui.state.map { it.pendingScroll }.distinctUntilChanged() }.collectAsState(null)
    LaunchedEffect(pending, sections.size) {
        val to = pending ?: return@LaunchedEffect
        // a deeper position waits until the sections are back
        if (to != 0 && sections.isEmpty()) return@LaunchedEffect
        list.scrollToItem(to / INDEX_STEP, to % INDEX_STEP)
        container.ui.clearPendingScroll()
    }

    LazyColumn(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = 0.35f + 0.65f * swap.value
            translationY = (1f - swap.value) * 8.dp.toPx()
        },
        state = list,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 24.dp),
    ) {
        item("greeting") {
            BasicText(
                greeting, Modifier.padding(bottom = 14.dp),
                style = TextStyle(color = c.inkHi, fontSize = 28.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em),
            )
        }
        item("shortcuts") { Gap { HomeShortcuts(container) } }
        if (mayLike.isNotEmpty()) item("may-like") {
            Gap {
                Shelf("You may like") {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        for ((id, tracks) in mayLike) {
                            ShelfScroller(Modifier.semantics { contentDescription = id }) {
                                items(tracks, key = { it.id }) { t -> MayLikeCard(container, t, touched == "ml-$id-${t.id}") { touched = "ml-$id-${t.id}" } }
                            }
                        }
                    }
                }
            }
        }
        if (quick.size >= 4) item("quick") {
            Gap { QuickPicks(container, quick, if (feed.profiled && personal) "In the vein of what you play" else "Popular right now, to start you off") }
        }
        // the crate is drawn from a later step: no empty gap for it meanwhile
        items(drawn, key = { it.first }) { (_, section) ->
            Gap {
                Box(Modifier.countTaps { container.homeEngagement.tap(section.str("kind").orEmpty()) }) {
                    SectionView(container, section, touched) { touched = it }
                }
            }
        }
        items(shelves, key = { "st-" + it.str("id") }) { shelf ->
            Gap { StarterShelf(container, shelf, touched) { touched = it } }
        }
        if (!feed.profiled) item("loading") {
            Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                ShelfSkeleton()
                ShelfSkeleton()
            }
        }
    }
}

/** mobile/StarterShelves.tsx: one row of the market's songs, albums, artists or playlists. */
@Composable
private fun StarterShelf(container: AppContainer, shelf: JsonObject, touched: String?, onTouch: (String) -> Unit) {
    val c = LocalColors.current
    // "songs" → "track", "albums" → "album", …
    val field = shelf.str("kind").orEmpty()
    val kind = if (field == "songs") "track" else field.removeSuffix("s")
    val items = remember(shelf) { shelf.objects(field) }
    Column(Modifier.fillMaxWidth().slideUpOnce()) {
        BasicText(
            shelf.str("title").orEmpty(), Modifier.padding(bottom = 8.dp),
            style = TextStyle(color = c.inkHi, fontSize = 19.sp, lineHeight = 21.85.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em),
        )
        ShelfScroller {
            itemsIndexed(items) { i, item ->
                val key = "st-${shelf.str("id")}-$i"
                ShelfItemCard(container, kind, JsonObject(mapOf(kind to item)), touched == key, { onTouch(key) })
            }
        }
    }
}

/** space-y-7 under the greeting. */
@Composable
private fun Gap(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(bottom = 28.dp)) { content() }
}

@Composable
private fun MayLikeCard(container: AppContainer, track: Track, active: Boolean, onTouch: () -> Unit) {
    val item = remember(track) { JsonObject(mapOf("track" to Json.encodeToJsonElement(Track.serializer(), track))) }
    ShelfItemCard(container, "track", item, active, onTouch) { homeTrackMenu(container, it) }
}

/** One section drawn the way it asks to be (the builder's JSON). */
@Composable
private fun SectionView(container: AppContainer, section: JsonObject, touched: String?, onTouch: (String) -> Unit) {
    val layout = section.str("layout")
    val id = section.str("id").orEmpty()
    if (layout == "crate") {
        Crate(container, section.str("title").orEmpty(), section.objects("playlists"), touched == "crate-$id") { onTouch("crate-$id") }
        return
    }
    if (layout == "yt-shelf") {
        val shelf = section["shelf"] as? JsonObject
        if (shelf != null) {
            HomeShelfView(container, shelf.str("title").orEmpty(), shelf.objects("items"), touched, onTouch)
            return
        }
    }
    val items = remember(section) { section.objects("items") }
    val body: @Composable () -> Unit = {
        when (layout) {
            "moods" -> MoodChips(container, (section["moods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            "list" -> TrackColumns(container, items.filter { it.str("style") == "track" })
            else -> ShelfScroller {
                itemsIndexed(items) { i, item ->
                    val style = item.str("style") ?: return@itemsIndexed
                    val key = "$id-$style-$i"
                    val active = touched == key
                    val touch = { onTouch(key) }
                    when (style) {
                        "mix" -> MixCard(container, item, active, touch)
                        "side" -> SideCard(container, item, active, touch)
                        "radio" -> RadioCard(container, item, active, touch)
                        "track" -> ShelfItemCard(container, style, item, active, touch) { homeTrackMenu(container, it) }
                        else -> ShelfItemCard(container, style, item, active, touch)
                    }
                }
            }
        }
    }
    val eyebrow = section["eyebrow"] as? JsonObject
    if (eyebrow != null) {
        Column(Modifier.fillMaxWidth().slideUpOnce()) {
            EyebrowHeader(eyebrow.str("label").orEmpty(), eyebrow.str("name").orEmpty(), eyebrow.str("thumb")) {
                eyebrow.str("artistId")?.let { container.ui.navigate(View(ViewName.ARTIST, it)) }
            }
            body()
        }
    } else {
        Shelf(section.str("title").orEmpty(), subtitle = section.str("subtitle")) { body() }
    }
}

/** Cold-start browse chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoodChips(container: AppContainer, moods: List<String>) {
    val c = LocalColors.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (mood in moods) {
            BasicText(
                mood,
                Modifier.press(0.97f) {
                    container.ui.setSearchQuery(mood)
                    container.ui.navigate(View(ViewName.SEARCH))
                }.background(c.inkHi.copy(alpha = 0.05f), CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
                style = TextStyle(color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
        }
    }
}
