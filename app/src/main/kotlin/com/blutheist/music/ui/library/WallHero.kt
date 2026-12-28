package com.blutheist.music.ui.library

import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.Easing
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format

private const val ROWS = 3
private const val PER_ROW = 9
private const val TEST_LOADS = 24

/**
 * components/CollectionHero.tsx on the phone: a wall of the collection's covers sliding slowly past each other and
 * sinking as the page scrolls ([scroll]: px the hero has moved up); [content] is the title block over its lower left.
 */
@Composable
internal fun WallHero(
    icon: String,
    kind: String,
    title: String,
    covers: List<String?>,
    scroll: () -> Float,
    facts: AnnotatedString,
    /** drawn in place of the icon's chip: a service's own mark */
    mark: (@Composable () -> Unit)? = null,
    /** .collection-light: a light of this colour rising from the lower left */
    glow: Color? = null,
    buttons: @Composable RowScope.() -> Unit,
) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    var bad by remember { mutableStateOf(emptySet<String>()) }
    // only covers that load fill the tiles: a failed one leaves the list, so no dark hole stays in the wall
    val tiles = remember(covers, bad) { CollectionPages.wallCovers(covers.filter { it == null || it !in bad }.take(TEST_LOADS * ROWS), ROWS * PER_ROW) }
    val ink = if (light) c.inkHi else Color.White
    Box(Modifier.fillMaxWidth().clipToBounds().background(c.surface)) {
        CoverWallRows(tiles, scroll, light, Modifier.matchParentSize()) { bad = bad + it }
        Box(
            Modifier.matchParentSize().drawBehind {
                val s = c.surface
                val stops = if (light) listOf(0f to 1f, 0.22f to 0.94f, 0.56f to 0.7f, 1f to 0.38f)
                else listOf(0f to 1f, 0.16f to 0.9f, 0.48f to 0.4f, 1f to 0.08f)
                drawRect(Brush.verticalGradient(*stops.map { (at, a) -> at to s.copy(alpha = a) }.toTypedArray(), startY = size.height, endY = 0f))
                if (!light) {
                    // radial-gradient(110% 95% at 0% 100%, black .55, transparent 62%)
                    val corner = Offset(0f, size.height)
                    val rx = size.width * 1.1f
                    val squash = size.height * 0.95f / rx
                    scale(1f, squash, corner) {
                        drawRect(
                            Brush.radialGradient(0f to Color.Black.copy(alpha = 0.55f), 0.62f to Color.Transparent, center = corner, radius = rx),
                            topLeft = Offset(0f, size.height - size.height / squash), size = size.copy(height = size.height / squash),
                        )
                    }
                }
            },
        )
        if (glow != null) Box(
            Modifier.matchParentSize().drawBehind {
                // radial-gradient(55% 80% at 10% 82%), screen blend, faded out over the bottom 120 dp
                val center = Offset(size.width * 0.1f, size.height * 0.82f)
                val rx = size.width * 0.55f
                val squash = size.height * 0.8f / rx
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { blendMode = BlendMode.Screen })
                    scale(1f, squash, center) {
                        drawRect(
                            Brush.radialGradient(0f to glow.copy(alpha = 0.34f), 0.72f to Color.Transparent, center = center, radius = rx),
                            topLeft = Offset(0f, center.y - center.y / squash), size = size.copy(height = size.height / squash),
                        )
                    }
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - 120.dp.toPx(), endY = size.height),
                        blendMode = BlendMode.DstIn,
                    )
                    canvas.restore()
                }
            },
        )
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 118.dp, bottom = 22.dp)) {
            Row(Modifier.riseIn(0), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mark != null) mark() else Box(Modifier.size(24.dp).background(if (light) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.14f), CircleShape), Alignment.Center) {
                    LucideIcon(icon, 14.dp, ink)
                }
                BasicText(kind, style = TextStyle(color = if (light) c.inkHi else Color.White.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            }
            val size = when (Format.titleStep(title)) { 0 -> 44.sp; 1 -> 36.sp; else -> 28.sp }
            BasicText(
                title, Modifier.padding(top = 8.dp).riseIn(60),
                style = TextStyle(color = ink, fontSize = size, lineHeight = size * 0.98f, fontWeight = FontWeight.ExtraBold, letterSpacing = size * -0.045f),
            )
            BasicText(
                facts, Modifier.padding(top = 12.dp).riseIn(120),
                style = TextStyle(color = if (light) c.inkHi else Color.White.copy(alpha = 0.75f), fontSize = 14.5.sp),
            )
            Row(Modifier.padding(top = 24.dp).riseIn(180), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = buttons)
        }
    }
}

