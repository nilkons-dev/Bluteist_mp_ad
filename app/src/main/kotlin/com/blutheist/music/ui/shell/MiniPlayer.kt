package com.blutheist.music.ui.shell

import kotlin.math.abs
import com.blutheist.music.ui.MorphMath
import com.blutheist.music.ui.player.LocalPlayerMorph
import com.blutheist.music.ui.player.MorphKey
import com.blutheist.music.ui.player.miniAnchor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import com.blutheist.music.AppContainer
import com.blutheist.music.data.shownTrack
import com.blutheist.music.ui.MiniMath
import com.blutheist.music.ui.components.CoverPlaceholder
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.SmoothImg
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.blutheist.music.util.Artwork as ArtworkUrl

private val Settle = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
private val Leave = CubicBezierEasing(0.5f, 0f, 0.8f, 0.4f)
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val EaseIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)
private val Enter = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)

/** `MiniPlayer` of mobile/MobileShell.tsx. Stays composed while hidden so it can bring itself back. */
@Composable
fun MiniPlayer(container: AppContainer, keyboard: Boolean) {
    val state = container.player.state.collectAsStateWithLifecycle()
    val library = container.library.state.collectAsStateWithLifecycle()
    val mobile = container.shellNav.mobile
    val track by remember { derivedStateOf { shownTrack(state.value) } }
    val playing by remember { derivedStateOf { state.value.playing } }
    val buffering by remember { derivedStateOf { state.value.buffering } }
    val mobileState = mobile.state.collectAsStateWithLifecycle()
    val hiddenFor by remember { derivedStateOf { mobileState.value.miniHiddenFor } }
    var pull by remember { mutableFloatStateOf(0f) } // dp the player is being pulled down
    var leaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // A pulled-away player comes back as soon as playback starts again (or another song begins).
    LaunchedEffect(playing, track?.id) { if (playing) mobile.showMini() }
    LaunchedEffect(hiddenFor) { leaving = false }

    val t = track ?: return
    if (hiddenFor == t.id || keyboard) return
    val liked by remember(t.id) { derivedStateOf { library.value.liked.any { it.id == t.id } } }

    val c = LocalColors.current
    val morph = LocalPlayerMorph.current
    val dark = LocalAppearance.current.dark
    val target = if (leaving) Triple(0f, 0.96f, 0f) else MiniMath.pulled(pull)
    val moving = !leaving && pull != 0f
    val ty by animateFloatAsState(target.first, if (moving) snap() else tween(300, easing = Settle), label = "mini-y")
    val away by animateFloatAsState(if (leaving) 1.2f else 0f, tween(260, easing = if (leaving) Leave else Settle), label = "mini-away")
    val scale by animateFloatAsState(target.second, if (moving) snap() else tween(if (leaving) 260 else 300, easing = if (leaving) Leave else Settle), label = "mini-s")
    val alpha by animateFloatAsState(
        target.third,
        if (moving) snap() else if (leaving) tween(200, 60, EaseIn) else tween(250, easing = EaseOut),
        label = "mini-a",
    )

    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 4.dp)
            .graphicsLayer {
                translationY = ty.dp.toPx() + away * size.height
                scaleX = scale
                scaleY = scale
                // the full player draws the card while the morph runs
                this.alpha = if (morph.progress > 0f) 0f else alpha
            }
            .miniAnchor(morph, MorphKey.CARD)
            .cssShadow(if (dark) Color.Black.copy(alpha = 0.7f) else Color(58, 44, 18).copy(alpha = 0.3f), if (dark) 24.dp else 22.dp, 8.dp, 16.dp, if (dark) (-8).dp else (-6).dp)
            .clip(shape)
            .background(c.mini.copy(alpha = 0.97f))
            .border(1.dp, c.tint.copy(alpha = 0.07f), shape)
            .semantics { contentDescription = "Now playing" }
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .height(54.dp)
                    .semantics {
                        contentDescription = "Open Now playing"
                        onClick { container.ui.toggleNowPlaying(); true }
                    }
                    .pointerInput(t.id) {
                        awaitEachGesture {
                            // The bar moves under the finger, so deltas are added up rather than read as positions.
                            val down = awaitFirstDown()
                            var dx = 0f
                            var dy = 0f
                            var slid = false
                            var up = false
                            var opening = false // an upward drag: the finger grows the card
                            var last = down.uptimeMillis
                            var velocity = 0f // dp per ms
                            val distance = morph.mini[MorphKey.CARD]?.top?.toDp()?.value ?: 600f
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    val d = change.positionChange()
                                    dx += d.x.toDp().value
                                    dy += d.y.toDp().value
                                    if (!change.pressed) {
                                        if (change.uptimeMillis - last > 80) velocity = 0f
                                        up = true
                                        break
                                    }
                                    velocity = 0.4f * velocity + 0.6f * d.y.toDp().value / maxOf(8L, change.uptimeMillis - last)
                                    last = change.uptimeMillis
                                    if (!slid && (dx * dx + dy * dy) > viewConfiguration.touchSlop.toDp().value.let { it * it }) {
                                        slid = true
                                        opening = dy < 0f && -dy > abs(dx)
                                    }
                                    if (slid) {
                                        if (opening) morph.drag(MorphMath.drag(0f, dy, distance))
                                        else pull = MiniMath.pull(dx, dy).coerceAtLeast(0f)
                                        change.consume()
                                    }
                                }
                            } finally {
                                if (opening) {
                                    val open = up && MorphMath.opens(0f, morph.progress, velocity)
                                    morph.release(open, -velocity * 1000f / distance)
                                    if (open != container.ui.state.value.nowPlayingOpen) container.ui.toggleNowPlaying()
                                }
                            }
                            if (opening) return@awaitEachGesture
                            if (!up) { pull = 0f; return@awaitEachGesture }
                            if (!slid) { container.ui.toggleNowPlaying(); return@awaitEachGesture }
                            val what = MiniMath.release(dx, dy)
                            // Pulled far enough: the bar slides off and the song pauses.
                            if (what == MiniMath.Release.AWAY) {
                                container.player.setPlaying(false)
                                leaving = true
                                scope.launch { delay(260); pull = 0f; mobile.hideMini(t.id) }
                                return@awaitEachGesture
                            }
                            pull = 0f
                            when (what) {
                                MiniMath.Release.NEXT -> container.player.next(true)
                                MiniMath.Release.PREV -> container.player.prev()
                                else -> Unit
                            }
                        }
                    }
                    .padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(46.dp).miniAnchor(morph, MorphKey.COVER).clip(RoundedCornerShape(10.dp)).background(c.tint.copy(alpha = 0.08f))) {
                    val thumb = t.thumb
                    if (!thumb.isNullOrEmpty()) {
                        key(t.id) { SmoothImg(remember(thumb) { ArtworkUrl.upgrade(thumb, 200) }, Modifier.fillMaxSize()) }
                    } else {
                        CoverPlaceholder(Modifier.fillMaxSize())
                    }
                }
                key(t.id) {
                    val appear = remember { Animatable(0f) }
                    LaunchedEffect(Unit) { appear.animateTo(1f, tween(180, easing = Enter)) }
                    Column(Modifier.weight(1f).graphicsLayer { this.alpha = appear.value }) {
                        FitText(
                            remember(t.title) { Format.shortTitle(t.title) },
                            TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
                            Modifier.miniAnchor(morph, MorphKey.TITLE),
                            full = t.title,
                        )
                        FitText(t.artist, TextStyle(color = Color(0xFFB3B3B3), fontSize = 12.sp, lineHeight = 16.sp), Modifier.miniAnchor(morph, MorphKey.ARTIST))
                    }
                }
            }
            val ink = c.tint.copy(alpha = 0.9f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Press(38.dp, 44.dp, if (liked) "Remove from Liked Songs" else "Add to Liked Songs", { container.library.toggleLike(t) }, Modifier.miniAnchor(morph, MorphKey.HEART)) {
                    LucideIcon("Heart", 21.dp, if (liked) c.accent else ink, fill = if (liked) c.accent else null)
                }
                Press(38.dp, 44.dp, "Previous song", { container.player.prev() }, Modifier.miniAnchor(morph, MorphKey.PREV)) { LucideIcon("SkipBack", 22.dp, ink, fill = ink) }
                val pulse = if (buffering) pulseAlpha() else 1f
                Press(
                    42.dp, 40.dp, if (playing) "Pause" else "Play", { container.player.toggle() },
                    Modifier.padding(horizontal = 1.dp).miniAnchor(morph, MorphKey.PLAY).graphicsLayer { this.alpha = pulse }, c.inkHi,
                ) {
                    if (playing) LucideIcon("Pause", 20.dp, c.onPrimary, fill = c.onPrimary)
                    else LucideIcon("Play", 20.dp, c.onPrimary, Modifier.offset(x = 1.dp), fill = c.onPrimary)
                }
                Press(38.dp, 44.dp, "Next song", { container.player.next(true) }, Modifier.miniAnchor(morph, MorphKey.NEXT)) { LucideIcon("SkipForward", 22.dp, ink, fill = ink) }
                // menu coordinates are dp from the window's top-left (the web app's CSS px)
                var at by remember { mutableStateOf(0f to 0f) }
                val density = LocalDensity.current.density
                Press(
                    38.dp, 44.dp, "More options (like, download, add to a playlist)",
                    { container.ui.openContextMenu(at.first, at.second, container.trackActions.trackMenuItems(t)) },
                    Modifier.miniAnchor(morph, MorphKey.MORE).onGloballyPositioned { val p = it.positionInWindow(); at = p.x / density to p.y / density },
                ) { LucideIcon("MoreHorizontal", 22.dp, ink) }
            }
        }
        SeekRow(container)
    }
}

