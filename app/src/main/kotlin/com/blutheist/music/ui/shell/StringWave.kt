package com.blutheist.music.ui.shell

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.*

/** State of the wave: plucks wake a frame loop that sleeps again when the string is still. Only the draw phase reads it. */
class StringWaveState(private val reduce: () -> Boolean) {
    private val sim = StringSim()
    private var focus = 0.0
    private var focusTarget = 0.0
    var width = 0.0
    var wake by mutableIntStateOf(0)
        private set
    private var frame by mutableIntStateOf(0)

    fun pluck(x: Double, amp: Double, spread: Double) {
        if (reduce() || width <= 0) return
        sim.pluck(x, amp, spread, width)
        wake++
    }

    fun focus(on: Boolean, tapped: Boolean) {
        focusTarget = if (on) 1.0 else 0.0
        if (on && !tapped) pluck(width / 2, -3.4, 10.0)
        wake++
    }

    suspend fun run() {
        var last = 0L
        while (true) {
            var moving = true
            withFrameNanos { now ->
                val dt = if (last != 0L) min((now - last) / 16_667_000.0, 3.0) else 1.0
                last = now
                sim.step(dt)
                focus += (focusTarget - focus) * (1 - exp(-dt * .11))
                if (abs(focusTarget - focus) < .002) focus = focusTarget
                moving = sim.energy() > .08 || focus != focusTarget
                if (!moving) sim.rest()
                frame++
            }
            if (!moving) return
        }
    }

    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }

    /** Outline with four rounded corners plus the live string along the bottom, in dp; [w] x [h] is the field. */
    fun draw(canvas: android.graphics.Canvas, w: Float, h: Float, density: Float, light: Boolean) {
        frame // redraw on every step
        val f = focus.toFloat()
        val r = StringSim.R.toFloat()
        val q = r - .5f
        val right = w - .5f
        val top = .5f
        val base = h - .5f
        paint.color = if (light) android.graphics.Color.argb(((.8f + .2f * f) * 255).toInt(), 17, 17, 19)
        else android.graphics.Color.argb(((.58f + .2f * f) * 255).toInt(), 255, 255, 255)
        paint.strokeWidth = if (light) 1.5f + .3f * f else 1.4f + .2f * f
        val glow = if (light) android.graphics.Color.argb(71, 17, 17, 19) else android.graphics.Color.argb(89, 255, 255, 255)
        if (f > 0f) paint.setShadowLayer(3.5f * f * density, 0f, 0f, glow) else paint.clearShadowLayer()
        canvas.save()
        canvas.scale(density, density)
        path.rewind()
        path.moveTo(w - r, base)
        path.arcTo(right - 2 * q, base - 2 * q, right, base, 90f, -90f, false)
        path.arcTo(right - 2 * q, top, right, top + 2 * q, 0f, -90f, false)
        path.arcTo(.5f, top, .5f + 2 * q, top + 2 * q, 270f, -90f, false)
        path.arcTo(.5f, base - 2 * q, .5f + 2 * q, base, 180f, -90f, false)
        canvas.drawPath(path, paint)
        val n = StringSim.N
        val sx = (w - 2 * r) / (n - 1)
        fun yy(i: Int): Float { val y = sim.y[i]; return base + if (y < 0) -30f * tanh(-y / 30f) else 7f * tanh(y / 7f) }
        path.rewind()
        path.moveTo(r, yy(0))
        for (i in 1 until n - 1) {
            val x0 = r + i * sx
            val y0 = yy(i)
            path.quadTo(x0, y0, x0 + sx / 2, (y0 + yy(i + 1)) / 2)
        }
        path.lineTo(w - r, yy(n - 1))
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

/** Draws the wave over the field and plucks where a finger lands (not on the buttons of the tail). */
@Composable
fun Modifier.stringWave(state: StringWaveState, light: Boolean, onTap: () -> Unit): Modifier {
    LaunchedEffect(state.wake) { state.run() }
    val density = LocalDensity.current.density
    return this
        .drawWithContent {
            drawContent()
            drawIntoCanvas { state.draw(it.nativeCanvas, size.width / density, size.height / density, density, light) }
        }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                state.width = (size.width / density).toDouble()
                if (down.position.x < size.width - 110 * density) {
                    onTap()
                    state.pluck((down.position.x / density).toDouble(), -5.2, 7.0)
                }
            }
        }
}
