package com.blutheist.music.ui.components

import android.util.Base64
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.blutheist.music.audio.LockArt
import com.blutheist.music.ui.cssGradientEnds
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Artwork as ArtworkUrl
import java.nio.ByteBuffer

/** Gives the file address of an extracted local cover (AndroidLocalArt.artUri); the app shell provides it. */
val LocalCoverUri = staticCompositionLocalOf<(String) -> String?> { { null } }

private val clefPath by lazy { PathParser().parsePathString(CLEF_PATH).toPath().apply { fillType = PathFillType.EvenOdd } }

/** What Coil should load for [src]: a data: URL as bytes, localart:// as its file, web addresses as they are. */
@Composable
private fun coverModel(src: String): Any? {
    val local = LocalCoverUri.current
    return remember(src, local) {
        if (src.startsWith("data:")) {
            runCatching { ByteBuffer.wrap(Base64.decode(src.substringAfter(','), Base64.DEFAULT)) }.getOrNull()
        } else {
            LockArt.address(src, false, local).ifEmpty { null }
        }
    }
}

/** A song or playlist without a picture: an ash treble clef, 64% of the box high, on a soft sleeve. */
@Composable
fun CoverPlaceholder(modifier: Modifier = Modifier, radius: Dp = 8.dp) {
    val dark = LocalAppearance.current.dark
    val top = if (dark) Color(0xFF2C2C31) else Color(0xFFFCFAF4)
    val bottom = if (dark) Color(0xFF1B1B1F) else Color(0xFFECE7DA)
    val ink = if (dark) Color(0xFF8E8E96) else Color(0xFF8B877D)
    val lift = if (dark) {
        Modifier
    } else {
        Modifier.cssShadow(Color(58, 44, 18).copy(alpha = 0.22f), 12.dp, 4.dp, radius, (-2).dp)
            .cssShadow(Color(58, 44, 18).copy(alpha = 0.14f), 2.dp, 1.dp, radius)
    }
    Canvas(
        modifier.then(lift).clip(RoundedCornerShape(radius)).drawBehind {
            val e = cssGradientEnds(160f, size.width, size.height)
            drawRect(Brush.linearGradient(listOf(top, bottom), Offset(e[0], e[1]), Offset(e[2], e[3])))
        },
    ) {
        val k = size.height * 0.64f / 250.5f
        translate((size.width - 96.5f * k) / 2f, (size.height - 250.5f * k) / 2f) {
            scale(k, k, Offset.Zero) { drawPath(clefPath, ink) }
        }
    }
}

/** The 180 ms fade a picture makes once it is fully decoded. */
@Composable
private fun fadeIn(ready: Boolean): Float {
    val spec = tween<Float>(if (LocalAppearance.current.reduceMotion) 0 else 180, easing = CubicBezierEasing(0f, 0f, 0.58f, 1f))
    val alpha by animateFloatAsState(if (ready) 1f else 0f, spec, label = "cover")
    return alpha
}

/**
 * `Artwork`: the sharpest rendition of [src], faded in when decoded, the placeholder when there is none or it fails.
 * [modifier] must give the size. No hairline: CSS never painted the inset shadow over an img, nor around the clef.
 */
@Composable
fun Artwork(src: String?, modifier: Modifier = Modifier, alt: String = "", radius: Dp = 8.dp, onFail: (() -> Unit)? = null) {
    if (src != null && src.startsWith(SLEEVE_PREFIX)) {
        Sleeve(src, modifier.clip(RoundedCornerShape(radius)))
        return
    }
    val shown = remember(src) { ArtworkUrl.upgrade(src) }
    val model = coverModel(shown)
    var failed by remember(model) { mutableStateOf(false) }
    var ready by remember(model) { mutableStateOf(false) }
    if (model == null || failed) {
        CoverPlaceholder(modifier, radius)
        return
    }
    val alpha = fadeIn(ready)
    AsyncImage(
        model = model,
        contentDescription = alt.ifEmpty { null },
        contentScale = ContentScale.Crop,
        onSuccess = { ready = true },
        onError = {
            failed = true
            onFail?.invoke()
        },
        modifier = modifier.graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(radius))
            .background(LocalColors.current.inkHi.copy(alpha = 0.04f)),
    )
}

/** `SmoothImg`: a bare picture that appears all at once; [fallbackSrc] is tried once if [src] fails. */
@Composable
fun SmoothImg(
    src: String,
    modifier: Modifier = Modifier,
    alt: String = "",
    fallbackSrc: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var useFallback by remember(src) { mutableStateOf(false) }
    val model = coverModel(if (useFallback && fallbackSrc != null) fallbackSrc else src)
    var ready by remember(model) { mutableStateOf(false) }
    val alpha = fadeIn(ready)
    Box(modifier.graphicsLayer { this.alpha = alpha }) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = contentScale,
            onSuccess = { ready = true },
            onError = { if (fallbackSrc != null && !useFallback && fallbackSrc != src) useFallback = true },
            modifier = Modifier.fillMaxSize().semantics { if (alt.isNotEmpty()) contentDescription = alt },
        )
    }
}