/** `rise-in` 560 ms, 10 px up, after [delay] ms. */
@Composable
private fun Modifier.riseIn(delay: Int): Modifier {
    val still = LocalAppearance.current.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(560, delay, Easing.popIn)) }
    return graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * 10.dp.toPx()
    }
}

@Composable
private fun CoverWallRows(tiles: List<String>, scroll: () -> Float, light: Boolean, modifier: Modifier, onBad: (String) -> Unit) {
    val still = LocalAppearance.current.reduceMotion
    val enter = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(1200, easing = Easing.popIn)) }
    Box(
        // inset -80px -120px, centred, tilted 7 degrees
        modifier.layout { measurable, constraints ->
            val w = constraints.maxWidth + 240.dp.roundToPx()
            val h = constraints.maxHeight + 160.dp.roundToPx()
            val placeable = measurable.measure(Constraints.fixed(w, h))
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-120.dp.roundToPx(), -80.dp.roundToPx()) }
        }.graphicsLayer {
            rotationZ = -7f
            translationY = if (still) 0f else (scroll() / 420.dp.toPx()).coerceIn(0f, 1f) * 130.dp.toPx()
        }.drawWithContent {
            drawContent()
            // brightness .6 (light theme: 1), falling to .3 as it sinks
            val k = if (still) 0f else (scroll() / 420.dp.toPx()).coerceIn(0f, 1f)
            val shade = if (light) 0f else 0.4f + 0.3f * k
            drawRect(Color.Black.copy(alpha = shade))
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.graphicsLayer {
                alpha = enter.value
                val s = 1.08f - 0.08f * enter.value
                scaleX = s
                scaleY = s
            },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val turn = rememberInfiniteTransition(label = "wall")
            repeat(ROWS) { r ->
                val seconds = 150 + r * 25
                val drift = turn.animateFloat(
                    0f, 1f, infiniteRepeatable(tween(seconds * 1000, easing = LinearEasing), RepeatMode.Restart), label = "row$r",
                )
                Row(
                    Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer {
                        val at = if (still) 0f else drift.value
                        // odd rows run the other way
                        translationX = -(if (r % 2 == 1) 1f - at else at) * (PER_ROW * 150).dp.toPx()
                    },
                ) {
                    repeat(PER_ROW * 2) { i ->
                        val src = tiles.getOrNull(r * PER_ROW + i % PER_ROW)
                        Box(Modifier.padding(end = 14.dp).size(136.dp).background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))) {
                            if (src != null) Artwork(src, Modifier.fillMaxSize(), radius = 12.dp, onFail = { onBad(src) })
                        }
                    }
                }
            }
        }
    }
}

/** HERO_PLAY: the white pill (light theme: black with cream text). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HeroPlay(label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val fill = if (light) c.inkHi else Color.White
    val ink = if (light) c.onPrimary else Color.Black
    Row(
        Modifier.alpha(if (enabled) 1f else 0.4f).height(48.dp).background(fill, CircleShape)
            .semantics { contentDescription = label }
            .combinedClickable(null, null, enabled = enabled, onClick = onClick)
            .padding(start = 20.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LucideIcon("Play", 20.dp, ink, fill = ink)
        BasicText("Play", style = TextStyle(color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** HERO_ROUND. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HeroRound(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    Box(
        Modifier.alpha(if (enabled) 1f else 0.4f).size(44.dp)
            .background(Color.Black.copy(alpha = if (light) 0.08f else 0.45f), CircleShape)
            .border(1.dp, if (light) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.1f), CircleShape)
            .semantics { contentDescription = label }
            .combinedClickable(null, null, enabled = enabled, onClick = onClick),
        Alignment.Center,
    ) { LucideIcon(icon, 20.dp, if (light) c.inkHi else Color.White) }
}
