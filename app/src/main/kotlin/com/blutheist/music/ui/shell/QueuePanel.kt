package com.blutheist.music.ui.shell

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.State
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlinx.coroutines.launch
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.autoplayTail
import com.blutheist.music.data.isRadioSeed
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.EqBars
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.Switch
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format

/** A list row's key: the same song may sit in the queue twice. */
private fun queueKeys(list: List<Track>, seen: HashMap<String, Int>): List<String> = list.map {
    val n = seen[it.id] ?: 0
    seen[it.id] = n + 1
    "${it.id}#$n"
}

/**
 * `QueuePanel` of components/RightRail.tsx inside the phone's sheet: Queue and Recently played.
 * Holding an upcoming row lifts it to drag it elsewhere in its group (lib/useSortable.ts); released unmoved, its menu opens.
 */
@Composable
fun QueuePanel(container: AppContainer, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    var recent by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            QueueTab("Queue", !recent) { recent = false }
            QueueTab("Recently played", recent) { recent = true }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                QueueButton("Close queue", 36.dp, { container.ui.closeRightPanel() }) { LucideIcon("X", 18.dp, c.inkHi.copy(alpha = 0.55f)) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.08f)))
        if (recent) RecentList(container, Modifier.weight(1f)) else UpNext(container, Modifier.weight(1f))
    }
}

@Composable
private fun RowScope.QueueTab(label: String, on: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    Column(
        Modifier.width(IntrinsicSize.Max).fillMaxHeight()
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 4.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicText(
                label,
                style = TextStyle(color = if (on) c.inkHi else c.inkHi.copy(alpha = 0.55f), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
                maxLines = 1,
            )
        }
        if (on) Box(Modifier.fillMaxWidth().height(3.dp).background(c.inkHi, RoundedCornerShape(3.dp))) else Box(Modifier.height(3.dp))
    }
}

@Composable
private fun QueueButton(label: String, size: Dp, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        Modifier.size(size)
            .semantics { contentDescription = label }
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
private fun QueueEmpty(text: String) {
    BasicText(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 24.dp),
        style = TextStyle(color = LocalColors.current.inkHi.copy(alpha = 0.45f), fontSize = 13.sp, lineHeight = 19.5.sp, textAlign = TextAlign.Center),
    )
}

