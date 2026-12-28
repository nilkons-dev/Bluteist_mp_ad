package com.blutheist.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** CoverGlow.tsx: the neutral haze at the top of the middle panel. The caller hides it on Artist and Settings. */
@Composable
fun CoverGlow(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(360.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        // radial-gradient(130% 100% at 50% 0%): a circle of radius = height, stretched sideways
        val centre = Offset(size.width / 2f, 0f)
        val sx = 1.3f * size.width / size.height
        scale(sx, 1f, centre) {
            drawRect(
                Brush.radialGradient(
                    0f to Color(236, 236, 240, 51), 0.42f to Color(220, 220, 226, 26), 0.78f to Color(200, 200, 208, 0),
                    center = centre, radius = size.height,
                ),
                topLeft = Offset(centre.x - size.width / 2f / sx, 0f),
                size = size.copy(width = size.width / sx),
            )
        }
        // mask-image
        drawRect(
            Brush.verticalGradient(0f to Color.Black, 0.3f to Color.Black.copy(alpha = 0.78f), 0.62f to Color.Black.copy(alpha = 0.36f), 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }
}
