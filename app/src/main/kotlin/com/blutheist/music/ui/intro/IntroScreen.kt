package com.blutheist.music.ui.intro

import com.blutheist.music.util.runQuietly
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blutheist.music.AppContainer
import com.blutheist.music.R
import com.blutheist.music.ui.IntroMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val ALMOND = "M268 600C420 494 540 466 627 466C714 466 834 494 985 600C834 706 714 734 627 734C540 734 420 706 268 600Z"
private const val BODY = "M627 100C627 250 650 310 740 360C880 435 1010 490 1100 555C1150 590 1190 596 1240 596C1190 596 1150 604 1100 640C1010 705 880 760 740 835C650 885 627 945 627 1100C627 945 604 885 514 835C374 760 244 705 154 640C104 604 64 596 15 596C64 596 104 590 154 555C244 490 374 435 514 360C604 310 627 250 627 100Z"
private const val STAR = "M627 466C627 540 680 595 750 600C680 605 627 660 627 735C627 660 574 605 505 600C574 595 627 540 627 466Z"

private val Glide = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
private val Rise = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Ripple = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

private fun CubicBezierEasing.at(t: Double) = transform(t.toFloat()).toDouble()

private const val PULSE_AT = 2570.0 // of the wordmark's own clock
private const val PULSE_MS = 2800.0

/** What changes per frame; read only while drawing. */
private class Show {
    var t by mutableDoubleStateOf(0.0)
    var px by mutableDoubleStateOf(0.0)
    var py by mutableDoubleStateOf(0.0)
    var still by mutableStateOf(false) // reduced motion: the final picture
    var resting by mutableStateOf<Pair<Double, Double>?>(null) // sparkle scale, turn while easing to rest
    var restBy by mutableDoubleStateOf(0.0)
    var fly by mutableStateOf<Pair<Rect, Rect>?>(null) // targets, once the glide begins
    var glide by mutableDoubleStateOf(0.0)
    var ground by mutableDoubleStateOf(0.999)

    fun pulse(): Pair<Double, Double> {
        val tw = t - IntroMath.WORD_AT - PULSE_AT
        if (still || tw <= 0) return 1.0 to 0.0
        val p = IntroMath.io((tw % PULSE_MS) / PULSE_MS)
        val o = doubleArrayOf(0.0, 0.5, 1.0)
        return IntroMath.frames(p, o, doubleArrayOf(1.0, 1.18, 1.0)) to IntroMath.frames(p, o, doubleArrayOf(0.0, 20.0, 0.0))
    }
}

/** Where everything sits on a screen of this size (intro.css, the phone's sizes). */
private class Stage(val width: Float, val height: Float, val density: Float) {
    val stack = minOf(width * 0.64f, height * 0.40f, 340f * density)
    private val logoHeight = stack * 1040f / 1254f
    private val wordWidth = stack * 0.82f
    private val wordHeight = wordWidth * 274f / 1346f
    val wrap = 14f * density + wordHeight + 8f * density
    private val top = (height - logoHeight - wrap) / 2f
    private val left = (width - stack) / 2f
    val logo = Rect(left, top, left + stack, top + logoHeight)
    val word = Rect(left + stack * 0.09f, logo.bottom + 14f * density, left + stack * 0.09f + wordWidth, logo.bottom + 14f * density + wordHeight)
}

/**
 * index.html `#intro` + public/intro.js + src/intro.ts: the eye draws itself and opens, the wordmark rises,
 * the sparkle flares; then the app is composed underneath and the two fly onto its top bar.
 */
