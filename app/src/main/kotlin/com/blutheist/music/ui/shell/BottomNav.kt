package com.blutheist.music.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import kotlin.math.roundToInt

private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val Grow = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val Draw = CubicBezierEasing(0.45f, 0f, 0.2f, 1f)

private const val DRAW_MS = 750f
private val DELAYS = floatArrayOf(0f, 120f, 240f, 320f)
private const val CLOCK_END = 1070f

/** One icon of the bar: the SVG path data of the design, in a 24 x 24 box. */
private class NavIcon(val label: String, vararg data: String) {
    val paths: List<Path> = data.map { PathParser().parsePathString(it).toPath() }
}

private val ICONS = listOf(
    NavIcon("Home", "M4 10l8-7 8 7v10a1 1 0 01-1 1h-4v-6H9v6H5a1 1 0 01-1-1z"),
    NavIcon("Local", "M3 13l3-8h12l3 8v5a1 1 0 01-1 1H4a1 1 0 01-1-1z", "M3 13h18", "M7 16h.01", "M11 16h.01"),
    NavIcon("Search", "M11 4a7 7 0 100 14 7 7 0 000-14z", "M16 16l5 5"),
    NavIcon("Library", "M4 4v16", "M9 4v16", "M14 5l6 15"),
    NavIcon("Menu", "M4 6h16", "M4 12h16", "M4 18h16"),
)

/** A tap whose icon is being drawn; a new one for every tap, so it starts hidden on its first frame. */
private class Stroking(val index: Int) {
    val clock: Animatable<Float, AnimationVector1D> = Animatable(0f)
}

/** The capsule bar: 72 dp, the selected tab grows into a pill and its icon is drawn. */
@Composable
fun BottomNav(
    tab: Tab,
    drawerOpen: Boolean,
    lyricsCenter: Boolean,
    onSettings: Boolean,
    onTab: (Tab) -> Unit,
    onMenu: () -> Unit,
) {
    val dark = LocalAppearance.current.dark
    val still = LocalAppearance.current.reduceMotion
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    fun on(t: Tab) = !drawerOpen && !lyricsCenter && tab == t && !onSettings
    val active = listOf(on(Tab.HOME), on(Tab.LOCAL), on(Tab.SEARCH), on(Tab.LIBRARY), drawerOpen)
    var stroking by remember { mutableStateOf<Stroking?>(null) }
    LaunchedEffect(stroking) {
        stroking?.clock?.animateTo(CLOCK_END, tween(CLOCK_END.toInt(), easing = LinearEasing))
    }
    val grow = active.map { animateFloatAsState(if (it) 2f else 1f, tween(if (still) 0 else 450, easing = Grow), label = "nav-grow") }

    val shape = RoundedCornerShape(22.dp)
    val skin = if (dark) {
        Modifier.background(Color.Black, shape)
    } else {
        Modifier.cssShadow(Color(58, 44, 18, 64), 22.dp, 8.dp, 22.dp, (-12).dp)
            .background(Color(0xFFFFFDF8), shape)
            .border(1.dp, Color(58, 44, 18, 23), shape)
    }
    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp + bottom), Alignment.Center) {
        Layout(
            content = {
                ICONS.forEachIndexed { i, icon ->
                    NavButton(icon, active[i], dark, still, stroking?.takeIf { it.index == i }) {
                        if (!still) stroking = Stroking(i)
                        if (i == ICONS.lastIndex) onMenu() else onTab(Tab.values()[i])
                    }
                }
            },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(72.dp).then(skin)
                .padding(horizontal = if (dark) 6.dp else 7.dp),
        ) { measurables, constraints ->
            // CSS flex: a 2 dp margin on both sides, the free width shared by grow. Read here, so a frame only re-measures.
            val margin = 2.dp.toPx()
            val free = (constraints.maxWidth - margin * 2f * measurables.size).coerceAtLeast(0f)
            val total = grow.sumOf { it.value.toDouble() }.toFloat()
            var x = 0f
            val placed = measurables.mapIndexed { i, m ->
                val width = free * grow[i].value / total
                x += margin
                val left = x.roundToInt()
                val right = (x + width).roundToInt()
                x += width + margin
                left to m.measure(Constraints.fixed(right - left, constraints.maxHeight))
            }
            layout(constraints.maxWidth, constraints.maxHeight) { placed.forEach { (left, item) -> item.place(left, 0) } }
        }
    }
}

@Composable
private fun NavButton(icon: NavIcon, active: Boolean, dark: Boolean, still: Boolean, stroking: Stroking?, onTap: () -> Unit) {
    val pill = if (dark) Color.White else Color(0xFF111113)
    val spec = tween<Color>(if (still) 0 else 300, easing = CssEase)
    val fill = animateColorAsState(if (active) pill else pill.copy(alpha = 0f), spec, label = "nav-fill")
    val ink = animateColorAsState(
        when {
            active -> if (dark) Color.Black else Color(0xFFFAF7F0)
            else -> if (dark) Color(0xFF8B8B92) else Color.Black.copy(alpha = 0.5f)
        },
        spec, label = "nav-ink",
    )
    val tap by rememberUpdatedState(onTap)
    val measure = remember { PathMeasure() }
    val part = remember { Path() }
    Box(
        Modifier.fillMaxSize()
            // switches the moment the finger lands, without waiting for it to lift
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume(); tap() } }
            .semantics {
                contentDescription = icon.label
                role = Role.Tab
                selected = active
                onClick { tap(); true }
            }
            .drawBehind {
                val h = 46.dp.toPx()
                drawRoundRect(fill.value, Offset(0f, (size.height - h) / 2f), Size(size.width, h), CornerRadius(30.dp.toPx()))
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(23.dp)) {
            val color = ink.value
            val ms = stroking?.clock?.value
            val stroke = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            scale(size.width / 24f, Offset.Zero) {
                icon.paths.forEachIndexed { i, path ->
                    val t = if (ms == null) 1f else ((ms - DELAYS[i]) / DRAW_MS).coerceIn(0f, 1f)
                    if (t >= 1f) {
                        drawPath(path, color, style = stroke)
                    } else if (t > 0f) {
                        val shown = (1.01f * Draw.transform(t) - 0.01f).coerceIn(0f, 1f)
                        if (shown > 0f) {
                            val alpha = if (t < 0.08f) Draw.transform(t / 0.08f) else 1f
                            part.reset()
                            measure.setPath(path, false)
                            measure.getSegment(0f, measure.length * shown, part, true)
                            drawPath(part, color, alpha = color.alpha * alpha, style = stroke)
                        }
                    }
                }
            }
        }
    }
}
