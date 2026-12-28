package com.blutheist.music.ui.explore

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blutheist.music.AppContainer
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.cssShadow

/** lib/exploreCovers.ts `useCovers`: the saved covers for [key], asked for once the card is on screen. */
@Composable
internal fun moodCovers(container: AppContainer, key: String, browseId: String, params: String): List<String> {
    val store = container.exploreCovers
    val state by store.state.collectAsState()
    val ready by store.ready.collectAsState()
    val entry = state.byKey[key]
    LaunchedEffect(key, ready, entry) {
        store.request(key) { container.music.getMoodCovers(browseId, params) }
    }
    return entry?.covers.orEmpty()
}

/** `xc-in`: fades in from translate(10%, 8%). [seen] keeps a card from replaying it when a lazy row comes back. */
@Composable
internal fun Modifier.coverEnter(key: String, seen: MutableSet<String>): Modifier {
    val still = LocalAppearance.current.reduceMotion
    val t = remember(key) { Animatable(if (still || key in seen) 1f else 0f) }
    LaunchedEffect(key) {
        seen.add(key)
        t.animateTo(1f, tween(550, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
    }
    return graphicsLayer {
        alpha = t.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
        translationX = size.width * 0.10f * (1f - t.value)
        translationY = size.height * 0.08f * (1f - t.value)
    }
}

/** `.xc-art`: the first cover as a record sleeve, its record sliding out with the second cover on its label. */
@Composable
internal fun SleeveArt(covers: List<String>, tone: Color, size: Dp, modifier: Modifier, onFail: () -> Unit) {
    Box(modifier.requiredSize(size)) {
        val disc = size * 0.9f
        // .xc-disc: inset 5%, then translateX(-48%) of its own width
        Box(
            Modifier.offset(x = size * 0.05f - disc * 0.48f, y = size * 0.05f).size(disc)
                .cssShadow(Color.Black.copy(alpha = 0.55f), 26.dp, 10.dp, disc / 2),
            Alignment.Center,
        ) {
            val dark = lerp(Color(0xFF0E0E10), tone, 0.10f)
            val light = lerp(Color(0xFF19191C), tone, 0.22f)
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                drawCircle(dark, r)
                val step = 1.4.dp.toPx()
                var at = step * 1.5f
                while (at + step / 2f <= r) {
                    drawCircle(light, at, style = Stroke(step))
                    at += step * 2f
                }
                // conic-gradient(from 200deg): CSS starts at the top, Compose at three o'clock
                rotate(110f) {
                    drawCircle(
                        Brush.sweepGradient(
                            0f to Color.White.copy(alpha = 0.16f), 0.16f to Color.White.copy(alpha = 0f),
                            0.48f to Color.White.copy(alpha = 0f), 0.64f to Color.White.copy(alpha = 0.10f),
                            0.82f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f),
                        ),
                        r,
                    )
                }
                val ring = 6.dp.toPx()
                drawCircle(Color.Black.copy(alpha = 0.25f), r - ring / 2f, style = Stroke(ring))
                drawCircle(Color.White.copy(alpha = 0.09f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
            // .xc-label: inset 32% of the disc, a 2px ring outside it and the spindle hole
            val label = disc * 0.36f
            Box(Modifier.size(label + 4.dp).border(2.dp, Color.Black.copy(alpha = 0.45f), CircleShape), Alignment.Center) {
                Artwork(covers.getOrElse(1) { covers[0] }, Modifier.size(label).clip(CircleShape), radius = label / 2, onFail = onFail)
                Box(Modifier.size(label * 0.09f).background(Color(0xFF050505), CircleShape))
            }
        }
        val shape = RoundedCornerShape(7.dp)
        Box(
            Modifier.fillMaxSize().graphicsLayer { rotationZ = 7f }
                .cssShadow(Color.Black.copy(alpha = 0.55f), 30.dp, 14.dp, 7.dp),
        ) {
            Artwork(covers[0], Modifier.fillMaxSize(), radius = 7.dp, onFail = onFail)
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), shape))
        }
    }
}

/** `.xc-fan`: up to three covers fanned out to the left, at their resting tilt. */
@Composable
internal fun CoverFan(covers: List<String>, modifier: Modifier, onFail: () -> Unit) {
    val shows = covers.take(3)
    Box(modifier.size(136.dp)) {
        shows.forEachIndexed { i, url ->
            val slot = i + 3 - shows.size
            val dx = floatArrayOf(-0.78f, -0.40f, 0f)[slot]
            val tilt = floatArrayOf(-12f, -4f, 5f)[slot]
            val scale = floatArrayOf(0.84f, 0.92f, 1f)[slot]
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { translationX = size.width * dx; rotationZ = tilt; scaleX = scale; scaleY = scale }
                    .cssShadow(Color.Black.copy(alpha = 0.5f), 26.dp, 12.dp, 10.dp),
            ) {
                Artwork(url, Modifier.fillMaxSize(), radius = 10.dp, onFail = onFail)
                Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp)))
            }
        }
    }
}
