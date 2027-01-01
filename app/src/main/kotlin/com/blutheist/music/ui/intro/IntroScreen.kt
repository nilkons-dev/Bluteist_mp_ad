package com.blutheist.music.ui.intro

import kotlin.random.Random
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.PI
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blutheist.music.AppContainer
import com.blutheist.music.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val START = 0.5
private const val END = 2.2
private const val SPEED = 0.68

private val Glide = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

private fun seg(t: Double, a: Double, b: Double) = ((t - a) / (b - a)).coerceIn(0.0, 1.0)
private fun smooth(x: Double) = x * x * x * (x * (x * 6 - 15) + 10)
private fun spring(x: Double, damp: Double, freq: Double) = if (x >= 1.0) 1.0 else 1 - exp(-damp * x) * cos(freq * x)

/** What changes per frame; read only while drawing. */
private class Show {
    var t by mutableDoubleStateOf(START)
    var still by mutableStateOf(false) // reduced motion: the final picture
    var fly by mutableStateOf<Rect?>(null) // the top bar's logo, once the glide begins
    var glide by mutableDoubleStateOf(0.0)
    var ground by mutableDoubleStateOf(0.999)
}

/** The animation's shapes, in the HTML's coordinates. One per play, so the ink spreads differently each time. */
private class IntroArt {
    private fun parse(d: String) = PathParser().parsePathString(d).toPath()
    private val seed = DoubleArray(3) { Random.nextDouble() * 2 * PI }
    private val body = parse(
        "M407 361L610 293C638 283.5 662 281 690 281C776 281 847 350 847 420Q847 432 846 443C912 444 964 493 964 557" +
            "C964 621 910 673 842 673Q828 673 815 672V969H701V816A15 15 0 0 0 671 816V830H632V785A15.5 15.5 0 0 0 601 785" +
            "V830H563V457C530 450 505 468 485 497L407 624ZM407 626H537V969H407Z",
    )
    private val eye = parse("M580 458H783C776 512 735 554 682 554C629 554 588 512 580 458Z")
    private val lidClip = parse("M576 454H787C780 514 737 558 682 558C627 558 584 514 576 454Z")
    private val blob = Path()
    private val tooth = Path()
    private val pupil = Path()
    private val lid = Path()
    private val leftStart = reach(582.0, 832.0)
    private val rightStart = reach(651.5, 832.0)

    private fun radius(q: Double, t: Double): Double {
        val n = 0.55 * sin(2 * q + seed[0]) + 0.3 * sin(3 * q + seed[1]) + 0.15 * sin(5 * q + seed[2])
        val delay = 0.08 * (1 + n)
        val a = q + PI / 2
        val triangle = 1 + 0.2 * cos(3 * a) + 0.04 * cos(6 * a)
        val x = seg(t, 0.5 + delay, 1.7 + delay)
        return 560 * (1 + (triangle - 1) * minOf(1.0, x * 3)) * spring(x, 5.0, 7.0)
    }

    /** The moment the ink reaches a point. */
    private fun reach(x: Double, y: Double): Double {
        var t = 0.5
        while (t < 1.5 && radius(atan2(y - 627, x - 686), t) < hypot(x - 686, y - 627)) t += 0.005
        return t
    }

    private fun DrawScope.drawTooth(x1: Float, x2: Float, t: Double, start: Double, ink: Color) {
        val x = seg(t, start, start + 1.05)
        val e = spring(x, 4.2, 12.0).toFloat()
        val y = 828f + 125f * e
        val k = 14f * (e - 1f)
        val swell = if (x < 1.0) (11 * exp(-3 * x) * sin(12 * x)).toFloat() else 0f
        val m = (y + 828f) / 2f
        val cy = y + 26f * minOf(1f, e * 2f)
        tooth.reset()
        tooth.moveTo(x1, 828f)
        tooth.lineTo(x2, 828f)
        tooth.cubicTo(x2 - k, m, x2 + swell, m, x2 + swell, y)
        tooth.cubicTo(x2 + swell, cy, x1 - swell, cy, x1 - swell, y)
        tooth.cubicTo(x1 - swell, m, x1 + k, m, x1, 828f)
        tooth.close()
        drawPath(tooth, ink)
    }

