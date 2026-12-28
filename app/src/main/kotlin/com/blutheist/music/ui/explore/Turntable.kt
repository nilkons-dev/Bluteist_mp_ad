package com.blutheist.music.ui.explore

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance

/** `.tt`: the category's colour, and a turntable whose record plays the mix. */
@Composable
internal fun Turntable(
    title: String, section: String?, tone: Color, cover: String?, count: Int, mixing: Boolean, spinning: Boolean,
    onPlay: () -> Unit, onShuffle: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val dark = Color(0xFF08080A)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(300.dp).clip(shape)
            .background(Brush.linearGradient(listOf(lerp(dark, tone, 0.46f), lerp(dark, tone, 0.10f))))
            // CSS draws an ellipse (90% x 120%); a circle of the width is close on this card
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        0f to tone.copy(alpha = 0.70f), 0.62f to tone.copy(alpha = 0f),
                        center = Offset.Zero, radius = size.width * 0.9f,
                    ),
                )
            }
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape),
    ) {
        // .tt-deck, fitted to the phone: the web's 400 px deck puts its label under the title and buttons,
        // so it is drawn at 0.65 and 45 px past the right edge
        Box(
            Modifier.fillMaxSize().wrapContentSize(Alignment.CenterEnd, unbounded = true).offset(x = 45.dp).size(400.dp)
                .graphicsLayer { scaleX = 0.65f; scaleY = 0.65f; transformOrigin = TransformOrigin(1f, 0.5f) },
        ) {
            DeckRecord(tone, cover, spinning)
            Arm(spinning)
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 32.dp).widthIn(max = maxWidth * 0.52f)) {
            if (section != null) {
                BasicText(section, style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            }
            BasicText(
                title, Modifier.padding(top = 4.dp, bottom = 6.dp),
                style = TextStyle(color = Color.White, fontSize = 60.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 60.sp, letterSpacing = (-0.04).em),
            )
            BasicText(
                if (count > 0) "A Blutheist mix from its top playlists · $count songs" else if (mixing) "Mixing its top playlists…" else "",
                Modifier.heightIn(min = 20.dp).padding(bottom = 16.dp),
                style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp),
            )
            if (count > 0) {
                // the buttons may run past the text column, as a flex row does
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn("Play mix", onPlay, variant = BtnVariant.WHITE, icon = "Play")
                    Btn("Shuffle", onShuffle, variant = BtnVariant.GLASS, icon = "Shuffle")
                }
            }
        }
    }
}

@Composable
private fun BoxScope.DeckRecord(tone: Color, cover: String?, spinning: Boolean) {
    val still = LocalAppearance.current.reduceMotion
    var angle by remember { mutableFloatStateOf(0f) }
    // tt-spin: one turn in 7 s; paused, the record keeps its angle
    LaunchedEffect(spinning, still) {
        if (!spinning || still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            angle = (angle + (now - last) / 1e9f * (360f / 7f)) % 360f
            last = now
        }
    }
    Box(
        Modifier.matchParentSize().graphicsLayer { rotationZ = angle }.cssShadow(Color.Black.copy(alpha = 0.6f), 60.dp, 30.dp, 200.dp),
        Alignment.Center,
    ) {
        val groove = lerp(Color(0xFF0E0E10), tone, 0.10f)
        val ridge = lerp(Color(0xFF19191C), tone, 0.20f)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(groove, r)
            val step = 1.6.dp.toPx()
            var at = step * 1.5f
            while (at + step / 2f <= r) {
                drawCircle(ridge, at, style = Stroke(step))
                at += step * 2f
            }
            rotate(110f) {
                drawCircle(
                    Brush.sweepGradient(
                        0f to Color.White.copy(alpha = 0.16f), 0.14f to Color.White.copy(alpha = 0f),
                        0.48f to Color.White.copy(alpha = 0f), 0.62f to Color.White.copy(alpha = 0.10f),
                        0.80f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f),
                    ),
                    r,
                )
            }
            val ring = 12.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.25f), r - ring / 2f, style = Stroke(ring))
            drawCircle(Color.White.copy(alpha = 0.08f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
        }
        if (cover != null) {
            // .tt-label: inset 33 %, a 3 px ring and the spindle hole
            Box(Modifier.size(142.dp).border(3.dp, Color.Black.copy(alpha = 0.4f), CircleShape), Alignment.Center) {
                Artwork(cover, Modifier.size(136.dp).clip(CircleShape), radius = 68.dp)
                Box(Modifier.size(11.dp).background(Color(0xFF050505), CircleShape))
            }
        }
    }
}

/** The tonearm rests off the record, and swings onto it while the mix plays. */
@Composable
private fun BoxScope.Arm(spinning: Boolean) {
    val still = LocalAppearance.current.reduceMotion
    val tilt by animateFloatAsState(
        if (spinning) 6f else -18f, tween(if (still) 0 else 900, easing = CubicBezierEasing(0.3f, 0.7f, 0.2f, 1f)), label = "arm",
    )
    Box(
        Modifier.align(Alignment.TopEnd).offset(x = (-70).dp, y = (-6).dp).size(30.dp, 230.dp)
            .graphicsLayer { rotationZ = tilt; transformOrigin = TransformOrigin(0.5f, 15f / 230f) },
    ) {
        Box(
            Modifier.offset(13.dp, 15.dp).size(4.dp, 190.dp).cssShadow(Color.Black.copy(alpha = 0.4f), 8.dp, 4.dp, 2.dp)
                .background(Brush.horizontalGradient(listOf(Color(0xFFD8D8DC), Color(0xFF8E8E94))), RoundedCornerShape(2.dp)),
        )
        Box(
            Modifier.offset(7.dp, 198.dp).size(16.dp, 30.dp).graphicsLayer { rotationZ = -18f }
                .cssShadow(Color.Black.copy(alpha = 0.45f), 12.dp, 6.dp, 4.dp)
                .background(Brush.verticalGradient(listOf(Color(0xFFE9E9EC), Color(0xFF9A9AA0))), RoundedCornerShape(4.dp)),
        )
        Box(
            Modifier.size(30.dp).cssShadow(Color.Black.copy(alpha = 0.5f), 14.dp, 6.dp, 15.dp)
                .drawBehind {
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color(0xFFF2F2F2), 0.6f to Color(0xFF8D8D92), 1f to Color(0xFF4B4B50),
                            center = Offset(size.width * 0.35f, size.height * 0.35f), radius = size.width * 0.92f,
                        ),
                    )
                },
        )
    }
}
