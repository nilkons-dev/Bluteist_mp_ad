package com.blutheist.music.ui.player

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.translate
import com.blutheist.music.ui.MorphMath
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlin.math.pow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.shownTrack
import com.blutheist.music.ui.components.CoverPlaceholder
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.SmoothImg
import com.blutheist.music.ui.cssGradientEnds
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.blutheist.music.util.Artwork as ArtworkUrl

private val Spring = CubicBezierEasing(0.34f, 1.3f, 0.64f, 1f)
private val Enter = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)

/**
 * mobile/PlayerScreen.tsx: the full-screen player over the shell. Done: sheet, header, cover, title row, spectrum, transport, chips.
 * The equalizer opens as a floating window (ui/shell/FloatingWindows.kt).
 */
@Composable
fun PlayerScreen(container: AppContainer) {
    val uiState = container.ui.state.collectAsStateWithLifecycle()
    val state = container.player.state.collectAsStateWithLifecycle()
    val open by remember { derivedStateOf { uiState.value.nowPlayingOpen } }
    val lyricsCenter by remember { derivedStateOf { uiState.value.lyricsCenter } }
    val track by remember { derivedStateOf { shownTrack(state.value) } }

    // The lyrics page opens in the main area: step out of the player to it.
    LaunchedEffect(open, lyricsCenter) { if (open && lyricsCenter) container.ui.toggleNowPlaying() }

    val morph = LocalPlayerMorph.current
    morph.still = LocalAppearance.current.reduceMotion
    LaunchedEffect(open) { morph.follow(open) }
    val t = track
    if ((open || morph.active) && t != null) PlayerSheet(container, t, morph)
}

