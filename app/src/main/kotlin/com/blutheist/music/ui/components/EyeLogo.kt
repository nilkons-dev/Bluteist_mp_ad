package com.blutheist.music.ui.components

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Where the finger last moved anywhere on screen (window coordinates): the eye's pupil follows it, as it followed the pointer. */
class PointerTrail {
    val moves = MutableSharedFlow<Offset>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
}

val LocalPointerTrail = staticCompositionLocalOf<PointerTrail?> { null }

/** Listens on the whole screen without taking anything from the screens below (Initial pass, nothing consumed). */
fun Modifier.trackPointer(trail: PointerTrail, origin: () -> Offset): Modifier = pointerInput(trail) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Move) e.changes.firstOrNull()?.let { trail.moves.tryEmit(origin() + it.position) }
        }
    }
}

private fun easeOut(t: Float) = 1f - (1f - t).pow(3)
private fun easeIo(t: Float) = if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f

/** components/EyeLogo.tsx's tween: [ms] of animation frames from [a] to [b]. */
private suspend fun tween(a: Float, b: Float, ms: Int, e: (Float) -> Float, apply: (Float) -> Unit) {
    val start = androidx.compose.runtime.withFrameNanos { it }
    while (true) {
        val now = androidx.compose.runtime.withFrameNanos { it }
        val t = ((now - start) / 1_000_000f / ms).coerceIn(0f, 1f)
        apply(a + (b - a) * e(t))
        if (t >= 1f) return
    }
}

private const val VIEW_X = 407f
private const val VIEW_Y = 281f
private const val VIEW_W = 557f
private const val VIEW_H = 692f
private const val EYE_X = 682f
private const val EYE_Y = 500f
private const val EYE_TOP = 458f

private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

private val body: Path by lazy {
    parse(
        "M407 361L610 293C638 283.5 662 281 690 281C776 281 847 350 847 420Q847 432 846 443C912 444 964 493 964 557" +
            "C964 621 910 673 842 673Q828 673 815 672V969H701V816A15 15 0 0 0 671 816V958A19.5 15 0 0 1 632 958V785" +
            "A15.5 15.5 0 0 0 601 785V958A19 15 0 0 1 563 958V457C530 450 505 468 485 497L407 624Z" +
            "M407 626H537V969H407Z",
    )
}
private val almond: Path by lazy { parse("M580 458H783C776 512 735 554 682 554C629 554 588 512 580 458Z") }
private val pupil: Path by lazy { parse("M639 472H725C723 492 705 507 682 507C659 507 641 492 639 472Z") }

/** The still Meuesta mark (eye open), in the artwork's coordinates; [MeuestaMarkBounds] is what it covers. */
internal val MeuestaMark: Path by lazy {
    Path.combine(PathOperation.Union, Path.combine(PathOperation.Difference, body, almond), pupil)
}
internal val MeuestaMarkBounds = Rect(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H)

/**
 * The Meuesta logo, alive (components/EyeLogo.tsx): the pupil follows the finger, the eye blinks now and then and glances
 * about when left alone, and a tap closes it, opens it and turns the pupil red for a few seconds. The loops run only while
 * the app is on screen, and the frame loop only while something moves, so an idle logo costs nothing.
 * [reduce] = the Reduce animation setting; [height] is the logo's height (the width follows the artwork's proportions).
 */
