package com.blutheist.music.ui.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.blutheist.music.AppContainer
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.BrowseItem
import com.blutheist.music.ui.CrateMath
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.abs
import kotlin.math.exp

/** components/Crate.tsx as a phone uses it: an endless coverflow that drifts, drags, and plays. */
@Composable
fun Crate(container: AppContainer, title: String, playlists: List<JsonObject>, hovered: Boolean, onTouch: () -> Unit) {
    val list = remember(playlists) { playlists.take(CrateMath.MAX) }
    val n = list.size
    if (n == 0) return
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()

    var pos by rememberSaveable { mutableFloatStateOf((n - 1) / 2f) }
    var target by rememberSaveable { mutableFloatStateOf(CrateMath.round((n - 1) / 2.0).toFloat()) }
    var dealt by rememberSaveable { mutableStateOf(false) }
    val intro = remember { Animatable(if (still || dealt) 1f else 0f) }
    var dragging by remember { mutableStateOf(false) }
    var moves by remember { mutableIntStateOf(0) }
    val active by remember(n) { derivedStateOf { CrateMath.wrap(pos.toDouble(), n) } }

    var owned by remember { mutableStateOf<Pair<String, String>?>(null) }
    val now by remember {
        container.player.state.map { (it.queue.firstOrNull()?.id.orEmpty()) to it.playing }.distinctUntilChanged()
    }.collectAsState("" to false)
    val playingId = owned?.takeIf { it.second == now.first && now.second }?.first

    LaunchedEffect(Unit) {
        dealt = true
        intro.animateTo(1f, tween((CrateMath.INTRO_MS * (1 - intro.value)).toInt(), easing = LinearEasing))
    }
    // the frame loop runs only while something moves; settled, it waits for the next drift
    LaunchedEffect(moves, dragging, hovered, playingId != null, n) {
        if (dragging) return@LaunchedEffect
        while (true) {
            var last = withFrameNanos { it }
            while (abs(target - pos) > 0.0005f) {
                val t = withFrameNanos { it }
                val dt = minOf((t - last) / 1e9f, 0.05f)
                last = t
                pos += (target - pos) * (1 - exp(-dt * 7.5f))
            }
            pos = target
            // keep the numbers small on a row that has run a long while
            if (abs(pos) > n * 40) {
                val k = (n * CrateMath.round(pos.toDouble() / n)).toFloat()
                pos -= k
                target -= k
            }
            if (hovered || playingId != null || still || n <= 1) break
            delay(CrateMath.AUTO_MS)
            target = CrateMath.round(target.toDouble()).toFloat() + 1
        }
    }

    fun go(to: Float) {
        target = CrateMath.round(to.toDouble()).toFloat()
        moves++
    }
    fun togglePlay(id: String) {
        val o = owned
        if (o?.first == id && o.second == now.first) {
            container.player.toggle()
            return
        }
        scope.launch {
            try {
                container.collections.playPlaylist(id)
                container.player.state.value.queue.firstOrNull()?.let { owned = id to it.id }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { }
        }
    }

    Column(Modifier.fillMaxWidth().slideUpOnce()) {
        BasicText(title, Modifier.padding(bottom = 4.dp), style = TextStyle(color = c.inkHi, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em))
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .semantics { contentDescription = title }
                .pointerInput(n) {
                    var from = 0f
                    var dx = 0f
                    fun end() {
                        dragging = false
                        go(pos)
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            onTouch()
                            dragging = true
                            from = pos
                            dx = 0f
                        },
                        onDragEnd = { end() },
                        onDragCancel = { end() },
                    ) { change, amount ->
                        change.consume()
                        dx += amount
                        // 80 css px to a cover
                        pos = from - dx / density / 80f
                        target = CrateMath.round(pos.toDouble()).toFloat()
                    }
                },
        ) {
            val width = maxWidth.value.toDouble()
            val card = CrateMath.card(width).dp
            Box(Modifier.fillMaxWidth().height(card * 1.3f), Alignment.Center) {
                list.forEachIndexed { i, p ->
                    val id = p.str("id").orEmpty()
                    key(id) {
                    val name = p.str("title").orEmpty()
                    val thumb = p.str("thumb").orEmpty()
                    val near by remember(i, n) { derivedStateOf { abs(CrateMath.around((i - pos).toDouble(), n)) < 9 } }
                    if (near) {
                    val front = i == active
                    val rank = abs(CrateMath.around((i - active).toDouble(), n)).toInt()
                    var centre by remember { mutableStateOf(Offset.Zero) }
                        Box(
                            Modifier.zIndex(1000f - rank)
                                .size(card)
                                .graphicsLayer {
                                    val pose = CrateMath.pose(i, n, pos.toDouble(), width, intro.value.toDouble(), still)
                                    if (pose == null) {
                                        alpha = 0f
                                    } else {
                                        // css perspective 1700 px, origin 48 % of the stage
                                        val f = (1700 / (1700 - pose.z)).toFloat()
                                        translationX = pose.x.toFloat() * f * density
                                        translationY = (pose.y.toFloat() * f + (card.value * 1.3f * 0.02f) * (1 - f)) * density
                                        scaleX = pose.scale.toFloat() * f
                                        scaleY = pose.scale.toFloat() * f
                                        rotationY = pose.ry.toFloat()
                                        cameraDistance = 1700f * density / 72f
                                        alpha = pose.opacity.toFloat()
                                        transformOrigin = TransformOrigin.Center
                                    }
                                }
                                .onGloballyPositioned { centre = it.boundsInWindow().center }
                                .pointerInput(id, front) {
                                    detectTapGestures(
                                        onLongPress = {
                                            container.ui.openContextMenu(
                                                centre.x / density, centre.y / density,
                                                container.trackActions.browseMenuItems(BrowseItem("playlist", id, name, p.str("subtitle").orEmpty(), thumb)),
                                            )
                                        },
                                    ) {
                                        onTouch()
                                        if (front) container.ui.navigate(View(ViewName.YTPLAYLIST, id))
                                        else go(target + CrateMath.around((i - CrateMath.wrap(target.toDouble(), n)).toDouble(), n).toFloat())
                                    }
                                }
                                .semantics { contentDescription = name }
                                .shadow(if (front) 20.dp else 14.dp, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1C1C20)),
                        ) {
                            CrateFace(
                                name, thumb, front, playingId == id,
                                showPlay = front && (hovered || playingId == id),
                                dim = { CrateMath.pose(i, n, pos.toDouble(), width, intro.value.toDouble(), still)?.dim?.toFloat() ?: 0f },
                            ) {
                                onTouch()
                                togglePlay(id)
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
private fun BoxScope.CrateFace(name: String, thumb: String, front: Boolean, playing: Boolean, showPlay: Boolean, dim: () -> Float, onPlay: () -> Unit) {
    val still = LocalAppearance.current.reduceMotion
    val lit by animateFloatAsState(if (front) 1f else 0f, tween(400))
    val button by animateFloatAsState(if (showPlay) 1f else 0f, tween(500, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)))
    Artwork(thumb, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.09f; scaleY = 1.09f }, radius = 0.dp)
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim() }.background(Color.Black))
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = lit }
            .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f))),
    )
    if (front && !still) Sheen()
    Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = if (front) 0.12f else 0.06f), RoundedCornerShape(12.dp)))
    BasicText(
        name,
        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 56.dp, bottom = 14.dp)
            .graphicsLayer {
                alpha = lit
                translationY = (1 - lit) * 6.dp.toPx()
            },
        style = TextStyle(color = Color.White, fontSize = 15.sp, lineHeight = 16.8.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em),
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    if (playing) EqBars(Modifier.align(Alignment.TopStart).padding(12.dp), color = Color.White)
    if (front) {
        Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(34.dp)) {
            if (playing && !still) Pulse()
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        alpha = button.coerceIn(0f, 1f)
                        translationY = (1 - button) * 14.dp.toPx()
                        scaleX = 0.78f + 0.22f * button
                        scaleY = 0.78f + 0.22f * button
                    }
                    .then(if (showPlay) Modifier.press(0.93f) { onPlay() } else Modifier)
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE4E4E8))), CircleShape)
                    .semantics { contentDescription = if (playing) "Pause $name" else "Play $name" },
                Alignment.Center,
            ) {
                LucideIcon(if (playing) "Pause" else "Play", 16.dp, Color(0xFF0A0A0A), fill = Color(0xFF0A0A0A))
            }
        }
    }
}