@Composable
private fun PlayerSheet(container: AppContainer, track: Track, morph: PlayerMorph) {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val light = !look.dark
    val palette by produceState(remember { container.coverColors.initial(track.thumb, light) }, track.thumb, light) {
        container.coverColors.palettes(track.thumb, light).collect { value = it }
    }
    val scope = rememberCoroutineScope()
    val seeking = remember { mutableStateOf(false) } // a finger on the seek bar holds the meter

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // nothing underneath is touched while the player is up
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) {
        val height = maxHeight.value
        fun close() {
            if (container.ui.state.value.nowPlayingOpen) container.ui.toggleNowPlaying()
        }

        Box(
            Modifier
                .fillMaxSize()
                .fullAnchor(morph, MorphKey.SHEET)
                // the card: the mini player's rectangle growing into the screen
                .graphicsLayer {
                    val p = morph.progress
                    if (p < 1f) {
                        val from = morph.card(size, this)
                        val rect = Rect(
                            MorphMath.lerp(from.left, 0f, p), MorphMath.lerp(from.top, 0f, p),
                            MorphMath.lerp(from.right, size.width, p), MorphMath.lerp(from.bottom, size.height, p),
                        )
                        shape = CardShape(rect, MorphMath.radius(p).dp.toPx())
                        clip = true
                    } else {
                        clip = false
                    }
                }
                .drawWithCache {
                    // brushes are built once per size and palette, not on every frame of the morph
                    val e = cssGradientEnds(180f, size.width, size.height)
                    val wash = Brush.linearGradient(
                        0f to Color(palette.wash).copy(alpha = 0.95f), 0.58f to Color(palette.background), 1f to Color(palette.end),
                        start = Offset(e[0], e[1]), end = Offset(e[2], e[3]),
                    )
                    // radial-gradient(120% 52% at 50% 20%): an ellipse drawn as a stretched circle
                    val centre = Offset(size.width / 2f, size.height * 0.2f)
                    val ry = size.height * 0.52f
                    val sx = size.width * 1.2f / ry
                    val glow = Brush.radialGradient(
                        0f to Color(palette.glow).copy(alpha = 0.6f), 0.74f to Color(palette.glow).copy(alpha = 0f),
                        center = centre, radius = ry,
                    )
                    // the wash is slightly see-through: an opaque floor keeps the page behind from showing
                    val floor = Color(palette.background).copy(alpha = 1f)
                    onDrawBehind {
                        val p = morph.progress
                        val top = if (p < 1f) MorphMath.lerp(morph.card(size, this).top, 0f, p) else 0f
                        val tone = MorphMath.smooth(p * 2.2f)
                        if (tone < 1f) drawRect(c.mini.copy(alpha = 1f))
                        drawRect(floor, alpha = tone)
                        translate(top = top) {
                            drawRect(wash, alpha = tone)
                            scale(sx, 1f, centre) { drawCircle(glow, radius = ry, center = centre, alpha = tone) }
                        }
                    }
                }
                .semantics { contentDescription = "Now playing" }
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                // a press that began on a button belongs to the button
                                val down = awaitFirstDown()
                                var dx = 0f
                                var dy = 0f
                                var last = down.uptimeMillis
                                var velocity = 0f // dp per ms
                                var axis = PlayerMath.Axis.NONE
                                var cancelled = true
                                var done = false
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
                                            cancelled = false
                                            break
                                        }
                                        velocity = 0.4f * velocity + 0.6f * d.y.toDp().value / maxOf(8L, change.uptimeMillis - last)
                                        last = change.uptimeMillis
                                        axis = PlayerMath.axis(axis, dx, dy)
                                        if (axis != PlayerMath.Axis.NONE) change.consume()
                                        if (axis == PlayerMath.Axis.VERTICAL) morph.drag(MorphMath.drag(1f, dy, distance))
                                    }
                                    done = true
                                } finally {
                                    if (axis == PlayerMath.Axis.VERTICAL) {
                                        val stay = !done || cancelled || MorphMath.opens(1f, morph.progress, velocity)
                                        morph.release(stay, -velocity * 1000f / distance)
                                        if (stay != container.ui.state.value.nowPlayingOpen) container.ui.toggleNowPlaying()
                                    }
                                }
                                if (axis == PlayerMath.Axis.HORIZONTAL) {
                                    val what = PlayerMath.release(axis, dx, dy, (last - down.uptimeMillis).toFloat(), height, cancelled)
                                    if (what == PlayerMath.Release.NEXT) container.player.next(true)
                                    if (what == PlayerMath.Release.PREV) container.player.prev()
                                }
                            }
                        },
                ) {
                    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                        // margin: 0 -8px
                        IconButton(46.dp, "Close player", { close() }, Modifier.graphicsLayer { translationX = -8.dp.toPx() }.reveal(morph, 0.93f, 0.07f, rise = false)) {
                            LucideIcon("ChevronDown", 28.dp, c.tint.copy(alpha = 0.92f))
                        }
                        Box(Modifier.weight(1f).reveal(morph, 0.93f, 0.07f, rise = false), contentAlignment = Alignment.Center) {
                            BasicText(
                                "NOW PLAYING",
                                style = TextStyle(color = c.tint.copy(alpha = 0.7f), fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.14.em),
                            )
                        }
                        MenuButton(container, track, 46.dp, Modifier.graphicsLayer { translationX = 8.dp.toPx() }.shared(morph, MorphKey.MORE, 22f / 24f)) {
                            LucideIcon("MoreHorizontal", 24.dp, c.tint.copy(alpha = 0.92f))
                        }
                    }
                    Cover(container, track, Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp, bottom = 14.dp))
                }
                TitleRow(container, track)
                MobileSpectrum(container, seeking, Modifier.reveal(morph).padding(top = 12.dp, bottom = 6.dp).fillMaxWidth().height(56.dp))
                EyeTransport(container, seeking, Modifier.padding(top = 2.dp))
                PlayerChips(container, track, Modifier.reveal(morph).padding(top = 10.dp, bottom = 12.dp))
                EyeExtras(container, Modifier.reveal(morph).padding(bottom = 4.dp))
            }
        }
    }
}

@Composable
private fun Cover(container: AppContainer, track: Track, modifier: Modifier) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val state = container.player.state.collectAsStateWithLifecycle()
    val playing by remember { derivedStateOf { state.value.playing } }
    val grow by animateFloatAsState(if (playing) 1f else 0.9f, tween(if (still) 0 else 400, easing = Spring), label = "art")
    val morph = LocalPlayerMorph.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = min(maxWidth, maxHeight)
        Box(
            Modifier
                .size(side)
                .fullAnchor(morph, MorphKey.COVER)
                // one cover from the card to here: its place follows p, its size p^2.2
                .graphicsLayer {
                    val p = morph.progress
                    val a = morph.mini[MorphKey.COVER]
                    val b = morph.full[MorphKey.COVER]
                    if (p >= 1f || a == null || b == null || b.width <= 0f) {
                        scaleX = grow
                        scaleY = grow
                        if (p < 1f) alpha = MorphMath.step(p, 0.78f, 0.22f)
                    } else {
                        val rest = b.width * (1f - grow) / 2f // the paused cover sits inside its box
                        val k = MorphMath.lerp(a.width, b.width * grow, p.pow(2.2f)) / b.width
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = (a.left - b.left - rest) * (1f - p) + rest
                        translationY = (a.top - b.top - rest) * (1f - p) + rest
                        scaleX = k
                        scaleY = k
                    }
                }
                .cssShadow(Color.Black.copy(alpha = 0.55f), 60.dp, 24.dp, 22.dp, (-16).dp)
                .graphicsLayer {
                    // 10 dp on the card, 22 dp here, as seen on screen
                    val p = morph.progress
                    val a = morph.mini[MorphKey.COVER]
                    val b = morph.full[MorphKey.COVER]
                    val k = if (p >= 1f || a == null || b == null || b.width <= 0f) 1f
                    else MorphMath.lerp(a.width, b.width * grow, p.pow(2.2f)) / (b.width * grow)
                    shape = RoundedCornerShape((MorphMath.lerp(10f, 22f, p) / k).dp)
                    clip = true
                }
                .background(c.tint.copy(alpha = 0.08f)),
        ) {
            val thumb = track.thumb
            if (thumb.isNotEmpty()) {
                key(track.id) { SmoothImg(remember(thumb) { ArtworkUrl.upgrade(thumb, 800) }, Modifier.fillMaxSize()) }
            } else {
                CoverPlaceholder(Modifier.fillMaxSize(), 22.dp)
            }
            MenuButton(
                container, track, 44.dp,
                Modifier.align(Alignment.BottomEnd).padding(12.dp).graphicsLayer { alpha = MorphMath.step(morph.progress, 0.8f, 0.2f) },
                Modifier
                    .cssShadow(Color.Black.copy(alpha = 0.38f), 10.dp, 3.dp, 22.dp)
                    .background(Color.White.copy(alpha = 0.94f), CircleShape)
                    .border(1.dp, Color.Black.copy(alpha = 0.1f), CircleShape),
            ) { LucideIcon("MoreHorizontal", 20.dp, Color(0xFF141416), strokeWidth = 2.4f) }
        }
    }
}

