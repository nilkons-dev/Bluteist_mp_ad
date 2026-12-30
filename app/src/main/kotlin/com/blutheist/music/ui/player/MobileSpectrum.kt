package com.blutheist.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.ui.theme.LocalColors
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/** The bar heights (0..1) and the reader's memory; [frame] only tells the canvas to redraw. */
private class Meter {
    val v = DoubleArray(PlayerMath.BARS) { PlayerMath.BAR_BASE }
    var live: FloatArray? = null
    var fetched = 0L
    var ref = 0.5
}

/** The levels are recomputed (Rust) at most this often, never once per frame. */
private const val FETCH_NS = 50_000_000L

/**
 * mobile/MobileSpectrum.tsx: 30 rounded bars. The levels come from the player's own PCM tap, so no microphone
 * permission is asked. The frame loop runs only while a song plays or bars are still falling.
 */
@Composable
fun MobileSpectrum(container: AppContainer, seeking: State<Boolean>, modifier: Modifier = Modifier) {
    val state = container.player.state.collectAsStateWithLifecycle()
    val playing by remember { derivedStateOf { state.value.playing } }
    val meter = remember { Meter() }
    var frame by remember { mutableLongStateOf(0L) }
    val path = remember { Path() }
    val ink = LocalColors.current.inkHi

    LaunchedEffect(playing) {
        var last = 0L
        while (true) {
            // A finger on the seek bar: hold the meter so the slider owns every frame.
            if (seeking.value) {
                snapshotFlow { seeking.value }.first { !it }
                last = 0L
            }
            var moving = false
            withFrameNanos { now ->
                val dt = minOf(0.05, if (last != 0L) (now - last) / 1e9 else 0.016)
                last = now
                if (playing && now - meter.fetched >= FETCH_NS) {
                    meter.fetched = now
                    meter.live = container.engine.spectrumLevels(PlayerMath.BARS)
                }
                val live = if (playing) meter.live else null
                if (live != null) {
                    var loudest = 0.0
                    for (x in live) loudest = maxOf(loudest, x / 100.0)
                    meter.ref = PlayerMath.liveRef(meter.ref, loudest)
                }
                for (i in 0 until PlayerMath.BARS) {
                    val level = when {
                        !playing -> PlayerMath.BAR_BASE
                        live != null -> PlayerMath.liveLevel(live.getOrElse(i) { 0f } / 100.0, meter.ref)
                        // no real levels (loading, stalled): flat, never made-up movement
                        else -> PlayerMath.BAR_BASE
                    }
                    val target = maxOf(PlayerMath.BAR_BASE, level)
                    val before = meter.v[i]
                    meter.v[i] = PlayerMath.barStep(before, target, dt)
                    if (abs(meter.v[i] - before) > 0.0005 || abs(meter.v[i] - target) > 0.003) moving = true
                }
                frame = now
            }
            if (!playing && !moving) break
        }
    }

    Canvas(modifier) {
        if (frame < 0L) return@Canvas // reading it redraws the canvas with each step; nothing recomposes
        val gap = 3.dp.toPx()
        val w = (size.width - gap * (PlayerMath.BARS - 1)) / PlayerMath.BARS
        val bottom = size.height
        path.reset()
        for (i in 0 until PlayerMath.BARS) {
            val h = maxOf(3.dp.toPx(), meter.v[i].toFloat() * (bottom - 6.dp.toPx()))
            val x = i * (w + gap)
            val corner = minOf(4.dp.toPx(), h)
            path.moveTo(x, bottom)
            path.lineTo(x, bottom - h + corner)
            path.quadraticTo(x, bottom - h, x + w / 2f, bottom - h)
            path.quadraticTo(x + w, bottom - h, x + w, bottom - h + corner)
            path.lineTo(x + w, bottom)
        }
        drawPath(path, ink)
    }
}
