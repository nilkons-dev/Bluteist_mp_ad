package com.blutheist.music.ui.components

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.MiniMath
import com.blutheist.music.ui.theme.LocalAppearance

private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * components/FitText.tsx, one line, `auto` mode: text that doesn't fit fades at the edge and slides there and back.
 * The original's `hover` mode and tooltip are pointer features and are not drawn here.
 */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, full: String = text) {
    var over by remember(text, style) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val systemStill = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val still = LocalAppearance.current.reduceMotion || systemStill
    val density = context.resources.displayMetrics.density
    val shift = MiniMath.fitShift(over / density)
    // the clock only runs for a line that actually slides
    val clock = if (shift > 0 && !still) slideClock(shift) else null

    Box(
        modifier
            .clearAndSetSemantics { contentDescription = full }
            .graphicsLayer { compositingStrategy = if (shift > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                drawContent()
                if (shift == 0) return@drawWithContent
                val right = 24.dp.toPx()
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - right, size.width),
                    topLeft = Offset(size.width - right, 0f), size = Size(right, size.height), blendMode = BlendMode.DstIn,
                )
                val fade = clock?.let { fadeAt(it.value, MiniMath.fitSlide(shift)) * 14.dp.toPx() } ?: 0f
                if (fade > 0.5f) {
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, fade),
                        size = Size(fade, size.height), blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        BasicText(
            text,
            Modifier
                .layout { measurable, constraints ->
                    val line = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                    val width = minOf(line.width, constraints.maxWidth)
                    over = line.width - width
                    layout(width, line.height) {
                        line.placeWithLayer(0, 0) {
                            translationX = -(clock?.let { slideAt(it.value, MiniMath.fitSlide(shift)) } ?: 0f) * shift.dp.toPx()
                        }
                    }
                },
            style = style, maxLines = 1, softWrap = false,
        )
    }
}

/**
 * components/FitText.tsx with `lines={2}`: two balanced lines, and words that still don't fit fade out at the end
 * of the second line instead of ending in "…".
 */
@Composable
fun FitLines(text: String, style: TextStyle, modifier: Modifier = Modifier, full: String = text) {
    var over by remember(text, style) { mutableStateOf(false) }
    var secondTop by remember(text, style) { mutableFloatStateOf(0f) }
    BasicText(
        text,
        modifier
            .clearAndSetSemantics { contentDescription = full }
            .graphicsLayer { compositingStrategy = if (over) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                drawContent()
                if (!over) return@drawWithContent
                val fade = minOf(style.fontSize.toPx() * 3f, size.width)
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - fade, size.width),
                    topLeft = Offset(size.width - fade, secondTop), size = Size(fade, size.height - secondTop),
                    blendMode = BlendMode.DstIn,
                )
            },
        style = style.copy(lineBreak = LineBreak.Heading),
        maxLines = 2,
        overflow = TextOverflow.Clip,
        onTextLayout = { layout ->
            over = layout.hasVisualOverflow
            secondTop = if (layout.lineCount > 1) layout.getLineTop(1) else 0f
        },
    )
}

private const val REST = 2.4f

/** seconds into one rest, slide, rest, slide-back cycle */
@Composable
private fun slideClock(shift: Int): State<Float> {
    val total = 2 * (REST + MiniMath.fitSlide(shift))
    return rememberInfiniteTransition(label = "fit").animateFloat(
        0f, total, infiniteRepeatable(tween((total * 1000).toInt(), easing = LinearEasing), RepeatMode.Restart), label = "fit-t",
    )
}

/** 0 = start of the line in view, 1 = slid to the end */
private fun slideAt(t: Float, slide: Float): Float = when {
    t < REST -> 0f
    t < REST + slide -> EaseInOut.transform(((t - REST) / slide).coerceIn(0f, 1f))
    t < 2 * REST + slide -> 1f
    else -> 1f - EaseInOut.transform(((t - 2 * REST - slide) / slide).coerceIn(0f, 1f))
}

/** the near edge's fade (0..1 of 14 px): only while the start of the line is out of view */
private fun fadeAt(t: Float, slide: Float): Float {
    val back = 2 * REST + 2 * slide - 0.4f
    val total = 2 * (REST + slide)
    return when {
        t < REST -> 0f
        t < REST + 0.4f -> (t - REST) / 0.4f
        t < back -> 1f
        else -> ((total - t) / (total - back)).coerceIn(0f, 1f)
    }
}
