package com.blutheist.music.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.shownTrack
import com.blutheist.music.ui.MorphMath
import com.blutheist.music.ui.components.EyeBrand
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.math.floor
import kotlinx.coroutines.launch
import com.blutheist.music.data.RepeatMode as Repeat

internal val FxEase = CubicBezierEasing(0.3f, 0.8f, 0.3f, 1f)
internal val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
internal val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
internal val Ease = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
private val PlayPress = CubicBezierEasing(0.3f, 1.4f, 0.5f, 1f)

/** --k of the phone's transport (.platform-android .et) */
private const val K = 0.95f
private const val SKIP_MS = 640
private const val LOOP_MS = 880

internal fun path(d: String): Path = PathParser().parsePathString(d).toPath()

internal val star by lazy { path("M0-5.5C0-2.25 2.25 0 5.5 0C2.25 0 0 2.25 0 5.5C0 2.25-2.25 0-5.5 0C-2.25 0 0-2.25 0-5.5Z") }
private val triL by lazy { path("M38 10Q32 24 38 38Q27 32 17 24Q27 16 38 10Z") }
private val triR by lazy { path("M10 10Q16 24 10 38Q21 32 31 24Q21 16 10 10Z") }
private val barL by lazy { path("M12 9C16 18 16 30 12 39C8 30 8 18 12 9Z") }
private val barR by lazy { path("M36 9C40 18 40 30 36 39C32 30 32 18 36 9Z") }
private val shufflePaths by lazy { listOf(path("M6 14C20 14 26 34 34 34"), path("M6 34C20 34 26 14 34 14")) }
private val repeatPaths by lazy { listOf(path("M9 25V21Q9 12 18 12H32"), path("M39 23V27Q39 36 30 36H16")) }
private val eyeBody by lazy { path(EyeBrand.BODY) }
private val eyeAlmond by lazy { path(EyeBrand.ALMOND) }
private val glyphPlay by lazy { path("M575 488Q608 600 575 712Q697 668 788 600Q697 532 575 488Z") }
private val glyphPause by lazy {
    listOf(path("M588 488C612 555 612 645 588 712C564 645 564 555 588 488Z"), path("M666 488C690 555 690 645 666 712C642 645 642 555 666 488Z"))
}
// The card's round button and its glyphs, in the eye's coordinates; blended into the eye number by number.
private val eyeFrom by lazy { MorphMath.circle(EyeBrand.CX, EyeBrand.CY, 306f) }
private val eyeTo by lazy { MorphMath.numbers(EyeBrand.BODY) }
private val playFrom = floatArrayOf(550f, 498f, 550f, 600f, 550f, 702f, 639.5f, 651f, 729f, 600f, 639.5f, 549f, 550f, 498f)
private val playTo = floatArrayOf(575f, 488f, 608f, 600f, 575f, 712f, 697f, 668f, 788f, 600f, 697f, 532f, 575f, 488f)
private fun bar(x: Float, w: Float, top: Float, bottom: Float, upper: Float = top, lower: Float = bottom) =
    floatArrayOf(x, top, x + w, upper, x + w, lower, x, bottom, x - w, lower, x - w, upper, x, top)
private val pauseFrom = listOf(bar(575f, 35f, 495f, 705f), bar(679f, 35f, 495f, 705f))
private val pauseTo = listOf(bar(588f, 24f, 488f, 712f, 555f, 645f), bar(666f, 24f, 488f, 712f, 555f, 645f))

private fun Path.cubics(from: FloatArray, to: FloatArray, k: Float): Path {
    fun at(i: Int) = MorphMath.lerp(from[i], to[i], k)
    reset()
    moveTo(at(0), at(1))
    for (i in 2 until from.size step 6) cubicTo(at(i), at(i + 1), at(i + 2), at(i + 3), at(i + 4), at(i + 5))
    close()
    return this
}

