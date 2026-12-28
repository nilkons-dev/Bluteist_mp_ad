package com.blutheist.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.cssShadow

/** `.rw-art`: a square sleeve with its record peeking out to the right. [modifier] gives the sleeve's size. */
@Composable
fun RecordArt(thumb: String?, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val side = maxWidth
        val disc = side * 0.94f
        // .rw-disc: inset 3%, then translateX(22%) of its own width
        Box(
            Modifier.offset(x = side * 0.03f + disc * 0.22f, y = side * 0.03f).size(disc)
                .cssShadow(Color.Black.copy(alpha = 0.5f), 22.dp, 10.dp, disc / 2),
            Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(Color(0xFF101012), r)
                val step = 1.3.dp.toPx()
                var ring = step * 1.5f
                while (ring + step / 2f <= r) {
                    drawCircle(Color(0xFF1B1B1E), ring, style = Stroke(step))
                    ring += step * 2f
                }
                rotate(110f) {
                    drawCircle(
                        Brush.sweepGradient(
                            0f to Color.White.copy(alpha = 0.14f), 0.15f to Color.White.copy(alpha = 0f),
                            0.50f to Color.White.copy(alpha = 0f), 0.66f to Color.White.copy(alpha = 0.08f),
                            0.84f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f),
                        ),
                        r,
                    )
                }
                drawCircle(Color.White.copy(alpha = 0.07f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
            Artwork(thumb, Modifier.size(disc * 0.32f).clip(CircleShape), radius = disc * 0.16f)
        }
        Box(Modifier.fillMaxSize().cssShadow(Color.Black.copy(alpha = 0.55f), 26.dp, 12.dp, 5.dp)) {
            Artwork(thumb, Modifier.fillMaxSize(), radius = 5.dp)
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(5.dp)))
        }
    }
}
