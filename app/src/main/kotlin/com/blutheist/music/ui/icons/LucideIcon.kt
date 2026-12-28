package com.blutheist.music.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/** Parsed once per icon name; only touched from composition (main thread). */
private val parsed = HashMap<String, List<Pair<Path, Boolean>>>()

private fun pathsOf(name: String): List<Pair<Path, Boolean>> = parsed.getOrPut(name) {
    LucideData.shapes[name].orEmpty().map { PathParser().parsePathString(it.d).toPath() to it.fill }
}

/**
 * A lucide icon drawn like lucide-react's SVG: 24×24 grid, round caps and joins, [strokeWidth] in grid units (scales
 * with [size]). [fill] is the SVG `fill` prop (e.g. a liked heart). An unknown name draws nothing.
 */
@Composable
fun LucideIcon(
    name: String,
    size: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Float = 2f,
    fill: Color? = null,
    contentDescription: String? = null,
) {
    val shapes = remember(name) { pathsOf(name) }
    val stroke = remember(strokeWidth) { Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    val labelled = if (contentDescription == null) modifier else modifier.semantics { this.contentDescription = contentDescription }
    Canvas(labelled.size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, k, Offset.Zero) {
            for ((path, filled) in shapes) {
                if (fill != null) drawPath(path, fill)
                if (filled) drawPath(path, color)
                // SVG draws no stroke at width 0; Compose would draw a hairline
                if (strokeWidth > 0f) drawPath(path, color, style = stroke)
            }
        }
    }
}