private fun Path.quads(from: FloatArray, to: FloatArray, k: Float): Path {
    fun at(i: Int) = MorphMath.lerp(from[i], to[i], k)
    reset()
    moveTo(at(0), at(1))
    for (i in 2 until from.size step 4) quadraticTo(at(i), at(i + 1), at(i + 2), at(i + 3))
    close()
    return this
}

private val knobStar by lazy { path("M24 2C24 15 33 24 46 24C33 24 24 33 24 46C24 33 15 24 2 24C15 24 24 15 24 2Z") }
private val sparkle by lazy { path("M50 0L60 40L100 50L60 60L50 100L40 60L0 50L40 40Z") }

/**
 * components/EyeTransport.tsx on the phone: shuffle, previous, the eye-shaped play button, next, repeat and the seek bar.
 * The pupil-follows-the-pointer effect is mouse-only in the original, so a touch screen has none.
 */
@Composable
fun EyeTransport(container: AppContainer, seeking: MutableState<Boolean>, modifier: Modifier = Modifier) {
    val state = container.player.state.collectAsStateWithLifecycle()
    val shuffle by remember { derivedStateOf { state.value.shuffle } }
    val repeat by remember { derivedStateOf { state.value.repeat } }
    val morph = LocalPlayerMorph.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((10 * K).dp)) {
            LoopButton(shuffle, if (shuffle) "Disable Shuffle" else "Enable Shuffle", shufflePaths, listOf(40f to 14f, 40f to 34f), flip = true, modifier = Modifier.reveal(morph)) {
                container.player.toggleShuffle()
            }
            SkipButton(-1, "Previous", Modifier.shared(morph, MorphKey.PREV, 0.75f)) { container.player.prev() }
            PlayButton(container)
            SkipButton(1, "Next", Modifier.shared(morph, MorphKey.NEXT, 0.75f)) { container.player.next(true) }
            LoopButton(
                repeat != Repeat.OFF,
                when (repeat) { Repeat.OFF -> "Enable repeat"; Repeat.ALL -> "Enable repeat one"; Repeat.ONE -> "Disable repeat" },
                repeatPaths, listOf(39f to 12f, 9f to 36f), flip = false, one = repeat == Repeat.ONE, modifier = Modifier.reveal(morph),
            ) { container.player.cycleRepeat() }
        }
        SeekBar(container, seeking)
    }
}

