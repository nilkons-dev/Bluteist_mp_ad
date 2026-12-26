package com.blutheist.music.ui

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

/** One CSS `box-shadow: 0 dy blur spread color` on a rounded box. Needs API 28 to show under hardware drawing. */
fun Modifier.cssShadow(color: Color, blur: Dp, dy: Dp, radius: Dp, spread: Dp = 0.dp): Modifier = drawBehind {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = android.graphics.Color.TRANSPARENT
    paint.setShadowLayer(blur.toPx() / 2f, 0f, dy.toPx(), color.toArgb())
    val s = spread.toPx()
    val r = minOf(radius.toPx(), size.minDimension / 2f)
    drawIntoCanvas { it.nativeCanvas.drawRoundRect(-s, -s, size.width + s, size.height + s, r, r, paint) }
}

private val LightShadow = Color(58, 44, 18)

/**
 * The `.glass` recipe with its light-theme, "liquid glass off" and "reduce blur" variants.
 * No backdrop blur yet (see HANDOFF): the dark fill is the 40% tint the web app lays over its blur.
 */
@Composable
fun Modifier.glass(radius: Dp): Modifier {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val shape = RoundedCornerShape(radius)
    val tint = c.tint
    val line = tint.copy(alpha = 0.10f)
    return when {
        !look.dark -> cssShadow(LightShadow.copy(alpha = 0.16f), 20.dp, 8.dp, radius, (-4).dp)
            .cssShadow(LightShadow.copy(alpha = 0.10f), 4.dp, 2.dp, radius)
            .background(Color(255, 253, 248).copy(alpha = 0.8f), shape)
            .border(1.dp, LightShadow.copy(alpha = 0.10f), shape)
        !look.liquidGlass -> background(c.panel, shape).border(0.5.dp, line, shape)
        else -> {
            val solid = look.reduceBlur
            cssShadow(Color.Black.copy(alpha = 0.10f), 24.dp, 4.dp, radius)
                .drawBehind {
                    val corner = androidx.compose.ui.geometry.CornerRadius(minOf(radius.toPx(), size.minDimension / 2f))
                    if (solid) {
                        drawRoundRect(Color(0xFF121212), cornerRadius = corner)
                    } else {
                        drawRoundRect(Color(18, 18, 18).copy(alpha = 0.40f), cornerRadius = corner)
                        val e = cssGradientEnds(165f, size.width, size.height)
                        drawRoundRect(
                            Brush.linearGradient(
                                0f to tint.copy(alpha = 0.045f), 0.55f to tint.copy(alpha = 0.015f),
                                start = Offset(e[0], e[1]), end = Offset(e[2], e[3]),
                            ),
                            cornerRadius = corner,
                        )
                    }
                }
                // the inset top highlight, then the hairline
                .border(0.5.dp, Brush.verticalGradient(0f to tint.copy(alpha = 0.5f), 0.12f to line), shape)
        }
    }
}

/**
 * The `.glass-strong` recipe (dialogs) with its light-theme, "liquid glass off" and "reduce blur" variants.
 * Order of precedence as in the CSS: light beats noglass, noglass beats reduce-blur. No backdrop blur (see HANDOFF).
 */
@Composable
fun Modifier.glassStrong(radius: Dp): Modifier {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val shape = RoundedCornerShape(radius)
    val tint = c.tint
    val line = tint.copy(alpha = 0.10f)
    val drop = Color.Black.copy(alpha = 0.75f)
    return when {
        !look.dark -> cssShadow(LightShadow.copy(alpha = 0.30f), 44.dp, 18.dp, radius, (-10).dp)
            .cssShadow(LightShadow.copy(alpha = 0.10f), 8.dp, 4.dp, radius)
            .background(Color(255, 253, 248).copy(alpha = 0.98f), shape)
            .border(1.dp, LightShadow.copy(alpha = 0.10f), shape)
        !look.liquidGlass -> cssShadow(Color.Black.copy(alpha = 0.18f), 24.dp, 4.dp, radius)
            .background(c.panel, shape)
            .border(0.5.dp, tint.copy(alpha = c.hairlineAlpha), shape)
        else -> {
            val solid = look.reduceBlur
            cssShadow(drop, 64.dp, 24.dp, radius, (-16).dp)
                .drawBehind {
                    val corner = androidx.compose.ui.geometry.CornerRadius(minOf(radius.toPx(), size.minDimension / 2f))
                    if (solid) {
                        drawRoundRect(Color(0xFF121212), cornerRadius = corner)
                    } else {
                        drawRoundRect(Color(17, 17, 19).copy(alpha = 0.98f), cornerRadius = corner)
                        val e = cssGradientEnds(165f, size.width, size.height)
                        drawRoundRect(
                            Brush.linearGradient(
                                0f to tint.copy(alpha = 0.045f), 0.55f to tint.copy(alpha = 0.015f),
                                start = Offset(e[0], e[1]), end = Offset(e[2], e[3]),
                            ),
                            cornerRadius = corner,
                        )
                    }
                }
                // the inset top highlight, then the hairline
                .border(0.5.dp, Brush.verticalGradient(0f to tint.copy(alpha = 0.32f), 0.12f to line), shape)
        }
    }
}
