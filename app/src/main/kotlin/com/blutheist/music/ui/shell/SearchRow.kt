package com.blutheist.music.ui.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.YouTubeListLink
import com.blutheist.music.backend.Track
import com.blutheist.music.data.*
import com.blutheist.music.data.TrackJson
import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.recs.Recs
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.track(): Track? = TrackJson.decode(this["track"] as? JsonObject)
private fun JsonObject.browse(): BrowseItem? = (this["browse"] as? JsonObject)?.let {
    BrowseItem(it.text("type") ?: return null, it.text("browseId") ?: return null, it.text("title") ?: "", it.text("subtitle"), it.text("thumb"))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.tap(onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier =
    this.combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = onLong, onClick = onClick)

/** TopBar.tsx `.sx-search`: field, Explore compass, type-ahead and recent searches. With the string wave of StringWave.kt. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchRow(container: AppContainer) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val ui = container.ui
    val focus = LocalFocusManager.current
    // a removed field reports no blur; Back must not think it is still focused
    DisposableEffect(Unit) { onDispose { container.shellNav.mobile.setSearchFocused(false) } }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val suggest = remember {
        SearchSuggest<JsonObject, JsonObject>(
            scope,
            fetch = { q -> (container.music.getSuggestions(q)["items"] as? JsonArray)?.filterIsInstance<JsonObject>() },
            rows = { q -> container.recs.searchOnce.page(q, "all") },
            merge = { items, page ->
                val rows = page["rows"] as? JsonArray ?: JsonArray(emptyList())
                runCatching {
                    Json.parseToJsonElement(NativeBridge.ytmParse(22, JsonArray(items).toString(), rows.toString()))
                        .jsonArray.filterIsInstance<JsonObject>()
                }.getOrDefault(items)
            },
            isLink = { Recs.youtubeLink(it) != null || YouTubeListLink.parse(it) != null || Recs.isSpotifyLink(it) },
        )
    }
    val uiState by ui.state.collectAsStateWithLifecycle()
    val query = uiState.searchQuery
    val s by suggest.state.collectAsStateWithLifecycle()
    val recents by container.recents.state.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(query)) }
    if (field.text != query) field = TextFieldValue(query, TextRange(query.length))
    LaunchedEffect(query, focused) { suggest.update(query, focused) }
    val requester = remember { FocusRequester() }
    val mobile by container.shellNav.mobile.state.collectAsStateWithLifecycle()
    LaunchedEffect(mobile.searchWanted) {
        if (!mobile.searchWanted) return@LaunchedEffect
        // once Home has painted, so typing starts at once (PlaylistView.tsx: 80 ms)
        delay(80)
        runQuietly { requester.requestFocus() }
        container.shellNav.mobile.wantSearch(false)
    }

    fun leave() { suggest.close(); focus.clearFocus() }
    fun submit(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        ui.setSearchQuery(t)
        if (Recs.youtubeLink(t) == null && YouTubeListLink.parse(t) == null && !Recs.isSpotifyLink(t)) container.recents.pushSearch(t)
        leave()
        ui.navigate(View(ViewName.SEARCH))
    }
    fun openItem(item: JsonObject) {
        if (query.isNotBlank()) container.recents.pushSearch(query.trim())
        leave()
        val track = item.track()
        val b = item.browse()
        if (track != null) {
            container.recentItems.add(RecentItem("song", track.id, track.title, track.artist, track.thumb.orEmpty(), track))
            container.player.playQueue(listOf(track), 0)
        } else if (b != null) {
            if (b.type == "artist" || b.type == "album" || b.type == "playlist")
                container.recentItems.add(RecentItem(b.type, b.browseId, b.title, b.subtitle.orEmpty(), b.thumb.orEmpty()))
            val name = when {
                b.type == "artist" || b.browseId.startsWith("UC") -> ViewName.ARTIST
                b.type == "album" -> ViewName.ALBUM
                b.type == "playlist" -> ViewName.YTPLAYLIST
                else -> ViewName.PODCAST
            }
            ui.navigate(View(name, b.browseId))
        }
    }

    var size by remember { mutableStateOf(IntSize.Zero) }
    val wave = remember { StringWaveState { container.settings.state.value.reduceAnimation } }
    var tappedAt by remember { mutableLongStateOf(0L) }
    wave.width = (size.width / density.density).toDouble()
    LaunchedEffect(focused) { wave.focus(focused, android.os.SystemClock.uptimeMillis() - tappedAt < 300) }
    val glow by animateFloatAsState(if (focused) 0.09f else 0.055f, tween(500), label = "sx-bg")
    Box {
        Row(
            Modifier.fillMaxWidth().height(46.dp).onSizeChanged { size = it }
                .stringWave(wave, !dark) { tappedAt = android.os.SystemClock.uptimeMillis() }.clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(0f to c.tint.copy(alpha = glow), 0.94f to c.tint.copy(alpha = 0f)))
                .padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val lens = if (focused) c.inkHi else c.inkDim
            Canvas(Modifier.size(20.dp).scale(if (focused) 1.08f else 1f)) { icon("M17.5 11a6.5 6.5 0 1 1-13 0a6.5 6.5 0 1 1 13 0M20 20l-3.8-3.8", lens, 1.7f) }
            BasicTextField(
                field,
                onValueChange = { v ->
                    if (v.text.length > 400) return@BasicTextField
                    val changed = v.text != query
                    if (changed) {
                        // caret = field padding 20 + glass 20 + gap 12 + the text before it
                        val paint = android.graphics.Paint().apply { textSize = with(density) { 16.sp.toPx() } }
                        val x = 54.0 + paint.measureText(v.text, 0, v.selection.start.coerceIn(0, v.text.length)) / density.density
                        val amp = if (v.text.length < query.length) -1.1 else -2.1 - kotlin.random.Random.nextDouble() * 1.1
                        wave.pluck(x.coerceIn(8.0, maxOf(8.0, wave.width - 8)), amp, 3.5)
                    }
                    field = v
                    // a pasted song link searches at once
                    // so does a pasted playlist or Mix link: many characters at once, unlike typing
                    val pastedList = v.text.length - query.length > 1 && (YouTubeListLink.parse(v.text) != null || Recs.isSpotifyLink(v.text))
                    if (changed && (Recs.youtubeLink(v.text)?.text("kind") == "video" || pastedList)) submit(v.text)
                    else if (changed) ui.setSearchQuery(v.text)
                },
                modifier = Modifier.weight(1f).focusRequester(requester).onFocusChanged { focused = it.isFocused; container.shellNav.mobile.setSearchFocused(it.isFocused); if (it.isFocused) suggest.focus() }
                    .semantics { contentDescription = "Search" },
                singleLine = true,
                textStyle = TextStyle(color = c.inkHi, fontSize = 16.sp, letterSpacing = 0.005.em),
                cursorBrush = SolidColor(c.inkHi),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    val pick = suggest.picked()
                    if (pick?.text("kind") != null) openItem(pick) else submit(pick?.text("text") ?: query)
                }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (field.text.isEmpty()) androidx.compose.foundation.text.BasicText(
                            "What do you want to play?", maxLines = 1,
                            style = TextStyle(color = c.inkDim.copy(alpha = if (focused) 0.34f else 0.75f), fontSize = 16.sp),
                        )
                        inner()
                    }
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (query.isNotBlank()) Box(
                    Modifier.size(36.dp).semantics { contentDescription = "Clear search" }.tap {
                        ui.setSearchQuery(""); suggest.clear(); focus.clearFocus()
                        if (ui.state.value.view.name == ViewName.SEARCH) ui.navigate(View(ViewName.HOME))
                    },
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(20.dp)) { icon("M6 6l12 12M18 6 6 18", c.inkDim.copy(alpha = 0.75f), 1.7f) } }
                Box(Modifier.padding(start = 4.dp, end = 6.dp).size(1.dp, 22.dp).background(c.tint.copy(alpha = if (focused) 0.28f else 0.10f)))
                Compass(container, uiState.view.name == ViewName.EXPLORE)
            }
        }

        val history = SearchSuggest.historyOpen(focused, s.open, recents.searches.size, query)
        if ((focused && s.open && s.items.isNotEmpty()) || history) {
            val screen = LocalConfiguration.current.screenHeightDp.dp
            val below = size.height + with(density) { 16.dp.roundToPx() }
            Popup(offset = IntOffset(0, below)) {
                val enter = remember { Animatable(0f) }
                LaunchedEffect(Unit) { enter.animateTo(1f, tween(170, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f))) }
                Column(
                    Modifier.width(with(density) { size.width.toDp() })
                        .graphicsLayer {
                            alpha = enter.value
                            translationY = -4.dp.toPx() * (1f - enter.value)
                            scaleX = 0.965f + 0.035f * enter.value; scaleY = scaleX
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        }
                        .heightIn(max = minOf(screen * 0.58f, 440.dp))
                        .shadow(16.dp, RoundedCornerShape(16.dp))
                        .background(if (dark) Color(0xFF18181B) else Color(0xFFFFFDF8), RoundedCornerShape(16.dp))
                        .border(1.dp, c.tint.copy(alpha = 0.075f), RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(6.dp),
                ) {
                    if (history) {
                        Row(Modifier.fillMaxWidth().height(36.dp).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label("Recent searches", 12, c.inkHi.copy(alpha = 0.45f), FontWeight.SemiBold, Modifier.weight(1f))
                            Label("Clear all", 12, c.inkHi.copy(alpha = 0.55f), FontWeight.Medium, Modifier.tap { container.recents.clearSearches() }.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        recents.searches.forEach { q ->
                            var at by remember { mutableStateOf(Offset.Zero) }
                            MenuRow(44, false, Modifier.onGloballyPositioned { at = it.positionInWindow() }.tap(onLong = {
                                leave()
                                ui.openContextMenu(at.x / density.density, at.y / density.density, listOf(
                                    MenuItem(label = "Search \"$q\"", icon = "Search", action = { submit(q) }),
                                    MenuItem(label = "Remove from recent searches", icon = "X", separatorBefore = true, action = { container.recents.removeSearch(q) }),
                                ))
                            }) { submit(q) }) {
                                LucideIcon("History", 16.dp, c.inkHi.copy(alpha = 0.55f))
                                FitText(q, TextStyle(color = c.inkHi, fontSize = 14.sp), Modifier.weight(1f))
                                // the ✕ is transparent until focused on the original (group-hover), but still tappable
                                Box(Modifier.size(28.dp).semantics { contentDescription = "Remove \"$q\" from recent searches" }.tap { container.recents.removeSearch(q) })
                            }
                        }
                    } else {
                        MenuRow(44, s.active == 0, Modifier.tap { submit(query) }) {
                            LucideIcon("Search", 16.dp, c.inkHi.copy(alpha = 0.55f))
                            FitText("Search “${query.trim()}”", TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.Medium), Modifier.weight(1f))
                        }
                        s.items.forEachIndexed { i, item ->
                            val kind = item.text("kind")
                            val label = item.text("text").orEmpty()
                            if (kind != null) {
                                var at by remember { mutableStateOf(Offset.Zero) }
                                MenuRow(56, s.active == i + 1, Modifier.onGloballyPositioned { at = it.positionInWindow() }.tap(onLong = {
                                    val menu = item.track()?.let { container.trackActions.trackMenuItems(it) }
                                        ?: item.browse()?.let { container.trackActions.browseMenuItems(it) }.orEmpty()
                                    if (menu.isNotEmpty()) { leave(); ui.openContextMenu(at.x / density.density, at.y / density.density, menu) }
                                }) { openItem(item) }) {
                                    Artwork(item.text("thumb"), Modifier.size(44.dp), radius = if (kind == "artist") 22.dp else 6.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        FitText(label, TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                                        FitText(item.text("subtitle").orEmpty(), TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 12.sp))
                                    }
                                }
                            } else MenuRow(44, s.active == i + 1, Modifier.tap { submit(label) }) {
                                LucideIcon("Search", 16.dp, c.inkHi.copy(alpha = 0.55f))
                                FitText(label, TextStyle(color = c.inkHi, fontSize = 14.sp), Modifier.weight(1f))
                                Box(Modifier.size(28.dp).semantics { contentDescription = "Fill in \"$label\"" }.tap { ui.setSearchQuery(label) }, contentAlignment = Alignment.Center) {
                                    LucideIcon("ArrowUpLeft", 16.dp, c.inkHi.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String, size: Int, color: Color, weight: FontWeight, modifier: Modifier) =
    androidx.compose.foundation.text.BasicText(text, modifier, TextStyle(color = color, fontSize = size.sp, fontWeight = weight))

@Composable
private fun MenuRow(height: Int, active: Boolean, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) c.tint.copy(alpha = 0.08f) else Color.Transparent).then(modifier).padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** `.sx-compass`: 40 px ring; a tap spins the needle (45° → 765°, 1 s) and opens Explore. */
@Composable
private fun Compass(container: AppContainer, on: Boolean) {
    val c = LocalColors.current
    var spins by remember { mutableIntStateOf(0) }
    val turn = remember { Animatable(45f) }
    LaunchedEffect(spins) {
        if (spins == 0 || container.settings.state.value.reduceAnimation) return@LaunchedEffect
        turn.snapTo(45f)
        turn.animateTo(765f, tween(1000, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
    }
    Box(
        Modifier.padding(start = 2.dp).size(40.dp).clip(CircleShape)
            .background(c.tint.copy(alpha = if (on) 0.12f else 0.02f))
            .border(1.4.dp, c.tint.copy(alpha = if (on) 0.9f else 0.58f), CircleShape)
            .semantics { contentDescription = "Explore" }
            .tap { spins++; container.ui.navigate(View(ViewName.EXPLORE)) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            icon("M21.6 12a9.6 9.6 0 1 1-19.2 0a9.6 9.6 0 1 1 19.2 0", c.tint.copy(alpha = 0.9f), 1.2f)
            icon("M12 2.4v1.9M12 19.7v1.9M2.4 12h1.9M19.7 12h1.9", c.tint.copy(alpha = 0.6f), 1.2f)
            rotate(turn.value) {
                icon("M12 6.4 13.9 12H10.1z", c.inkHi, null)
                icon("M12 6.4 13.9 12H10.1z", c.inkHi, 0.6f)
                icon("M12 17.6 13.9 12H10.1z", c.tint.copy(alpha = 0.8f), 1f)
                drawCircle(Color(0xFF09090A), 1.1.dp.toPx())
                drawCircle(c.inkHi, 1.1.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/** An SVG path on a 24-unit box filling the canvas; [width] null = filled. */
private fun DrawScope.icon(d: String, color: Color, width: Float?) {
    val path = PathParser().parsePathString(d).toPath()
    scale(size.width / 24f, pivot = Offset.Zero) {
        drawPath(path, color, style = if (width == null) Fill else Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