/** `.et-btn`: the icon shrinks to .82 while held; [fx] is read while drawing. */
@Composable
private fun TransportButton(on: Boolean, label: String, onClick: () -> Unit, one: Boolean = false, modifier: Modifier = Modifier, content: @Composable (Color, Modifier) -> Unit) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val ink by animateColorAsState(if (on) c.inkHi else c.inkDim, tween(200, easing = Ease), label = "et-ink")
    val press by animateFloatAsState(if (pressed) 0.82f else 1f, tween(120, easing = Ease), label = "et-press")
    Box(
        modifier
            .size((46 * K).dp)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(ink, Modifier.size((28 * K).dp).graphicsLayer { scaleX = press; scaleY = press })
        if (on) {
            val pop = remember { Animatable(if (still) 1f else 0f) }
            LaunchedEffect(Unit) { pop.animateTo(1f, tween(350, easing = Overshoot)) }
            Canvas(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).size(8.dp).graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                    rotationZ = -90f * (1f - pop.value)
                },
            ) { scale(size.width / 100f, size.height / 100f, Offset.Zero) { drawPath(sparkle, c.inkHi) } }
        }
        if (one) {
            BasicText(
                "1",
                Modifier.align(Alignment.TopEnd).padding(top = (6 * K).dp, end = (5 * K).dp),
                style = TextStyle(color = c.inkHi, fontSize = 10.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

/** progress 0..1 of the part of an effect that starts at [delay] and takes [duration], or null outside it (no fill) */
internal fun part(ms: Float, delay: Int, duration: Int): Float? {
    val t = (ms - delay) / duration
    return if (t <= 0f || t >= 1f) null else t
}

internal fun frames(p: Float, offsets: FloatArray, vararg values: Float) = PlayerMath.keyframes(p, offsets, values)

internal val Even3 = floatArrayOf(0f, 0.5f, 1f)

/** `skipFx`: stretch out and wrap around, ghost trails, speed streaks, bar squash, 3D tilt. [s] is the direction. */
@Composable
private fun SkipButton(s: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clock = remember { Animatable(SKIP_MS.toFloat()) }
    val tri = if (s < 0) triL else triR
    val bar = if (s < 0) barL else barR
    val triX = if (s < 0) 27.5f else 20.5f
    val barX = if (s < 0) 12f else 36f
    TransportButton(
        false, label,
        {
            scope.launch { clock.snapTo(0f); clock.animateTo(SKIP_MS.toFloat(), tween(SKIP_MS, easing = LinearEasing)) }
            onClick()
        },
        modifier = modifier,
    ) { ink, sizing ->
        Canvas(
            sizing.graphicsLayer {
                val p = part(clock.value, 0, 560)?.let { FxEase.transform(it) } ?: return@graphicsLayer
                val at = floatArrayOf(0f, 0.3f, 1f)
                rotationY = frames(p, at, 0f, 26f * s, 0f)
                val k = frames(p, at, 1f, 1.1f, 1f)
                scaleX = k
                scaleY = k
                // perspective: 220px
                cameraDistance = 220f * density / 72f
            },
        ) {
            val ms = clock.value
            scale(size.width / 48f, size.height / 48f, Offset.Zero) {
                for (i in 0..1) {
                    val p = part(ms, i * 70, 440)?.let { FxEase.transform(it) } ?: continue
                    translate((20f + i * 13f) * s * p, 0f) {
                        scale(1f + 0.3f * p, 1f, Offset(triX, 24f)) { drawPath(tri, ink, alpha = (0.55f * (1f - p)).coerceIn(0f, 1f)) }
                    }
                }
                val t = part(ms, 0, SKIP_MS)?.let { FxEase.transform(it) }
                val at = floatArrayOf(0f, 0.38f, 0.39f, 1f)
                val dx = if (t == null) 0f else frames(t, at, 0f, 16f * s, -16f * s, 0f)
                val sx = if (t == null) 1f else frames(t, at, 1f, 1.7f, 1.2f, 1f)
                val a = if (t == null) 1f else frames(t, at, 1f, 0f, 0f, 1f)
                translate(dx, 0f) { scale(sx, 1f, Offset(triX, 24f)) { drawPath(tri, ink, alpha = a.coerceIn(0f, 1f)) } }
                val sy = if (t == null) 1f else frames(t, floatArrayOf(0f, 0.22f, 0.55f, 0.8f, 1f), 1f, 0.5f, 1.2f, 0.95f, 1f)
                scale(1f, sy, Offset(barX, 24f)) { drawPath(bar, ink) }
                // the streaks grow from the side the arrow leaves
                val anchor = if (s < 0) 39f else 9f
                val far = if (s < 0) 47f else 1f
                for (i in 0..1) {
                    val p = part(ms, 60 + i * 50, 500)?.let { FxEase.transform(it) } ?: continue
                    val at3 = floatArrayOf(0f, 0.4f, 1f)
                    val grow = frames(p, at3, 0f, 1f, 0f).coerceAtLeast(0f)
                    val y = if (i == 0) 16f else 32f
                    drawLine(
                        ink, Offset(anchor, y), Offset(anchor + (far - anchor) * grow, y), 1.6f, StrokeCap.Round,
                        alpha = frames(p, at3, 0.9f, 0.7f, 0f).coerceIn(0f, 1f),
                    )
                }
            }
        }
    }
}

/** Shuffle / repeat with `loopFx`: the strokes redraw in turn, the stars spin and pop, the icon flips or turns. */
@Composable
private fun LoopButton(
    on: Boolean, label: String, strokes: List<Path>, stars: List<Pair<Float, Float>>, flip: Boolean, one: Boolean = false, modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clock = remember { Animatable(LOOP_MS.toFloat()) }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    TransportButton(
        on, label,
        {
            scope.launch { clock.snapTo(0f); clock.animateTo(LOOP_MS.toFloat(), tween(LOOP_MS, easing = LinearEasing)) }
            onClick()
        },
        one,
        modifier,
    ) { ink, sizing ->
        Canvas(
            sizing.graphicsLayer {
                val p = part(clock.value, 0, if (flip) 660 else 700)?.let { EaseInOut.transform(it) } ?: return@graphicsLayer
                cameraDistance = 220f * density / 72f
                if (flip) {
                    rotationY = frames(p, Even3, 0f, 180f, 360f)
                } else {
                    rotationZ = frames(p, Even3, 0f, 180f, 360f)
                    val k = frames(p, Even3, 1f, 0.82f, 1f)
                    scaleX = k
                    scaleY = k
                }
            },
        ) {
            val ms = clock.value
            scale(size.width / 48f, size.height / 48f, Offset.Zero) {
                val pen = Stroke(2.6f, cap = StrokeCap.Round)
                strokes.forEachIndexed { i, stroke ->
                    val t = part(ms, i * 140, 520)
                    if (t == null) {
                        drawPath(stroke, ink, style = pen)
                    } else {
                        measure.setPath(stroke, false)
                        segment.reset()
                        measure.getSegment(0f, measure.length * EaseInOut.transform(t).coerceIn(0f, 1f), segment, true)
                        drawPath(segment, ink, style = pen)
                    }
                }
                stars.forEachIndexed { i, at -> spinningStar(ink, at.first, at.second, part(ms, i * 140 + 100, 640)) }
            }
        }
    }
}

internal fun DrawScope.spinningStar(ink: Color, x: Float, y: Float, t: Float?) {
    val p = t?.let { FxEase.transform(it) }
    val turn = if (p == null) 0f else frames(p, Even3, 0f, 180f, 360f)
    val k = if (p == null) 1f else frames(p, Even3, 1f, 1.9f, 1f)
    translate(x, y) { rotate(turn, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(star, ink) } } }
}

/** The eye: press shrinks it, a tap blinks it, the pupil is the play / pause glyph (it pulses while the stream loads). */
@Composable
private fun PlayButton(container: AppContainer) {
    val c = LocalColors.current
    val state = container.player.state.collectAsStateWithLifecycle()
    val playing by remember { derivedStateOf { state.value.playing } }
    val buffering by remember { derivedStateOf { state.value.buffering } }
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, tween(150, easing = PlayPress), label = "eye-press")
    val turn = animateFloatAsState(if (playing) 1f else 0f, tween(400, easing = Overshoot), label = "eye-turn")
    val fade = animateFloatAsState(if (playing) 1f else 0f, tween(250, easing = Ease), label = "eye-fade")
    val open = remember { Animatable(1f) }
    val pulse = if (buffering) loadPulse() else null
    val morph = LocalPlayerMorph.current
    // rebuilt only while the morph runs; reused, so a frame allocates no path
    val body = remember { Path() }
    val playShape = remember { Path() }
    val pauseShapes = remember { listOf(Path(), Path()) }
    Box(
        Modifier
            .padding(horizontal = (6 * K).dp)
            .size((84 * K).dp, (70 * K).dp)
            .shared(morph, MorphKey.PLAY, 1.03f)
            .semantics { contentDescription = if (playing) "Pause" else "Play" }
            .clickable(source, indication = null, role = Role.Button) {
                container.player.toggle() // the sound first; the blink is only decoration
                scope.launch {
                    open.snapTo(1f)
                    open.animateTo(1f, keyframes {
                        durationMillis = 340
                        1f at 0 using EaseInOut
                        0.04f at 170 using EaseInOut
                    })
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = press; scaleY = press }) {
            // preserveAspectRatio: meet, centred
            val k = minOf(size.width / EyeBrand.VIEW_W, size.height / EyeBrand.VIEW_H)
            translate((size.width - EyeBrand.VIEW_W * k) / 2f, (size.height - EyeBrand.VIEW_H * k) / 2f) {
                scale(k, k, Offset.Zero) {
                    translate(0f, -EyeBrand.VIEW_TOP) {
                        // 0 = the card's round button, 1 = the eye: one shape all the way
                        val m = MorphMath.eye(morph.progress)
                        val whole = m >= 1f
                        drawPath(if (whole) eyeBody else body.cubics(eyeFrom, eyeTo, m), c.inkHi)
                        val centre = Offset(EyeBrand.CX, EyeBrand.CY)
                        scale(1f, open.value, centre) {
                            if (m > 0f) scale(m, m, centre) { drawPath(eyeAlmond, c.onPrimary) }
                            val load = pulse?.value ?: 1f
                            val t = turn.value
                            val a = fade.value
                            // dark on the round button, light on the pupil
                            val ink = lerp(c.onPrimary, c.inkHi, MorphMath.step(m, 0.42f, 0.16f))
                            fun DrawScope.glyphs() {
                                val playAt = Offset(681.5f, 600f)
                                val play = if (whole) glyphPlay else playShape.quads(playFrom, playTo, m)
                                rotate(90f * t, playAt) {
                                    scale(1f - 0.7f * t, 1f - 0.7f * t, playAt) { drawPath(play, ink, alpha = ((1f - a) * load).coerceIn(0f, 1f)) }
                                }
                                rotate(-90f * (1f - t), centre) {
                                    scale(0.3f + 0.7f * t, 0.3f + 0.7f * t, centre) {
                                        for (n in 0..1) {
                                            val pause = if (whole) glyphPause[n] else pauseShapes[n].cubics(pauseFrom[n], pauseTo[n], m)
                                            drawPath(pause, ink, alpha = (a * load).coerceIn(0f, 1f))
                                        }
                                    }
                                }
                            }
                            if (whole) clipPath(eyeAlmond) { glyphs() } else glyphs()
                        }
                    }
                }
            }
        }
    }
}

/** et-load: 0.9 s, down to .25 and back */
@Composable
private fun loadPulse() = rememberInfiniteTransition(label = "et-load").animateFloat(
    1f, 0.25f, infiniteRepeatable(tween(450, easing = EaseInOut), RepeatMode.Reverse), label = "et-load-a",
)

/** Where the finger let go, held until the song reports a new spot. */
private data class Sought(val ratio: Float, val from: Double)

/** elapsed · bar with buffered stretch and sparkle knob · duration. Dragging is visual; the song is sought once, on release. */
@Composable
private fun SeekBar(container: AppContainer, seeking: MutableState<Boolean>) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val state = container.player.state.collectAsStateWithLifecycle()
    val library = container.library.state.collectAsStateWithLifecycle()
    val morph = LocalPlayerMorph.current
    var drag by remember { mutableStateOf<Float?>(null) }
    var sought by remember { mutableStateOf<Sought?>(null) }
    val songId by remember { derivedStateOf { shownTrack(state.value)?.id } }
    LaunchedEffect(songId) { sought = null }

    fun ratio(): Float {
        drag?.let { return it }
        val s = state.value
        sought?.let { if (it.from == s.position) return it.ratio }
        return if (s.duration > 0) (s.position / s.duration).coerceIn(0.0, 1.0).toFloat() else 0f
    }
    val elapsed by remember {
        derivedStateOf {
            val s = state.value
            val moved = drag != null || sought?.from == s.position
            floor(if (moved) ratio() * s.duration else if (s.duration > 0) minOf(s.position, s.duration) else s.position)
        }
    }
    val total by remember { derivedStateOf { state.value.duration } }
    val buffered = animateFloatAsState(
        remember {
            derivedStateOf {
                val s = state.value
                // a song on the phone is already whole, so only a loading one shows the stretch
                val t = shownTrack(s)
                val onPhone = t != null && (!t.localPath.isNullOrEmpty() || t.id.startsWith("local:") || library.value.downloads[t.id]?.status == DownloadStatus.DONE)
                if (s.duration > 0 && !onPhone) maxOf(0.0, s.buffered, s.position / s.duration).coerceAtMost(1.0).toFloat() else 0f
            }
        }.value,
        tween(if (still) 0 else 350, easing = EaseOut), label = "buffered",
    )

    // the times tick over for a new song
    val tick = remember { Animatable(0f) }
    var seen by remember { mutableStateOf(songId) }
    LaunchedEffect(songId) {
        if (seen == songId) return@LaunchedEffect
        seen = songId
        if (still) return@LaunchedEffect
        tick.snapTo(0f)
        tick.animateTo(0f, keyframes {
            durationMillis = 350
            0f at 0 using EaseOut
            1f at 140 using EaseOut
        })
    }
    val time = TextStyle(color = c.inkDim, fontSize = 12.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    val ticking = Modifier.widthIn(min = 34.dp).graphicsLayer {
        alpha = (1f - 0.8f * tick.value).coerceIn(0f, 1f)
        translationY = -3.dp.toPx() * tick.value
    }

    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BasicText(Format.fmtTime(elapsed), Modifier.shared(morph, MorphKey.ELAPSED, 10.5f / 12f).then(ticking), style = time.copy(textAlign = TextAlign.End))
        Canvas(
            Modifier
                .weight(1f)
                .height(44.dp)
                .fullAnchor(morph, MorphKey.SEEK)
                .semantics { contentDescription = "Seek" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (state.value.duration <= 0) return@awaitEachGesture
                        down.consume()
                        fun at(x: Float) = PlayerMath.seekRatio(x, 0f, size.width.toFloat())
                        drag = at(down.position.x)
                        seeking.value = true
                        var commit = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val f = at(change.position.x)
                            change.consume()
                            if (change.pressed) { drag = f; continue }
                            commit = true
                            break
                        }
                        val v = drag
                        if (commit && v != null) {
                            val s = state.value
                            sought = Sought(v, s.position)
                            container.player.seek(minOf(s.duration, v * s.duration))
                        }
                        drag = null
                        seeking.value = false
                    }
                },
        ) {
            val r = ratio()
            // the line travels from the card's: drawn at the in-between place, so the knob is never stretched
            val p = morph.progress
            val a = if (p < 1f) morph.mini[MorphKey.SEEK] else null
            val b = if (p < 1f) morph.full[MorphKey.SEEK] else null
            val moving = a != null && b != null
            val x = if (a != null && b != null) (a.left - b.left) * (1f - p) else 0f
            val width = if (a != null && b != null) MorphMath.lerp(a.width, size.width, p) else size.width
            val mid = size.height / 2f + if (a != null && b != null) (a.center.y - b.center.y) * (1f - p) else 0f
            val h = MorphMath.lerp(4f, 3f, p).dp.toPx()
            val round = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
            val shown = if (p < 1f && !moving) MorphMath.step(p, 0.78f, 0.22f) else 1f
            fun rail(length: Float, color: Color) {
                if (length > 0f) drawRoundRect(color, Offset(x, mid - h / 2f), Size(length, h), round, alpha = shown)
            }
            rail(width, c.tint.copy(alpha = 0.18f))
            rail(width * buffered.value, c.tint.copy(alpha = 0.27f))
            rail(width * r, c.inkHi)
            val knob = 22.dp.toPx()
            val grow = if (drag != null) 1.5f else 1f
            val knobAlpha = MorphMath.step(p, 0.4f, 0.45f)
            translate(x + width * r - knob / 2f, mid - knob / 2f) {
                scale(grow, grow, Offset(knob / 2f, knob / 2f)) { scale(knob / 48f, knob / 48f, Offset.Zero) { drawPath(knobStar, c.inkHi, alpha = knobAlpha) } }
            }
        }
        BasicText(Format.fmtTime(total), Modifier.shared(morph, MorphKey.TOTAL, 10.5f / 12f).then(ticking), style = time)
    }
}