@Composable
private fun UpNext(container: AppContainer, modifier: Modifier) {
    val c = LocalColors.current
    val player = container.player.state.collectAsStateWithLifecycle()
    val settings = container.settings.state.collectAsStateWithLifecycle()
    val library = container.library.state.collectAsStateWithLifecycle()
    val room = container.room.view.collectAsStateWithLifecycle()
    val info = container.autoplay.info.collectAsStateWithLifecycle()
    // only what the list shows: the playback clock must not rebuild it
    val queue by remember { derivedStateOf { player.value.queue } }
    val index by remember { derivedStateOf { player.value.index } }
    val tail by remember { derivedStateOf { autoplayTail(player.value) } }
    val playing by remember { derivedStateOf { player.value.playing } }
    val repeating by remember { derivedStateOf { player.value.repeat != com.blutheist.music.data.RepeatMode.OFF } }
    val autoplay by remember { derivedStateOf { settings.value.autoplay } }
    val inRoom by remember { derivedStateOf { room.value.state != null } }
    val liked by remember { derivedStateOf { library.value.liked.mapTo(HashSet()) { it.id } } }

    val current = queue.getOrNull(index)
    Column(modifier.fillMaxWidth()) {
        BasicText(
            "NOW PLAYING",
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            style = TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.18.em),
        )
        if (current == null) {
            QueueEmpty("Nothing playing — start a track to see your queue here.")
        } else {
            Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                CurrentRow(container, current, playing)
            }

            val suggestionsAt = (queue.size - tail).coerceAtLeast(0)
            val own = if (index + 1 < suggestionsAt) queue.subList(index + 1, suggestionsAt) else emptyList()
            val suggestions = queue.subList(suggestionsAt, queue.size)
            val seen = HashMap<String, Int>()
            val ownKeys = queueKeys(own, seen)
            val suggestionKeys = queueKeys(suggestions, seen)
            val note = when {
                inRoom -> "Everyone in the room hears this queue"
                suggestions.isNotEmpty() -> "Suggested by AutoPlay" + (info.value.seedTitle?.takeIf { it.isNotEmpty() }?.let { " · similar to $it" } ?: "")
                !autoplay -> "AutoPlay is off: the music stops after your last song"
                repeating -> "AutoPlay is paused while repeat is on"
                !isRadioSeed(queue.lastOrNull()?.id) -> "AutoPlay isn't available after local files"
                queue.lastOrNull()?.episode == true -> "AutoPlay doesn't continue after podcast episodes"
                info.value.loading -> "AutoPlay is finding similar songs…"
                else -> "AutoPlay keeps the music going with similar songs"
            }

            val list = rememberLazyListState()
            val drag = remember { QueueDragState() }
            val signature = remember(queue, index, tail) { "$index:$tail:" + queue.drop(index.coerceAtLeast(0)).joinToString(",") { it.id } }
            val groups = rememberUpdatedState(
                listOf(
                    QueueGroup(ownKeys, own, index + 1),
                    QueueGroup(suggestionKeys, suggestions, suggestionsAt),
                ),
            )
            val held = drag.held?.takeIf { it.signature == signature }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize().queueDrag(container, list, drag, groups, rememberUpdatedState(signature)),
                state = list,
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item(key = "head") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BasicText(
                            if (inRoom) "Up next in the room" else "Up next",
                            Modifier.weight(1f),
                            style = TextStyle(color = c.inkHi, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
                        )
                        if (own.isNotEmpty()) {
                            BasicText(
                                "Clear",
                                Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { container.player.clearUpcoming() },
                                style = TextStyle(color = c.inkHi.copy(alpha = 0.75f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            )
                        }
                        if (!inRoom) {
                            BasicText("AutoPlay", style = TextStyle(color = c.inkHi.copy(alpha = 0.7f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold))
                            Switch(autoplay, { container.settings.setAutoplay(it) }, label = "AutoPlay")
                        }
                    }
                }
                if (own.isEmpty() && suggestions.isEmpty()) {
                    item(key = "none") {
                        BasicText(
                            "Your queue is empty.",
                            Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
                            style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 13.sp),
                        )
                    }
                }
                items(own.size, key = { ownKeys[it] }) { p ->
                    val track = own[p]
                    QueueRow(container, track, { container.player.jumpTo(index + 1 + p) }, { container.trackActions.trackMenuItems(track) },
                        Modifier.slide(held, ownKeys, p), draggable = own.size > 1) {
                        QueueButton("Remove from queue", 28.dp, {
                            container.ui.setTintThumb(null)
                            container.player.removeAt(index + 1 + p)
                        }) { LucideIcon("X", 14.dp, c.inkHi.copy(alpha = 0.45f)) }
                    }
                }
                item(key = "autoplay-line") {
                    BasicText(
                        note,
                        Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
                        style = TextStyle(color = c.inkHi.copy(alpha = 0.5f), fontSize = 12.sp, lineHeight = 16.5.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
                items(suggestions.size, key = { suggestionKeys[it] }) { n ->
                    val track = suggestions[n]
                    val isLiked = track.id in liked
                    QueueRow(container, track, { container.player.jumpTo(suggestionsAt + n) }, { container.trackActions.trackMenuItems(track) },
                        Modifier.slide(held, suggestionKeys, n), draggable = suggestions.size > 1) {
                        QueueButton("Like", 28.dp, { container.library.toggleLike(track) }) {
                            val ink = c.inkHi.copy(alpha = 0.55f)
                            LucideIcon("Heart", 14.dp, ink, fill = if (isLiked) ink else null)
                        }
                        QueueButton("Don't play this", 28.dp, {
                            container.ui.setTintThumb(null)
                            container.autoplay.dontPlay(suggestionsAt + n)
                        }) { LucideIcon("ThumbsDown", 14.dp, c.inkHi.copy(alpha = 0.55f)) }
                    }
                }
            }
            if (held != null) LiftedRow(container, held)
            }
        }
    }
}

@Composable
private fun RecentList(container: AppContainer, modifier: Modifier) {
    val c = LocalColors.current
    val library = container.library.state.collectAsStateWithLifecycle()
    val history by remember { derivedStateOf { library.value.history.take(50) } }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (history.isEmpty()) {
            item { QueueEmpty("Nothing here yet — tracks you play land in Recently played.") }
        } else {
            item {
                Box(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp), contentAlignment = Alignment.CenterEnd) {
                    BasicText(
                        "Clear recently played",
                        Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { container.trackActions.confirmClearHistory() },
                        style = TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 12.sp),
                    )
                }
            }
            items(history.size) { i ->
                val track = history[i]
                QueueRow(container, track, { container.player.playTrack(track) }, { container.trackActions.historyMenuItems(track) }) {
                    QueueButton("Remove from Recently played", 28.dp, { container.library.removeFromHistory(track.id) }) {
                        LucideIcon("X", 14.dp, c.inkHi.copy(alpha = 0.55f))
                    }
                }
            }
        }
    }
}

