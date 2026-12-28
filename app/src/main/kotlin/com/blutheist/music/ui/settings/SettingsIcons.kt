package com.blutheist.music.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.theme.LocalAppearance

// components/SettingsIcons.tsx + settingsIcons.css: the eight category icons on a 24-unit grid, each with its own motion,
// played once when the category is picked (on a phone there is no hover).

private val Spring = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
private val Out = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val InOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
private val Ease = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/** `.is-play` lasts 1.5 s; Sound's bars run 1.8 s and then finish their beat. */
private const val PLAY_MS = 1500
private const val SOUND_MS = 1800

private class Shape(d: String) {
    val path: Path = PathParser().parsePathString(d).toPath()
    val box: Rect = path.getBounds()
}

private fun circle(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${r * 2} 0a$r $r 0 1 0 ${-r * 2} 0Z"

private object Art {
    val halo = Shape(circle(12f, 12f, 10f))
    val head = Shape(circle(12f, 8f, 4f))
    val body = Shape("M4.5 21c0-4 3.4-6.5 7.5-6.5s7.5 2.5 7.5 6.5")
    val rim = Shape(circle(12f, 12f, 9f))
    val triangle = Shape("M10.2 8.6v6.8l5.6-3.4z")
    /** d, delay s, amplitude, period s */
    val bars = listOf(
        Bar(Shape("M2.5 10v4"), -0.1f, 1.5f, 0.85f), Bar(Shape("M6 7v10"), -0.5f, 1.3f, 1f),
        Bar(Shape("M9.5 4v16"), -0.3f, 1.2f, 0.8f), Bar(Shape("M13 8v8"), -0.7f, 1.35f, 1.1f),
        Bar(Shape("M16.5 5.5v13"), -0.2f, 1.25f, 0.9f), Bar(Shape("M20 9v6"), -0.6f, 1.5f, 0.95f),
    )
    val mic = Shape("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3ZM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21")
    val waves = listOf(
        Wave(Shape("M4 8.5a4.5 4.5 0 0 0 0 5"), 0f, -2f), Wave(Shape("M1.5 7a7 7 0 0 0 0 8"), 150f, -4f),
        Wave(Shape("M20 8.5a4.5 4.5 0 0 1 0 5"), 0f, 2f), Wave(Shape("M22.5 7a7 7 0 0 1 0 8"), 150f, 4f),
    )
    val palette = Shape("M12 3a9 9 0 1 0 0 18c1.3 0 1.9-.9 1.6-1.9-.4-1.1.3-2.3 1.5-2.3H17a4 4 0 0 0 4-4c0-5-4-9.8-9-9.8z")
    val dots = listOf(
        Dot(Shape(circle(7.5f, 11.5f, 1f)), 0f, Color(0xFFFF6B6B)), Dot(Shape(circle(10f, 7.5f, 1f)), 100f, Color(0xFFFFD166)),
        Dot(Shape(circle(14.5f, 7.8f, 1f)), 200f, Color(0xFF4DABF7)),
    )
    val book1 = Shape("M4.5 4v16")
    val book2 = Shape("M9 4v16")
    val book3 = Shape("M13.5 5.5l5 14.5")
    val top = Shape("M4 5.5a8 3 0 1 0 16 0a8 3 0 1 0-16 0Z")
    val layer1 = Shape("M4 5.5v13c0 1.7 3.6 3 8 3s8-1.3 8-3v-13")
    val layer2 = Shape("M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3")
    val bit = Shape(circle(12f, 9f, 1f))
    val stem = Shape("M12 11v5.5")
    val dot = Shape(circle(12f, 7.8f, 0.7f))
}

private class Bar(val shape: Shape, val delay: Float, val amp: Float, val period: Float)
private class Wave(val shape: Shape, val delay: Float, val x: Float)
private class Dot(val shape: Shape, val delay: Float, val colour: Color)

/** CSS keyframes: [stops] are (position 0..1, value); the timing function applies to each segment. */
private fun keys(p: Float, easing: CubicBezierEasing, vararg stops: Pair<Float, Float>): Float {
    if (p <= stops.first().first) return stops.first().second
    for (i in 1 until stops.size) {
        val (to, v) = stops[i]
        if (p <= to) {
            val (from, a) = stops[i - 1]
            return a + (v - a) * easing.transform(((p - from) / (to - from)).coerceIn(0f, 1f))
        }
    }
    return stops.last().second
}

/** Progress of one animation at [ms] since the pick; -1 = not running. */
private fun at(ms: Float, duration: Float, delay: Float = 0f): Float {
    val t = ms - delay
    return if (ms < 0f || t < 0f || t >= duration) -1f else t / duration
}

/** One shape, transformed about its own box (`transform-box: fill-box`). */
private fun DrawScope.part(
    s: Shape, ink: Color, width: Float = 1.7f, alpha: Float = 1f, dx: Float = 0f, dy: Float = 0f,
    sx: Float = 1f, sy: Float = 1f, turn: Float = 0f, pivot: Offset = s.box.center, filled: Boolean = false,
) {
    if (alpha <= 0f) return
    withTransform({
        translate(dx, dy)
        if (turn != 0f) rotate(turn, pivot)
        if (sx != 1f || sy != 1f) scale(sx, sy, pivot)
    }) {
        val a = alpha.coerceIn(0f, 1f)
        if (filled) drawPath(s.path, ink, a, Fill)
        else drawPath(s.path, ink, a, Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** si-halo: .7 → 0 while growing from .5 to 1.35; hidden at rest. */
private fun DrawScope.ripple(s: Shape, ink: Color, ms: Float, delay: Float = 0f) {
    val p = at(ms, 900f, delay)
    if (p < 0f) return
    val grow = keys(p, Out, 0f to 0.5f, 1f to 1.35f)
    part(s, ink, width = 1.2f, alpha = keys(p, Out, 0f to 0.7f, 1f to 0f), sx = grow, sy = grow)
}

private fun DrawScope.icon(id: String, ink: Color, ms: Float) {
    fun k(d: Float, delay: Float = 0f) = at(ms, d, delay)
    fun v(p: Float, rest: Float, easing: CubicBezierEasing, vararg stops: Pair<Float, Float>) = if (p < 0f) rest else keys(p, easing, *stops)
    when (id) {
        "account" -> {
            val p = k(800f)
            val head = v(p, 1f, Spring, 0f to 1f, 0.3f to 1.1f, 0.55f to 0.96f, 1f to 1f)
            part(Art.head, ink, dy = v(p, 0f, Spring, 0f to 0f, 0.3f to -3f, 0.55f to 0.8f, 1f to 0f), sx = head, sy = head)
            part(
                Art.body, ink, dy = v(p, 0f, Spring, 0f to 0f, 0.3f to 1.6f, 0.6f to -0.5f, 1f to 0f),
                sy = v(p, 1f, Spring, 0f to 1f, 0.3f to 0.88f, 0.6f to 1.05f, 1f to 1f),
            )
            ripple(Art.halo, ink, ms)
        }
        "playback" -> {
            val draw = k(900f)
            if (draw < 0f) part(Art.rim, ink) else {
                val measure = PathMeasure().apply { setPath(Art.rim.path, false) }
                val cut = Path()
                measure.getSegment(0f, measure.length * InOut.transform(draw), cut, true)
                drawPath(cut, ink, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            // the triangle waits out its delay already shrunk and unseen (fill-mode both)
            val t = if (ms < 0f) 1f else ((ms - 250f) / 700f).coerceIn(0f, 1f)
            val size = keys(t, Spring, 0f to 0.3f, 0.6f to 1.2f, 1f to 1f)
            part(Art.triangle, ink, alpha = keys(t, Spring, 0f to 0f, 0.6f to 1f), dx = keys(t, Spring, 0f to -2f, 0.6f to 1f, 1f to 0f), sx = size, sy = size)
            ripple(Art.rim, ink, ms, 550f)
        }
        "sound" -> for (bar in Art.bars) {
            var sy = 1f
            if (ms >= 0f) {
                val period = bar.period * 1000f
                val t = ms - bar.delay * 1000f
                // the beat running at SOUND_MS is finished, then the bar rests
                val end = (kotlin.math.floor((SOUND_MS - bar.delay * 1000f) / period) + 1f) * period
                if (t < end) sy = keys((t % period) / period, EaseInOut, 0f to 1f, 0.3f to bar.amp, 0.6f to 0.45f, 0.8f to bar.amp * 0.8f, 1f to 1f)
            }
            part(bar.shape, ink, width = 2f, sy = sy)
        }
        "lyrics" -> {
            val p = k(1000f)
            val size = v(p, 1f, Spring, 0f to 1f, 0.25f to 1.1f, 0.55f to 1f)
            part(Art.mic, ink, turn = v(p, 0f, Spring, 0f to 0f, 0.25f to -16f, 0.55f to 9f, 0.8f to -3f, 1f to 0f), sx = size, sy = size)
            for (w in Art.waves) {
                val q = k(900f, w.delay)
                if (q < 0f) continue
                val grow = keys(q, Out, 0f to 0.6f, 1f to 1.15f)
                part(w.shape, ink, width = 1.2f, alpha = keys(q, Out, 0f to 0f, 0.35f to 1f, 1f to 0f), dx = keys(q, Out, 0f to 0f, 1f to w.x), sx = grow, sy = grow)
            }
        }
        "display" -> {
            val p = k(900f)
            val size = v(p, 1f, Spring, 0f to 1f, 0.35f to 1.1f, 0.7f to 1f)
            part(Art.palette, ink, turn = v(p, 0f, Spring, 0f to 0f, 0.35f to -22f, 0.7f to 8f, 1f to 0f), sx = size, sy = size)
            for (d in Art.dots) {
                val q = k(900f, d.delay)
                val grow = v(q, 1f, Spring, 0f to 1f, 0.35f to 2f, 0.7f to 1.2f, 1f to 1f)
                val mix = v(q, 0f, Spring, 0f to 0f, 0.35f to 1f, 0.7f to 1f, 1f to 0f).coerceIn(0f, 1f)
                part(d.shape, lerp(ink, d.colour, mix), sx = grow, sy = grow, filled = true)
            }
        }
        "library" -> {
            fun book(s: Shape, delay: Float) {
                val q = k(700f, delay)
                part(s, ink, dy = v(q, 0f, Spring, 0f to 0f, 0.4f to -3f, 1f to 0f), sy = v(q, 1f, Spring, 0f to 1f, 0.4f to 1.06f, 1f to 1f))
            }
            book(Art.book1, 0f)
            book(Art.book2, 90f)
            part(
                Art.book3, ink, turn = v(k(1100f, 180f), 0f, Spring, 0f to 0f, 0.35f to -20f, 0.65f to -9f, 1f to 0f),
                pivot = Offset(Art.book3.box.center.x, Art.book3.box.bottom),
            )
        }
        "data" -> {
            fun lift(delay: Float) = v(k(800f, delay), 0f, Spring, 0f to 0f, 0.35f to -2.6f, 1f to 0f)
            part(Art.top, ink, dy = lift(0f))
            part(Art.layer1, ink, dy = lift(70f))
            part(Art.layer2, ink, dy = lift(140f))
            val q = k(900f)
            if (q >= 0f) part(
                Art.bit, ink, alpha = keys(q, InOut, 0f to 0f, 0.2f to 1f, 0.8f to 1f, 1f to 0f),
                dy = keys(q, InOut, 0f to -6f, 1f to 8f), filled = true,
            )
        }
        else -> {
            val ping = v(k(800f), 1f, Spring, 0f to 1f, 0.4f to 1.13f, 1f to 1f)
            part(Art.rim, ink, sx = ping, sy = ping)
            part(Art.stem, ink, sy = v(k(900f, 100f), 1f, Spring, 0f to 0f, 0.6f to 1.15f, 1f to 1f))
            val q = k(900f)
            val y = v(q, 0f, Spring, 0f to -5f, 0.35f to 1f, 0.55f to -2f, 0.75f to 0.4f, 1f to 0f)
            val a = v(q, 1f, Spring, 0f to 0f, 0.35f to 1f)
            part(Art.dot, ink, alpha = a, dy = y, filled = true)
            part(Art.dot, ink, alpha = a, dy = y)
            ripple(Art.rim, ink, ms)
        }
    }
}

/** [play] counts the picks of this category; each new value plays the motion once. */
@Composable
fun SettingsIcon(id: String, play: Int, ink: Color, modifier: Modifier = Modifier) {
    val reduce = LocalAppearance.current.reduceMotion
    val clock = remember { Animatable(-1f) }
    val lift = remember { Animatable(1f) }
    var seen by remember { mutableIntStateOf(play) }
    LaunchedEffect(play) {
        if (play == seen) return@LaunchedEffect
        seen = play
        if (reduce) return@LaunchedEffect
        val length = if (id == "sound") SOUND_MS + 1200 else PLAY_MS
        clock.snapTo(0f)
        clock.animateTo(length.toFloat(), tween(length, easing = LinearEasing))
        clock.snapTo(-1f)
    }
    LaunchedEffect(play) {
        if (reduce || play == 0) return@LaunchedEffect
        lift.animateTo(1.1f, tween(450, easing = Spring))
        lift.animateTo(1f, tween(450, delayMillis = PLAY_MS - 450, easing = Ease))
    }
    Canvas(modifier.size(20.dp).graphicsLayer { scaleX = lift.value; scaleY = lift.value }) {
        val ms = clock.value
        scale(size.width / 24f, Offset.Zero) { icon(id, ink, ms) }
    }
}
