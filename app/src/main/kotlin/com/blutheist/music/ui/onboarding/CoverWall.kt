package com.blutheist.music.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.CoverDrum
import com.blutheist.music.ui.DrumCover
import com.blutheist.music.ui.WallMath
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan

private const val MID = 5
private const val COUNT = 12
private const val PULL = 1.1
private const val FLING_MAX = 3200.0
private const val SCALE = 1.34f
private val EASE = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** ring index, turned round, seconds per loop, direction: CoverWall.tsx ROWS. */
private class RowSpec(val ring: Int, val reversed: Boolean, val dir: Int, val secs: Int)

private val ROWS = listOf(
    RowSpec(0, false, -1, 190), RowSpec(1, false, 1, 230), RowSpec(2, false, -1, 205), RowSpec(3, false, 1, 245),
    RowSpec(4, false, -1, 215), RowSpec(0, true, 1, 235), RowSpec(2, true, -1, 225), RowSpec(1, true, 1, 250),
    RowSpec(4, true, -1, 210), RowSpec(3, true, 1, 240), RowSpec(0, false, -1, 200), RowSpec(2, false, 1, 228),
)

/** The rows' positions, shared by the wall and by the drag handler that sits over it. */
class WallState {
    internal val offsets = List(COUNT) { mutableFloatStateOf(0f) }
    internal var rows: List<WallMath.Row> = emptyList()
    internal var held = -1
    private var still = false
    internal var pitch = 0f
    private var speed = 0.0
    private var movedAt = 0L

    internal fun setWidth(tile: Float, gap: Float, still: Boolean) {
        if (pitch == tile + gap && this.still == still) return
        this.still = still
        val old = rows
        pitch = tile + gap
        val width = 12 * pitch.toDouble()
        rows = List(COUNT) { i ->
            val off = old.getOrNull(i)?.let { it.off / it.width * width } ?: (-((i * 0.137 + 0.08) % 1) * width)
            offsets[i].floatValue = off.toFloat()
            WallMath.Row(off, 0.0, width, if (still) 0.0 else ROWS[i].dir * width / ROWS[i].secs)
        }
    }

    internal fun grab(row: Int, at: Long) {
        held = row
        speed = 0.0
        movedAt = at
    }

    /** [dx] in the wall's own px (screen travel times [PULL]). */
    internal fun pull(dx: Double, at: Long) {
        val r = rows.getOrNull(held) ?: return
        val dt = maxOf(0.001, (at - movedAt) / 1000.0)
        r.off += dx
        speed = speed * 0.6 + (dx / dt) * 0.4
        r.vel = speed.coerceIn(-FLING_MAX, FLING_MAX)
        movedAt = at
        WallMath.step(r, 0.0, true)
        offsets[held].floatValue = r.off.toFloat()
    }

    internal fun release(at: Long) {
        // held still before letting go: no fling
        if (at - movedAt > 90) rows.getOrNull(held)?.vel = 0.0
        held = -1
    }
}

/** A sideways pull anywhere on the screen takes the row under the finger (the page's own scroll stays vertical). */
fun Modifier.wallDrag(state: WallState): Modifier = pointerInput(state) {
    var last = 0L
    detectHorizontalDragGestures(
        onDragStart = { at ->
            val x = (at.x - size.width / 2f) / density
            val y = (at.y - size.height / 2f) / density
            // the rows lean -7 degrees
            val across = y - x * tan(Math.toRadians(-7.0)).toFloat()
            val row = (5.5f + across / (state.pitch * SCALE * 0.93f)).roundToInt().coerceIn(0, COUNT - 1)
            last = 0L
            state.grab(row, 0L)
        },
        onDragEnd = { state.release(last) },
        onDragCancel = { state.release(last) },
    ) { change, amount ->
        change.consume()
        last = change.uptimeMillis
        state.pull(amount / density * PULL / SCALE.toDouble(), last)
    }
}

/** components/CoverWall.tsx as the phone shows it: rows of covers on a tilted plane, drifting against each other. */
@Composable
fun CoverWall(state: WallState, turn: Int) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion

    // the light moves through the middle ring: every 5.2 s, and three places at each step of the flow
    var index by remember { mutableIntStateOf(0) }
    var seen by remember { mutableIntStateOf(turn) }
    val mid = CoverDrum.rings[MID % CoverDrum.rings.size]
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(5200)
            index = (index + 1) % mid.size
        }
    }
    LaunchedEffect(turn) {
        if (turn != seen) {
            seen = turn
            index = (index + 3) % mid.size
        }
    }
    val lit = mid[index]

    val enter = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(1600, delayMillis = 100, easing = EASE)) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tile = (maxWidth.value * 0.21f).coerceIn(78f, 104f)
        val gap = 10f
        val width = maxWidth.value
        val height = maxHeight.value
        remember(tile, still) { state.setWidth(tile, gap, still) }
        LaunchedEffect(state) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9).coerceIn(0.001, 0.05)
                last = now
                state.rows.forEachIndexed { i, r ->
                    if (state.held != i) {
                        WallMath.step(r, dt, false)
                        state.offsets[i].floatValue = r.off.toFloat()
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = enter.value
                val s = SCALE * (1.06f - 0.06f * enter.value)
                scaleX = s
                scaleY = s
                rotationX = 22f
                rotationY = -20f
                rotationZ = -7f
                cameraDistance = 2200f * density / 72f
            },
        ) {
            val total = COUNT * tile + (COUNT - 1) * gap
            ROWS.forEachIndexed { r, spec ->
                WallRow(state, r, spec, tile, width, (height - total) / 2 + r * (tile + gap), lit, still)
            }
        }
        // darker toward the words at the foot
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to c.base.copy(alpha = 0.5f), 0.16f to c.base.copy(alpha = 0f), 0.38f to c.base.copy(alpha = 0.06f),
                    0.62f to c.base.copy(alpha = 0.7f), 1f to c.base.copy(alpha = 0.92f),
                ),
            ),
        )
    }
}

@Composable
private fun WallRow(state: WallState, r: Int, spec: RowSpec, tile: Float, width: Float, top: Float, lit: DrumCover, still: Boolean) {
    val covers = remember(spec) { CoverDrum.rings[spec.ring].let { if (spec.reversed) it.asReversed() else it } }
    val pitch = state.pitch
    val rowWidth = 36 * pitch
    // the point of the row that sits at the middle of the screen
    val focus = 0.478f * rowWidth
    val first by remember(pitch, width) {
        derivedStateOf { floor((focus - state.offsets[r].floatValue - width) / pitch).toInt().coerceAtLeast(0) }
    }
    val shown = (2 * width / pitch).toInt() + 2
    for (k in first until minOf(36, first + shown)) {
        key(k) {
            val cover = covers[k % covers.size]
            val dim by animateFloatAsState(if (cover === lit) 0f else 0.22f, tween(if (still) 0 else 500))
            val light = LocalColors.current.base.red > 0.5f
            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (k * pitch + state.offsets[r].floatValue - focus + width / 2).dp.roundToPx(),
                            top.dp.roundToPx(),
                        )
                    }
                    .requiredSize(tile.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(LocalColors.current.panel),
            ) {
                Artwork(WallMath.art(cover.art), Modifier.fillMaxSize(), radius = 12.dp)
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (light) dim * (0.06f / 0.22f) else dim }.background(Color.Black))
                Box(Modifier.fillMaxSize().border(1.dp, LocalColors.current.inkHi.copy(alpha = 0.1f), RoundedCornerShape(12.dp)))
            }
        }
    }
}