@Composable
private fun pulseAlpha(): Float {
    val a by rememberInfiniteTransition(label = "m-pulse")
        .animateFloat(1f, 0.55f, infiniteRepeatable(tween(500, easing = LinearOutSlowInEasing), RepeatMode.Reverse), label = "m-pulse-a")
    return a
}

@Composable
private fun Press(width: Dp, height: Dp, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color? = null, icon: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                val s = if (pressed) 0.97f else 1f
                scaleX = s
                scaleY = s
            }
            .then(if (fill != null) Modifier.background(fill, CircleShape) else Modifier)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** elapsed · line · remaining; only this row follows the playback clock */
@Composable
private fun SeekRow(container: AppContainer) {
    val state = container.player.state.collectAsStateWithLifecycle()
    var scrub by remember { mutableStateOf<Float?>(null) } // 0..1 while dragged
    val c = LocalColors.current
    val morph = LocalPlayerMorph.current
    val duration = state.value.duration
    val shown = scrub?.takeIf { duration > 0 }?.let { it * duration } ?: state.value.position
    val fraction = if (duration > 0) (shown / duration).coerceIn(0.0, 1.0).toFloat() else 0f
    val time = TextStyle(color = if (scrub != null) c.inkHi else c.tint.copy(alpha = 0.55f), fontSize = 10.5.sp, lineHeight = 15.75.sp, fontFeatureSettings = "tnum")
    val knob by animateFloatAsState(if (scrub != null) 1.35f else 0.001f, tween(150, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)), label = "knob")
    Row(
        Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(Format.fmtTime(shown), Modifier.miniAnchor(morph, MorphKey.ELAPSED).widthIn(min = 34.dp), style = time)
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .height(22.dp)
                .miniAnchor(morph, MorphKey.SEEK)
                .semantics { contentDescription = "Seek" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (state.value.duration <= 0) return@awaitEachGesture
                        down.consume()
                        fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
                        scrub = at(down.position.x)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            val f = at(change.position.x)
                            change.consume()
                            if (change.pressed) { scrub = f; continue }
                            // the song is sought once, on release
                            val d = state.value.duration
                            container.player.seek(minOf(d, f * d))
                            break
                        }
                        scrub = null
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val line = RoundedCornerShape(4.dp)
            Box(Modifier.fillMaxWidth().height(4.dp).background(c.tint.copy(alpha = 0.16f), line))
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(c.inkHi, line))
            Box(
                Modifier
                    .offset(x = maxWidth * fraction - 6.dp)
                    .size(12.dp)
                    .graphicsLayer { scaleX = knob; scaleY = knob }
                    .cssShadow(Color.Black.copy(alpha = 0.6f), 6.dp, 1.dp, 6.dp)
                    .background(c.inkHi, CircleShape),
            )
        }
        BasicText("-" + Format.fmtTime(maxOf(0.0, duration - shown)), Modifier.miniAnchor(morph, MorphKey.TOTAL).widthIn(min = 34.dp), style = time.copy(textAlign = TextAlign.End))
    }
}

/** `useWarmUpcomingCovers`: the next two covers and the previous one are fetched and colour-sampled ahead of time. */
@Composable
fun WarmUpcomingCovers(container: AppContainer) {
    val state = container.player.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val thumbs by remember {
        derivedStateOf { state.value.run { listOf(1, 2, -1).map { queue.getOrNull(index + it)?.thumb } } }
    }
    LaunchedEffect(thumbs) {
        delay(350)
        container.playback.whenSongStarted("covers") {
            for (u in thumbs) {
                if (u.isNullOrEmpty()) continue
                container.coverColors.prewarm(u)
                context.imageLoader.enqueue(ImageRequest.Builder(context).data(ArtworkUrl.upgrade(u, 800)).build())
            }
        }
    }
}