@Composable
fun IntroScreen(
    container: AppContainer,
    light: Boolean,
    targets: IntroTargets,
    showApp: () -> Unit,
    done: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val show = remember { Show() }
    val fade = remember { Animatable(1f) }
    val letters = ImageBitmap.imageResource(R.drawable.blutheist_letters)
    val spark = ImageBitmap.imageResource(R.drawable.blutheist_spark)
    val origin = remember { arrayOf(Offset.Zero) }
    val size = remember { mutableStateOf(IntSize.Zero) }
    var passing by remember { mutableStateOf(false) } // handed over: touches go to the app
    val appReady = rememberUpdatedState(showApp)
    val finished = rememberUpdatedState(done)
    val sound = remember { arrayOf<MediaPlayer?>(null) }

    fun hush() {
        sound[0]?.let { runQuietly { it.release() } }
        sound[0] = null
    }
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) hush() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            targets.hidden = false
            // the last notes ring out a few seconds after the picture has gone
            Handler(Looper.getMainLooper()).postDelayed({ hush() }, 7000)
        }
    }

    LaunchedEffect(Unit) {
        val reduced = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        show.still = reduced
        val wantsSound = !reduced && context.getSharedPreferences(AppContainer.PREFS, Context.MODE_PRIVATE)
            .getBoolean(AppContainer.KEY_INTRO_SOUND, true)
        if (wantsSound) {
            sound[0] = withTimeoutOrNull(600) {
                withContext(Dispatchers.IO) {
                    val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    runCatching { MediaPlayer.create(context, R.raw.intro_sound, media, 0) }.getOrNull()
                }
            }
        }
        coroutineScope {
            val clock = if (reduced) null else launch {
                runQuietly { sound[0]?.start() }
                var first = 0L
                var last = 0L
                while (true) {
                    withFrameNanos { now ->
                        if (first == 0L) { first = now; last = now }
                        val t = (now - first) / 1e6 / IntroMath.SPEED
                        val ms = (now - last) / 1e6
                        show.px = IntroMath.follow(show.px, IntroMath.gazeX(t), ms)
                        show.py = IntroMath.follow(show.py, IntroMath.gazeY(t), ms)
                        show.t = t
                        last = now
                    }
                }
            }
            if (clock != null) {
                withTimeoutOrNull(15_000) { snapshotFlow { show.t >= IntroMath.END }.first { it } }
                // finish(): the sparkle eases from wherever its pulse is
                show.resting = show.pulse()
                clock.cancel()
                launch {
                    Animatable(0f).animateTo(1f, tween(260, easing = EaseOut)) { show.restBy = value.toDouble() }
                }
            }
            appReady.value()
            withTimeoutOrNull(12_000) { container.ready.await() }
            val still = reduced || container.settings.state.value.reduceAnimation
            if (!still) {
                delay(280)
                // drawn under the dark ground first, so nothing is built while the logo flies
                withTimeoutOrNull(1500) { snapshotFlow { targets.mark.height > 0f && targets.word.height > 0f }.first { it } }
                withFrameNanos { }
                withFrameNanos { }
            }
            passing = true
            withTimeoutOrNull(1500) {
                val mark = targets.mark
                val word = targets.word
                if (still || mark.height <= 0f || word.height <= 0f || size.value.height == 0) {
                    fade.animateTo(0f, tween(160))
                } else {
                    targets.hidden = true
                    show.fly = mark.translate(-origin[0]) to word.translate(-origin[0])
                    launch { Animatable(0.999f).animateTo(0f, tween(500, easing = EaseInOut)) { show.ground = value.toDouble() } }
                    Animatable(0f).animateTo(1f, tween(700, easing = Glide)) { show.glide = value.toDouble() }
                    targets.hidden = false
                    fade.animateTo(0f, tween(150))
                }
            }
            targets.hidden = false
        }
        finished.value()
    }

    val paths = remember {
        listOf(ALMOND, BODY, STAR).map { PathParser().parsePathString(it).toPath() }
    }
    val measure = remember { PathMeasure().apply { setPath(paths[1], false) } }
    val trace = remember { Path() }
    Canvas(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin[0] = it.positionInWindow(); size.value = it.size }
            .then(
                if (passing) Modifier else Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                },
            )
            .semantics { contentDescription = "Opening Blutheist" }
            .graphicsLayer { alpha = fade.value },
    ) {
        val stage = Stage(this.size.width, this.size.height, density)
        val t = if (show.still) IntroMath.END else show.t
        val ground = if (light) Color(0xFFFAF7F0) else Color.Black
        val ink = if (light) Color(0xFF111113) else Color.White
        val hole = if (light) Color(0xFFFAF7F0) else Color.Black
        drawRect(ground, alpha = show.ground.toFloat())

        val shift = if (show.still) 0f else {
            (stage.wrap / 2f * (1.0 - Rise.at(IntroMath.progress(t, IntroMath.RIPPLE_AT, 1800.0)))).toFloat()
        }
        val unit = stage.stack / 1254f
        val fly = show.fly
        val g = show.glide.toFloat()

        // ripple: its own layer under the logo, not scaled with it
        if (!show.still && t >= IntroMath.RIPPLE_AT) {
            val p = Ripple.at(IntroMath.progress(t, IntroMath.RIPPLE_AT, 1300.0)).toFloat()
            if (p < 1f) {
                drawCircle(
                    ink,
                    radius = 100f * unit * (1f + 5.2f * p),
                    center = Offset(stage.logo.left + 627f * unit, stage.logo.top + shift + (600f - 80f) * unit),
                    alpha = 0.55f * (1f - p),
                    style = Stroke(3.dp.toPx()),
                )
            }
        }

        // the logo
        withTransform({
            if (fly != null) {
                val from = stage.logo
                val k = fly.first.height / from.height
                translate(
                    (fly.first.center.x - from.left - k * (from.center.x - from.left)) * g,
                    (fly.first.center.y - from.top - k * (from.center.y - from.top)) * g,
                )
                scale(1f + (k - 1f) * g, 1f + (k - 1f) * g, from.topLeft)
            }
            translate(0f, shift)
            val grow = if (show.still) 1f else IntroMath.logoScale(t).toFloat()
            scale(grow, grow, stage.logo.center)
            translate(stage.logo.left, stage.logo.top)
            scale(unit, unit, Offset.Zero)
            translate(0f, -80f)
        }) {
            val body = if (show.still) 1f else IntroMath.bodyOpacity(t).toFloat()
            if (body > 0f) drawPath(paths[1], ink, alpha = body)
            val line = if (show.still) 0f else IntroMath.outlineOpacity(t).toFloat()
            val drawn = 1f - IntroMath.outlineOffset(t).toFloat()
            if (line > 0f && drawn > 0f) {
                trace.reset()
                measure.getSegment(0f, drawn * measure.length, trace, true)
                drawPath(trace, ink, alpha = line, style = Stroke(5f, join = StrokeJoin.Round))
            }
            if (show.still || t >= IntroMath.EYE_AT) {
                val lid = if (show.still) 1f else IntroMath.lid(t).toFloat()
                withTransform({ scale(1f, lid, Offset(627f, 600f)) }) {
                    drawPath(paths[0], hole)
                    clipPath(paths[0]) {
                        val drop = if (show.still) 0.0 else IntroMath.pupilDrop(t)
                        withTransform({ translate(show.px.toFloat(), (show.py + drop).toFloat()) }) {
                            drawCircle(ink, 155f, Offset(627f, 600f))
                            drawPath(paths[2], hole)
                        }
                    }
                }
            }
        }

        // the wordmark, in the picture's own pixels
        if (show.still || t >= IntroMath.WORD_AT) {
            val tw = t - IntroMath.WORD_AT
            val box = stage.word
            val k = box.width / 1346f
            withTransform({
                if (fly != null) {
                    val s = fly.second.height / box.height
                    translate((fly.second.left - box.left) * g, (fly.second.center.y - box.top - s * (box.height / 2f)) * g)
                    scale(1f + (s - 1f) * g, 1f + (s - 1f) * g, box.topLeft)
                }
                translate(box.left, box.top + shift)
                scale(k, k, Offset.Zero)
            }) {
                wordmark(show, tw, letters, spark, ink, light, 2.dp.toPx() / k)
            }
        }
    }
}