/** cf-sheen: a band of light crossing the front cover every 2.6 s. */
@Composable
private fun Sheen() {
    val t by rememberInfiniteTransition().animateFloat(
        0f, 1f,
        infiniteRepeatable(keyframes {
            durationMillis = 2600
            0f at 0
            1f at 1430
            1f at 2600
        }, initialStartOffset = StartOffset(300)),
    )
    Box(
        Modifier.fillMaxSize().drawWithContent {
            val alpha = when {
                t <= 0f || t >= 1f -> 0f
                t < 0.27f -> t / 0.27f
                else -> 1f - 0.1f * ((t - 0.27f) / 0.73f)
            }
            // the band's box is 180 % of the card and slides from -60 % to 60 % of itself
            val w = size.width * 1.8f
            val left = -size.width * 0.4f + w * (-0.6f + 1.2f * t)
            drawRect(
                Brush.linearGradient(
                    0.4f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.22f * alpha), 0.6f to Color.Transparent,
                    start = Offset(left, 0f), end = Offset(left + w, w * 0.47f),
                ),
            )
        },
    )
}

/** cf-pulse: the ring that leaves the Pause button while its playlist plays. */
@Composable
private fun Pulse() {
    val t by rememberInfiniteTransition().animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = CubicBezierEasing(0.2f, 0.6f, 0.3f, 1f))),
    )
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = 0.8f * (1 - t)
            scaleX = 1 + 0.7f * t
            scaleY = 1 + 0.7f * t
        }.border(1.5.dp, Color.White.copy(alpha = 0.8f), CircleShape),
    )
}
