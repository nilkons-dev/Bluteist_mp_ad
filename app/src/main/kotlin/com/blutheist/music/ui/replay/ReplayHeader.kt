package com.blutheist.music.ui.replay

import android.graphics.Paint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.replay.ReplayPeriod
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.shell.FireMark
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.launch

private val SegEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** `.rp-head`: the flame tile, "Encore" with the period's name, and the period switch wrapped below (phone width). */
@Composable
fun ReplayHeader(label: String, periods: List<Pair<ReplayPeriod, String>>, period: ReplayPeriod, onPick: (ReplayPeriod) -> Unit) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    Column(Modifier.slideUpOnce().padding(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            val tile = RoundedCornerShape(22.dp)
            Box(
                Modifier.size(72.dp)
                    .cssShadow(Color.Black.copy(alpha = 0.35f), 34.dp, 14.dp, 22.dp)
                    .clip(tile)
                    .drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                0f to Color.White.copy(alpha = 0.14f), 0.7f to Color.White.copy(alpha = 0.03f),
                                center = Offset(size.width * 0.3f, size.height * 0.15f), radius = size.width * 0.9f,
                            ),
                        )
                    }
                    .border(1.dp, Color.White.copy(alpha = 0.14f), tile),
                contentAlignment = Alignment.Center,
            ) { FireMark(true, still, Modifier.size(34.dp, 42.dp)) }
            Column {
                BasicText(
                    "YOUR LISTENING, REPLAYED",
                    style = TextStyle(color = c.inkHi.copy(alpha = 0.5f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.22.em),
                )
                BasicText(
                    "Encore",
                    Modifier.padding(top = 4.dp),
                    style = TextStyle(
                        brush = Brush.verticalGradient(0.3f to c.inkHi, 1f to c.inkHi.copy(alpha = 0.62f)),
                        fontSize = 48.sp, lineHeight = 45.6.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04).em,
                    ),
                )
                BasicText(label, Modifier.padding(top = 8.dp), style = TextStyle(color = c.inkHi.copy(alpha = 0.62f), fontSize = 14.sp))
            }
        }
        PeriodSwitch(periods, period, onPick, still)
    }
}

/** `.rp-seg`: a white thumb that slides to the chosen period. */
@Composable
private fun PeriodSwitch(periods: List<Pair<ReplayPeriod, String>>, period: ReplayPeriod, onPick: (ReplayPeriod) -> Unit, still: Boolean) {
    val c = LocalColors.current
    // each tab's left edge and width, in px within the row
    val spots = remember { mutableStateMapOf<ReplayPeriod, Pair<Float, Float>>() }
    val x = remember { Animatable(0f) }
    val w = remember { Animatable(0f) }
    val spot = spots[period]
    LaunchedEffect(spot, still) {
        val (left, width) = spot ?: return@LaunchedEffect
        // the first placing doesn't slide in from nowhere
        if (still || w.value == 0f) {
            x.snapTo(left)
            w.snapTo(width)
        } else {
            launch { x.animateTo(left, tween(380, easing = SegEase)) }
            w.animateTo(width, tween(380, easing = SegEase))
        }
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.White.toArgb() } }
    Box(
        Modifier.horizontalScroll(rememberScrollState())
            .clip(CircleShape)
            .background(c.inkHi.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
            .padding(4.dp),
    ) {
        Row(
            Modifier.drawBehind {
                if (w.value > 0f) drawIntoCanvas {
                    paint.setShadowLayer(8.dp.toPx(), 0f, 6.dp.toPx(), Color.Black.copy(alpha = 0.3f).toArgb())
                    val r = size.height / 2f
                    it.nativeCanvas.drawRoundRect(x.value, 0f, x.value + w.value, size.height, r, r, paint)
                }
            },
        ) {
            periods.forEach { (key, name) ->
                val ink by animateColorAsState(if (key == period) Color.Black else c.inkDim, tween(if (still) 0 else 250), label = "seg")
                Box(
                    Modifier.height(34.dp)
                        .onPlaced { spots[key] = it.positionInParent().x to it.size.width.toFloat() }
                        .clickable(interactionSource = null, indication = null) { onPick(key) }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) { BasicText(name, style = TextStyle(color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1) }
            }
        }
    }
}