@Composable
private fun TitleRow(container: AppContainer, track: Track) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val library = container.library.state.collectAsStateWithLifecycle()
    val liked by remember(track.id) { derivedStateOf { library.value.liked.any { it.id == track.id } } }
    val morph = LocalPlayerMorph.current
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            46.dp, if (liked) "Remove from Liked Songs" else "Add to Liked Songs", { container.library.toggleLike(track) },
            Modifier.graphicsLayer { translationX = -8.dp.toPx() }.shared(morph, MorphKey.HEART, 21f / 26f, MorphMath::heartAlpha),
        ) {
            val ink = if (liked) c.accent else c.tint.copy(alpha = 0.92f)
            LucideIcon("Heart", 26.dp, ink, fill = if (liked) ink else null)
        }
        key(track.id) {
            // during the morph the lines are already on screen (the card's), so they don't fade in again
            val appear = remember { Animatable(if (Snapshot.withoutReadObservation { morph.progress } < 1f) 1f else 0f) }
            LaunchedEffect(Unit) { appear.animateTo(1f, tween(if (still) 0 else 180, easing = Enter)) }
            Column(Modifier.weight(1f).graphicsLayer { alpha = appear.value }, horizontalAlignment = Alignment.CenterHorizontally) {
                FitText(
                    remember(track.title) { Format.shortTitle(track.title) },
                    TextStyle(color = c.inkHi, fontSize = 22.sp, lineHeight = 26.4.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                    Modifier.sharedText(morph, MorphKey.TITLE, 14f / 22f),
                    full = track.title,
                )
                FitText(
                    track.artist, TextStyle(color = c.tint.copy(alpha = 0.66f), fontSize = 15.sp, lineHeight = 22.5.sp),
                    Modifier.sharedText(morph, MorphKey.ARTIST, 12f / 15f),
                )
            }
        }
        IconButton(
            46.dp, "Add to a playlist", { container.ui.openPlaylistPicker(listOf(PlayerStore.trackToJson(track))) },
            Modifier.graphicsLayer { translationX = 8.dp.toPx() }.reveal(morph),
        ) { LucideIcon("ListPlus", 26.dp, c.tint.copy(alpha = 0.92f)) }
    }
}

/** A round `.m-tap` button (active: scale .97). */
@Composable
private fun IconButton(size: Dp, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, face: Modifier = Modifier, icon: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                val k = if (pressed) 0.97f else 1f
                scaleX = k
                scaleY = k
            }
            .then(face)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** Opens the song's menu under the button (the menu takes window dp, as the web app's CSS px). */
@Composable
private fun MenuButton(container: AppContainer, track: Track, size: Dp, modifier: Modifier = Modifier, face: Modifier = Modifier, icon: @Composable () -> Unit) {
    var at by remember { mutableStateOf(0f to 0f) }
    val density = LocalDensity.current.density
    IconButton(
        size, "More options",
        { container.ui.openContextMenu(at.first, at.second, container.trackActions.trackMenuItems(track)) },
        modifier.onGloballyPositioned { val p = it.positionInWindow(); at = p.x / density to (p.y + it.size.height) / density },
        face, icon,
    )
}