@Composable
fun EyeLogo(height: Dp, reduce: () -> Boolean, modifier: Modifier = Modifier, interactive: Boolean = true) {
    val trail = LocalPointerTrail.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val s = remember { EyeState() }
    val width = height * (VIEW_W / VIEW_H)

    LaunchedEffect(interactive, trail) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            coroutineScope {
                // the pupil eases toward its target while it is still travelling, or the red glow pulses
                launch {
                    for (ignored in s.kicks) {
                        while (abs(s.tx - s.px) > 0.02f || abs(s.ty - s.py) > 0.02f || s.red > 0.01f) {
                            val n = androidx.compose.runtime.withFrameNanos { it }
                            s.px += (s.tx - s.px) * 0.14f
                            s.py += (s.ty - s.py) * 0.14f
                            s.clock = n / 1_000_000
                        }
                        s.clock = System.nanoTime() / 1_000_000
                    }
                }
                if (trail != null) launch {
                    trail.moves.collect { s.lastMove = System.nanoTime(); s.look(it) }
                }
                // blinks, now and then
                launch {
                    while (true) {
                        delay(2400L + (Random.nextFloat() * 3600f).toLong())
                        if (reduce()) continue
                        s.blink()
                        if (Random.nextFloat() < 0.22f) { delay(120); s.blink() }
                    }
                }
                // left alone for a while, it glances about
                launch {
                    while (true) {
                        delay(400)
                        if (!reduce() && (System.nanoTime() - s.lastMove) / 1_000_000 > 3000 && Random.nextFloat() < 0.25f) {
                            s.tx = (Random.nextFloat() * 2f - 1f) * 80f
                            s.ty = (Random.nextFloat() * 2f - 1f) * 28f
                            s.kick()
                        }
                    }
                }
            }
        }
    }

    val scope = rememberCoroutineScope()
    val tap = if (interactive) Modifier.pointerInput(Unit) {
        // the whole logo takes the tap (the brand button around it still gets its click: nothing is consumed)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val at = down.position + s.bounds.topLeft
            scope.launch { s.onDown(at) }
        }
    } else Modifier

    Canvas(
        modifier
            .size(width, height)
            .semantics { contentDescription = "Meuesta" }
            .onGloballyPositioned { s.bounds = it.boundsInWindow() }
            .then(tap),
    ) {
        val k = size.height / VIEW_H
        // the pupil's glow: a pulse that breathes while the red is on
        val pulse = s.red * (0.85f + 0.15f * sin(s.clock / 260f))
        val red = s.red
        withTransform({ scale(k, k, Offset.Zero); translate(-VIEW_X, -VIEW_Y) }) {
            drawPath(body, Color.White)
            // the lid comes down from the straight top edge of the eye
            withTransform({
                translate(0f, EYE_TOP)
                scale(1f, max(s.lid, 0.04f), Offset.Zero)
                translate(0f, -EYE_TOP)
            }) {
                drawPath(almond, Color.Black)
                clipPath(almond) {
                    withTransform({ translate(s.px * 0.32f, s.py * 0.25f) }) {
                        if (red > 0.01f) {
                            val sigma = (14f * pulse * k).coerceAtLeast(0.1f)
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = Color(255, 30, 30, (pulse.coerceIn(0f, 1f) * 255).roundToInt()).toArgb()
                                maskFilter = BlurMaskFilter((sigma * 2f / k).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
                            }
                            drawIntoCanvas { it.nativeCanvas.drawPath(pupil.asAndroidPath(), paint) }
                        }
                        drawPath(pupil, Color(255, (255 - 235 * red).roundToInt(), (255 - 235 * red).roundToInt()))
                    }
                }
            }
        }
    }
}

/** The eye's moving parts; plain numbers read while drawing, so a frame redraws the logo without recomposing anything. */
private class EyeState {
    var lid by mutableFloatStateOf(1f)
    var px by mutableFloatStateOf(0f)
    var py by mutableFloatStateOf(0f)
    var red by mutableFloatStateOf(0f)
    var clock by mutableLongStateOf(0L)
    var tx = 0f
    var ty = 0f
    var busy = false
    var lastMove = System.nanoTime()
    var redToken = 0
    var bounds: Rect = Rect.Zero
    val kicks = Channel<Unit>(Channel.CONFLATED)

    fun kick() { kicks.trySend(Unit) }

    /** Aim the pupil at a point of the window (the logo's own centre is the origin of the look). */
    fun look(p: Offset) {
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val sx = (p.x - bounds.left) / bounds.width * VIEW_W + VIEW_X - EYE_X
        val sy = VIEW_Y + (p.y - bounds.top) / bounds.height * VIEW_H - EYE_Y
        val d = hypot(sx, sy).takeIf { it != 0f } ?: 1f
        val k = min(1f, d / 300f)
        tx = sx / d * k * 88f
        ty = sy / d * k * 34f
        kick()
    }

    suspend fun blink() {
        if (busy) return
        busy = true
        try {
            tween(1f, 0f, 95, ::easeOut) { lid = it }
            tween(0f, 1f, 150, ::easeOut) { lid = it }
        } finally { busy = false }
    }

    /** A tap: close, open, then the pupil goes red for a few seconds. */
    suspend fun onDown(at: Offset) {
        if (busy) return
        busy = true
        look(at)
        val tok = ++redToken
        try {
            tween(lid, 0f, 170, ::easeOut) { lid = it }
            delay(380)
            tween(0f, 1f, 260, ::easeOut) { lid = it }
        } finally { busy = false }
        tween(red, 1f, 350, ::easeOut) { red = it; kick() }
        delay(5000)
        if (tok != redToken) return
        tween(1f, 0f, 1000, ::easeIo) { red = it; kick() }
    }
}