    fun DrawScope.draw(t: Double, ink: Color, hole: Color) {
        blob.reset()
        for (i in 0 until 180) {
            val q = i / 180.0 * PI * 2
            val r = radius(q, t)
            val px = (686 + r * cos(q)).toFloat()
            val py = (627 + r * sin(q)).toFloat()
            if (i == 0) blob.moveTo(px, py) else blob.lineTo(px, py)
        }
        blob.close()
        clipPath(blob) {
            drawPath(body, ink)
            drawTooth(563f, 601f, t, leftStart, ink)
            drawTooth(632f, 671f, t, rightStart, ink)
        }
        if (t < 1.2) return

        drawPath(eye, hole)
        val u = seg(t, 1.24, 1.94)
        val drop = spring(u, 4.2, 12.0)
        val b = (472 + 35 * drop).toFloat()
        val c = (472 + 20 * drop).toFloat()
        val half = (43 * (1 - 0.15 * maxOf(0.0, drop - 1))).toFloat()
        pupil.reset()
        pupil.moveTo(682f - half, 448f)
        pupil.lineTo(682f + half, 448f)
        pupil.lineTo(682f + half, 472f)
        pupil.cubicTo(682f + half - 2f, c, 682f + half - 20f, b, 682f, b)
        pupil.cubicTo(682f - half + 20f, b, 682f - half + 2f, c, 682f - half, 472f)
        pupil.close()
        clipPath(eye) { drawPath(pupil, ink) }

        // half-lidded, then a blink
        val shut = when {
            t >= 1.79 -> 1.02 * (1 - smooth(seg(t, 1.79, 1.93)))
            t >= 1.68 -> 0.2 + 0.82 * smooth(seg(t, 1.68, 1.77))
            else -> 1 - 0.8 * smooth(seg(t, 1.2, 1.38))
        }
        val y = (452 + 14 * shut).toFloat()
        val mid = (452 + 106 * shut).toFloat()
        lid.reset()
        lid.moveTo(570f, 440f)
        lid.lineTo(793f, 440f)
        lid.lineTo(793f, y)
        lid.quadraticTo(682f, 2 * mid - y, 570f, y)
        lid.close()
        clipPath(lidClip) { drawPath(lid, ink) }
    }
}

/** docs/brand/logo-intro.html: the ink spreads into the Meuesta mark, the teeth stretch, the eye opens; then the mark flies onto the top bar. Logo only, no wordmark. */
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
                while (true) {
                    withFrameNanos { now ->
                        if (first == 0L) first = now
                        show.t = minOf(START + (now - first) / 1e9 * SPEED, END)
                    }
                }
            }
            if (clock != null) {
                withTimeoutOrNull(15_000) { snapshotFlow { show.t >= END }.first { it } }
                clock.cancel()
            }
            appReady.value()
            withTimeoutOrNull(12_000) { container.ready.await() }
            val still = reduced || container.settings.state.value.reduceAnimation
            if (!still) {
                delay(280)
                // drawn under the dark ground first, so nothing is built while the logo flies
                withTimeoutOrNull(1500) { snapshotFlow { targets.mark.height > 0f }.first { it } }
                withFrameNanos { }
                withFrameNanos { }
            }
            passing = true
            withTimeoutOrNull(1500) {
                val mark = targets.mark
                if (still || mark.height <= 0f || size.value.height == 0) {
                    fade.animateTo(0f, tween(160))
                } else {
                    targets.hidden = true
                    show.fly = mark.translate(-origin[0])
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

    val art = remember { IntroArt() }
    Canvas(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin[0] = it.positionInWindow(); size.value = it.size }
            .then(
                if (passing) Modifier else Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                },
            )
            .semantics { contentDescription = "Opening Meuesta" }
            .graphicsLayer { alpha = fade.value },
    ) {
        drawRect(if (light) Color(0xFFF9F9F0) else Color.Black, alpha = show.ground.toFloat())
        val ink = if (light) Color(0xFF050505) else Color(0xFFF5F3E8)
        val hole = if (light) Color(0xFFF9F9F0) else Color.Black
        // the same height as the previous intro logo: min(64% width, 40% height, 340 dp) x 1040/1254
        val h = minOf(this.size.width * 0.64f, this.size.height * 0.40f, 340f * density) * 1040f / 1254f
        val w = h * 557f / 692f
        val from = Rect(Offset((this.size.width - w) / 2f, (this.size.height - h) / 2f), Size(w, h))
        val fly = show.fly
        val g = show.glide.toFloat()
        val t = if (show.still) END else show.t
        withTransform({
            if (fly != null) {
                val k = 1f + (fly.height / h - 1f) * g
                translate((fly.center.x - from.center.x) * g, (fly.center.y - from.center.y) * g)
                scale(k, k, from.center)
            }
            translate(from.left, from.top)
            scale(h / 692f, h / 692f, Offset.Zero)
            translate(-407f, -281f)
        }) {
            val grow = (1.08 - 0.08 * smooth(seg(t, 0.0, 2.0))).toFloat()
            withTransform({ scale(grow, grow, Offset(686f, 627f)) }) { art.run { draw(t, ink, hole) } }
        }
    }
}
