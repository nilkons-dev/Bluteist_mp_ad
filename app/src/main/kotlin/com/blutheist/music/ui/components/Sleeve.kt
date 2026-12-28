package com.blutheist.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/* lib/libraryCovers.ts: the sleeves of Liked Songs, Downloads and Local Music, drawn instead of an SVG data URL. */

const val SLEEVE_PREFIX = "sleeve:"
const val LIKED_COVER = "sleeve:liked"
const val DOWNLOADS_COVER = "sleeve:downloads"
const val LOCAL_COVER = "sleeve:local"

private const val HEART =
    "M12 20.4 4.6 13.1C2.5 11 2.2 7.7 4.1 5.6 6 3.5 9.3 3.4 11.4 5.4L12 6l.6-.6c2.1-2 5.4-1.9 7.3.2 1.9 2.1 1.6 5.4-.5 7.5Z"
private const val DOWN = "M12 3.8v10.4M7.4 9.8l4.6 4.6 4.6-4.6M4.8 19.6h14.4"
private const val FOLDER =
    "M3.2 7.4c0-1.4 1.1-2.5 2.5-2.5h3.7c.7 0 1.3.3 1.8.8l1.2 1.3h5.9c1.4 0 2.5 1.1 2.5 2.5v8.3c0 1.4-1.1 2.5-2.5 2.5H5.7c-1.4 0-2.5-1.1-2.5-2.5Z"
private const val FLAG = "M13.4 9.2h2.9c.4 0 .7.3.7.7v.9h-3.6Z"

@Composable
internal fun Sleeve(key: String, modifier: Modifier) {
    val stops = remember(key) {
        when (key) {
            LIKED_COVER -> listOf(Color(0xFF4310F5), Color(0xFF8D85E5), Color(0xFFB4F0D6))
            DOWNLOADS_COVER -> listOf(Color(0xFF1238E6), Color(0xFF3D8BF2), Color(0xFFCDE9FF))
            else -> listOf(Color(0xFFE2550B), Color(0xFFF59A2F), Color(0xFFFFEAB0))
        }
    }
    val path = remember(key) {
        PathParser().parsePathString(if (key == LIKED_COVER) HEART else if (key == DOWNLOADS_COVER) DOWN else FOLDER).toPath()
    }
    val flag = remember(key) { if (key == LOCAL_COVER) PathParser().parsePathString(FLAG).toPath() else null }
    Canvas(modifier) {
        drawRect(Brush.linearGradient(0f to stops[0], 0.52f to stops[1], 1f to stops[2], start = Offset.Zero, end = Offset(size.width, size.height)))
        drawRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0f)),
                center = Offset(size.width * 0.2f, size.height * 0.1f), radius = size.width * 0.8f,
            ),
        )
        val unit = size.width / 240f
        scale(unit, unit, Offset.Zero) {
            translate(69.6f, 69.6f) {
                scale(4.2f, 4.2f, Offset.Zero) {
                    when (key) {
                        LIKED_COVER -> {
                            drawPath(path, Color.White)
                            drawPath(path, Color.White, style = Stroke(1.4f, join = StrokeJoin.Round))
                        }
                        DOWNLOADS_COVER -> drawPath(path, Color.White, style = Stroke(2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        else -> {
                            drawPath(path, Color.White)
                            drawNote(stops[1])
                            flag?.let { drawPath(it, stops[1]) }
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawNote(ink: Color) {
    drawCircle(ink, 1.9f, Offset(11.6f, 15.2f))
    drawRoundRect(ink, Offset(12.7f, 9.2f), Size(1.5f, 6.2f), CornerRadius(0.7f))
}