/** A hold opens [menu] at the middle of the row (the web app's long-press `contextmenu`). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.holdMenu(container: AppContainer, menu: () -> List<MenuItem>, onClick: () -> Unit): Modifier {
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
        .combinedClickable(
            null, null,
            onLongClick = { container.ui.openContextMenu(at.x / density, at.y / density, menu()) },
            onClick = onClick,
        )
}

@Composable
private fun CurrentRow(container: AppContainer, track: Track, playing: Boolean) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .background(c.inkHi.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .holdMenu(container, { container.trackActions.nowPlayingMenuItems(track) }) {}
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(track.thumb, Modifier.size(44.dp), radius = 6.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FitText(Format.shortTitle(track.title), TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false), full = track.title)
                if (playing) EqBars()
            }
            FitText(track.artist, TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 12.sp), Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun QueueRow(
    container: AppContainer,
    track: Track,
    onPlay: () -> Unit,
    menu: () -> List<MenuItem>,
    modifier: Modifier = Modifier,
    /** a hold on a draggable row is the list's gesture (queueDrag), not the row's */
    draggable: Boolean = false,
    actions: @Composable () -> Unit,
) {
    val c = LocalColors.current
    val press = if (draggable) {
        Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onPlay)
    } else {
        Modifier.holdMenu(container, menu, onPlay)
    }
    Row(
        modifier.fillMaxWidth().height(48.dp).then(press).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(track.thumb, Modifier.size(36.dp), radius = 6.dp)
        Column(Modifier.weight(1f)) {
            FitText(Format.shortTitle(track.title), TextStyle(color = c.inkHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold), full = track.title)
            FitText(track.artist, TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 11.5.sp), Modifier.padding(top = 2.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { actions() }
        if (track.duration > 0) {
            BasicText(
                Format.fmtTime(track.duration.toDouble()),
                Modifier.width(36.dp),
                style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 11.sp, textAlign = TextAlign.End, fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

private const val SETTLE_MS = 180
private const val HOLD_MS = 400L
private val SettleEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

private class QueueGroup(val keys: List<String>, val tracks: List<Track>, val queueStart: Int)

/** The row in the air; distances are px. */
private class HeldRow(
    val keys: List<String>,
    val from: Int,
    val queueStart: Int,
    val track: Track,
    val signature: String,
    /** the row's top in the list when it was picked up */
    val top: Float,
    val step: Float,
) {
    var target by mutableStateOf(from)
    var offset by mutableFloatStateOf(0f)
    var scrolled by mutableFloatStateOf(0f)
    var settling by mutableStateOf(false)
}

private class QueueDragState {
    var held by mutableStateOf<HeldRow?>(null)
}

/** The other rows slide out of the held row's way; its own slot is left empty. */
@Composable
private fun Modifier.slide(held: HeldRow?, keys: List<String>, i: Int): Modifier {
    val mine = held != null && held.keys == keys
    val to = if (mine) QueueDragMath.shift(i, held!!.from, held.target, held.step) else 0f
    val reduce = LocalAppearance.current.reduceMotion
    val y = animateFloatAsState(to, if (held == null || reduce) snap() else tween(SETTLE_MS, easing = SettleEase), label = "slide")
    return graphicsLayer {
        translationY = if (held != null) y.value else 0f
        alpha = if (mine && i == held!!.from) 0f else 1f
    }
}

@Composable
private fun LiftedRow(container: AppContainer, held: HeldRow) {
    val c = LocalColors.current
    val reduce = LocalAppearance.current.reduceMotion
    val rest by animateFloatAsState(
        if (held.settling) 0f else 1f,
        tween(if (reduce) 0 else SETTLE_MS, easing = SettleEase),
        label = "lift",
    )
    Box(
        Modifier
            .padding(horizontal = 8.dp)
            .graphicsLayer {
                translationY = held.top - held.scrolled + held.offset
                val grown = 1f + 0.02f * rest
                scaleX = grown
                scaleY = grown
            }
            .cssShadow(Color.Black.copy(alpha = 0.5f * rest), 28.dp, 10.dp, 8.dp)
            .background(c.elevated.copy(alpha = rest), RoundedCornerShape(8.dp)),
    ) {
        QueueRow(container, held.track, {}, { emptyList() }, draggable = true) {}
    }
}

/**
 * A finger holding still on an upcoming row for [HOLD_MS] picks it up: it follows the finger, the list scrolls near its
 * edges, and on release it glides into its slot before the queue changes. Read on the Initial pass so a held press
 * cancels the row's and its buttons' taps; moving sooner is left to the list's scrolling.
 */
@Composable
private fun Modifier.queueDrag(
    container: AppContainer,
    list: LazyListState,
    drag: QueueDragState,
    groups: State<List<QueueGroup>>,
    signature: State<String>,
): Modifier {
    val scope = rememberCoroutineScope()
    val reduce = rememberUpdatedState(LocalAppearance.current.reduceMotion)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var width by remember { mutableFloatStateOf(0f) }
    return onGloballyPositioned { origin = it.positionInWindow(); width = it.size.width.toFloat() }
        .pointerInput(list, drag) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (drag.held != null) return@awaitEachGesture
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull { down.position.y >= it.offset && down.position.y < it.offset + it.size }
                    ?: return@awaitEachGesture
                val group = groups.value.firstOrNull { it.keys.size > 1 && item.key in it.keys } ?: return@awaitEachGesture
                val from = group.keys.indexOf(item.key as String)
                val slop = 10.dp.toPx()
                // null: still holding when the time ran out
                val left = withTimeoutOrNull(HOLD_MS) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed || change.isConsumed || (change.position - down.position).getDistance() > slop) break
                    }
                    true
                }
                if (left != null) return@awaitEachGesture
                val row = HeldRow(group.keys, from, group.queueStart, group.tracks[from], signature.value, item.offset.toFloat(), item.size + 2.dp.toPx())
                drag.held = row
                var finger = down.position.y
                var moved = false
                var released = false
                fun follow() {
                    val raw = finger - down.position.y + row.scrolled
                    if (abs(raw) >= 5.dp.toPx()) moved = true
                    row.offset = QueueDragMath.clampOffset(row.from, raw, row.step, row.keys.size)
                    row.target = QueueDragMath.target(row.from, raw, row.step, row.keys.size)
                }
                val scrolling = scope.launch {
                    while (true) {
                        withFrameNanos { }
                        val height = list.layoutInfo.viewportSize.height.toFloat()
                        val by = QueueDragMath.autoScroll(finger / density, height / density) * density
                        // only while the row's group still has a slot beyond that edge
                        val top = row.top - row.scrolled
                        val first = top - row.from * row.step
                        val last = top + (row.keys.size - 1 - row.from) * row.step + item.size
                        if ((by < 0f && first < 0f) || (by > 0f && last > height)) {
                            row.scrolled += list.scrollBy(by)
                            follow()
                        }
                    }
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        val pressed = change.pressed
                        finger = change.position.y
                        change.consume()
                        if (!pressed) {
                            released = true
                            break
                        }
                        follow()
                    }
                } finally {
                    scrolling.cancel()
                    if (!released) drag.held = null
                }
                if (!released) return@awaitEachGesture
                if (!moved || row.signature != signature.value) {
                    drag.held = null
                    if (!moved) {
                        val x = (origin.x + width / 2f) / density
                        val y = (origin.y + row.top - row.scrolled + item.size / 2f) / density
                        container.ui.openContextMenu(x, y, container.trackActions.trackMenuItems(row.track))
                    }
                    return@awaitEachGesture
                }
                row.settling = true
                scope.launch {
                    val end = (row.target - row.from) * row.step
                    if (!reduce.value) animate(row.offset, end, animationSpec = tween(SETTLE_MS, easing = SettleEase)) { v, _ -> row.offset = v }
                    if (row.target != row.from && row.signature == signature.value) {
                        // the list anchors on its first row's key: keep the place when that row is the one moved
                        val at = list.firstVisibleItemIndex
                        val past = list.firstVisibleItemScrollOffset
                        container.player.moveUpcoming(row.queueStart + row.from, row.queueStart + row.target)
                        list.scrollToItem(at, past)
                        withFrameNanos { }
                    }
                    if (drag.held === row) drag.held = null
                }
            }
        }
}
