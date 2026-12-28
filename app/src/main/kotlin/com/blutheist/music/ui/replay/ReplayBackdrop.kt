package com.blutheist.music.ui.replay

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.blutheist.music.AppContainer
import com.blutheist.music.replay.coverWash
import com.blutheist.music.util.runQuietly
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val COVER = 32
private const val BLUR = 5
private val Shade = Color(0xFF0C0C0E)

/** The blurred cover behind the record; null until it has been read. */
@Composable
internal fun replayWash(container: AppContainer, url: String?): ImageBitmap? {
    val wash by produceState<ImageBitmap?>(null, url) {
        value = null
        if (url.isNullOrEmpty()) return@produceState
        runQuietly {
            val pixels = container.artworkLoader.pixels(url, COVER) ?: return@runQuietly
            value = withContext(Dispatchers.Default) {
                val made = coverWash(pixels, COVER, BLUR)
                Bitmap.createBitmap(made.pixels, made.side, made.side, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
    }
    return wash
}

/** `rp-glow-in`: the glow fades in over a second. */
@Composable
internal fun washFade(wash: ImageBitmap?, still: Boolean): Animatable<Float, AnimationVector1D> {
    val fade = remember(wash) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(wash, still) { if (wash != null) fade.animateTo(1f, tween(if (still) 0 else 1000)) }
    return fade
}

/** The cover's glow: 170 % of the art box ([art] wide and high), centred on [centre]. */
internal fun DrawScope.drawWash(wash: ImageBitmap, centre: Offset, art: Size, alpha: Float) {
    // the bitmap carries the blur's soft margin around the picture
    val grow = 1.7f * wash.width / COVER
    val w = (art.width * grow).roundToInt()
    val h = (art.height * grow).roundToInt()
    drawImage(
        wash, dstOffset = IntOffset((centre.x - w / 2f).roundToInt(), (centre.y - h / 2f).roundToInt()),
        dstSize = IntSize(w, h), alpha = alpha, filterQuality = FilterQuality.Low,
    )
}

/** The fine grain of `.rp-hero::before`, one 140 px tile. */
internal fun grainBrush(): ShaderBrush {
    val side = 140
    val random = Random(7)
    val pixels = IntArray(side * side) { (random.nextInt(14) shl 24) or 0xFFFFFF }
    val tile = Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
    return ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
}

/** `.rp-hero::before`: the dark side for the words, then the grain. */
internal fun DrawScope.drawShade(grain: ShaderBrush) {
    drawRect(
        Brush.horizontalGradient(
            0f to Shade.copy(alpha = 0.88f), 0.42f to Shade.copy(alpha = 0.55f), 0.72f to Shade.copy(alpha = 0f),
            startX = 0f, endX = size.width,
        ),
    )
    val px = density
    scale(px, px, Offset.Zero) { drawRect(grain, size = Size(size.width / px, size.height / px)) }
}
