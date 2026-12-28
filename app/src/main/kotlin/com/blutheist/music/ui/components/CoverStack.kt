package com.blutheist.music.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.blutheist.music.ui.StackMath
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private val ENTER = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)

/** CoverStack.tsx as the phone shows it (no hover, no back light). A long press opens the menu at [onMenu]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverStack(
    covers: List<String?>,
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    onMenu: (() -> Unit)? = null,
    lit: Boolean = false,
    warn: Boolean = false,
    fallback: String = "Music2",
    mosaic: List<String>? = null,
    /** the card touched last: the web app's sticky hover, which shows … and Play */
    active: Boolean = false,
    onTouch: () -> Unit = {},
    onPlay: (() -> Unit)? = null,
    onMenuAt: ((Float, Float) -> Unit)? = null,
    /** a sleeve drawn by the app, for a stack with no artwork (Spotify's Liked Songs) */
    sleeveArt: (@Composable () -> Unit)? = null,
) {
    val c = LocalColors.current
    val reduce = LocalAppearance.current.reduceMotion
    val t = animateFloatAsState(if (lit) 1f else 0f, tween(if (reduce) 0 else 460, easing = ENTER), label = "lit")
    val shown = remember(covers) { StackMath.sleeves(covers) }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.combinedClickable(null, null, onClickLabel = "Open $title", onLongClick = onMenu, onClick = { onTouch(); onOpen() })) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .then(if (lit) Modifier.border(2.dp, c.accent.copy(alpha = 0.6f), RoundedCornerShape(18.dp)) else Modifier),
        ) {
            val width = maxWidth
            val inset = width * 0.03f
            fun sleeve(i: Int) = Modifier.fillMaxSize().padding(inset).zIndex(3f - i)
                .graphicsLayer {
                    val p = StackMath.pose(i, t.value, mosaic != null)
                    rotationZ = p.deg
                    translationX = p.x * size.width
                    translationY = p.y * size.height
                    scaleX = p.scale
                    scaleY = p.scale
                }
                .cssShadow(Color.Black.copy(alpha = 0.4f), 14.dp, 6.dp, 12.dp, 0.dp)
                .clip(shape).background(c.panel).border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            when {
                sleeveArt != null -> Box(sleeve(0)) { sleeveArt() }
                mosaic != null -> Box(sleeve(0)) { PlaylistThumb(mosaic, width - inset * 2, 0.dp) }
                shown.isNotEmpty() -> shown.forEachIndexed { i, src -> key(src) { Box(sleeve(i)) { Artwork(src, Modifier.fillMaxSize(), radius = 0.dp) } } }
                else -> Box(sleeve(0), Alignment.Center) { LucideIcon(fallback, 32.dp, c.inkHi.copy(alpha = 0.25f)) }
            }
            if (onMenuAt != null && active) {
                val density = LocalDensity.current.density
                var at by remember { mutableStateOf(Offset.Zero) }
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = inset + 8.dp, end = inset + 8.dp).zIndex(5f).size(32.dp)
                        .onGloballyPositioned { at = it.boundsInWindow().center }
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                        .clickable(null, null, onClickLabel = "Options for $title") { onMenuAt(at.x / density, at.y / density) },
                    Alignment.Center,
                ) { LucideIcon("MoreHorizontal", 16.dp, Color.White) }
            }
            if (onPlay != null) {
                Box(Modifier.fillMaxSize().padding(inset).zIndex(4f)) {
                    PlayOverlay(active, onPlay, Modifier.align(Alignment.BottomEnd), "Play $title")
                }
            }
            if (warn) {
                Box(
                    Modifier.offset(inset - 12.dp, inset - 12.dp).zIndex(5f).size(32.dp).background(c.surface, CircleShape)
                        .padding(3.dp).background(Color(0xFFFBBF24), CircleShape),
                    Alignment.Center,
                ) { LucideIcon("AlertTriangle", 14.dp, Color.Black) }
            }
        }
        FitText(title, TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.inkHi), Modifier.padding(top = 4.dp).fillMaxWidth())
        Text(subtitle, Modifier.padding(top = 2.dp), color = if (warn) Color(0xE6FBBF24) else c.inkDim, fontSize = 13.sp)
    }
}