private fun DrawScope.wordmark(
    show: Show,
    tw: Double,
    letters: ImageBitmap,
    spark: ImageBitmap,
    ink: Color,
    light: Boolean,
    hair: Float,
) {
    val still = show.still
    val tint = if (light) ColorFilter.tint(ink) else null // the pictures are white

    if (!still) { // the halo: an ellipse 70% / 10% beyond the box
        val q = EaseOut.at(IntroMath.progress(tw, 0.0, 2000.0)).toFloat()
        val centre = Offset(673f, 137f)
        val rx = 1346f * 0.6f
        val grow = 0.6f + 0.4f * q
        withTransform({ scale(grow, grow * (274f * 1.2f) / rx, centre) }) {
            drawCircle(
                Brush.radialGradient(0f to ink.copy(alpha = 0.13f), 0.72f to ink.copy(alpha = 0f), 1f to ink.copy(alpha = 0f), center = centre, radius = rx),
                rx, centre, alpha = q,
            )
        }
    }

    for (k in 0..8) {
        val x = IntroMath.sliceX(k)
        val w = IntroMath.sliceW(k)
        val slide = if (still) 1.0 else Rise.at(IntroMath.progress(tw, k * 80.0, 1600.0))
        val rise = if (still) 1.0 else Rise.at(IntroMath.progress(tw, k * 80.0, 1250.0))
        val lit = 950.0 + k * 70.0
        val alpha = when {
            still -> 1.0
            tw >= lit -> 0.45 + 0.55 * EaseInOut.at(IntroMath.progress(tw, lit, 800.0))
            else -> 0.45 * rise
        }
        if (alpha <= 0.0) continue
        val dx = ((4 - k) * 0.16 * (1 - slide) * w).toFloat()
        clipRect(x + dx, 0f, x + w + dx, 274f) {
            val foot = Offset(x + dx, 274f)
            withTransform({
                translate(0f, (274.0 * 1.15 * (1 - rise)).toFloat())
                rotate((9.0 * (1 - rise)).toFloat(), foot)
                val s = (1.08 - 0.08 * rise).toFloat()
                scale(s, s, foot)
                translate(dx, 0f)
            }) {
                drawImage(
                    letters,
                    srcOffset = IntOffset(x, 0), srcSize = IntSize(w, 274),
                    dstOffset = IntOffset(x, 0), dstSize = IntSize(w, 274),
                    alpha = alpha.toFloat(), colorFilter = tint,
                )
            }
        }
    }

    // the sparkle: flares in, then its holder pulses
    val o = doubleArrayOf(0.0, 0.55, 1.0)
    val p = if (still) 1.0 else Rise.at(IntroMath.progress(tw, 1170.0, 1200.0))
    val rest = show.resting
    val (ps, pr) = if (rest != null) {
        val left = 1 - show.restBy
        (1 + (rest.first - 1) * left) to rest.second * left
    } else {
        show.pulse()
    }
    val grown = (IntroMath.frames(p, o, doubleArrayOf(0.0, 1.6, 1.0)) * ps).toFloat()
    val glint = IntroMath.frames(p, o, doubleArrayOf(0.0, 1.0, 1.0)).toFloat()
    if (grown > 0f && glint > 0f) {
        val at = IntOffset(981, 0)          // left 72.9%
        val wide = IntSize(105, 99)         // 7.8% × 36.1%
        val centre = Offset(at.x + wide.width / 2f, at.y + wide.height / 2f)
        withTransform({
            rotate((IntroMath.frames(p, o, doubleArrayOf(-200.0, 15.0, 0.0)) + pr).toFloat(), centre)
            scale(grown, grown, centre)
        }) {
            drawImage(spark, dstOffset = at, dstSize = wide, alpha = glint, colorFilter = tint)
        }
    }

    if (!still) { // the flare across the sparkle
        val f = EaseOut.at(IntroMath.progress(tw, 1320.0, 1200.0))
        val stops = doubleArrayOf(0.0, 0.35, 1.0)
        val alpha = IntroMath.frames(f, stops, doubleArrayOf(0.0, 1.0, 0.0)).toFloat()
        val half = (IntroMath.frames(f, stops, doubleArrayOf(0.0, 1.0, 1.15)) * 1346 * 0.7 / 2).toFloat()
        if (alpha > 0f && half > 0f) {
            val cx = 1346f * 0.767f
            val cy = 274f * 0.182f
            drawRect(
                Brush.horizontalGradient(
                    0f to ink.copy(alpha = 0f), 0.5f to ink, 1f to ink.copy(alpha = 0f),
                    startX = cx - half, endX = cx + half,
                ),
                topLeft = Offset(cx - half, cy - hair / 2f),
                size = Size(half * 2f, hair),
                alpha = alpha,
            )
        }
    }
}
