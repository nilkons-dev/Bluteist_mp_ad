package com.blutheist.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.UiStore
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.Easing
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.ui.theme.Motion

/** animate-slide-up, once per item: a lazy list scrolling it back into view does not replay it. */
@Composable
fun Modifier.slideUpOnce(delayMs: Int = 0): Modifier {
    val still = LocalAppearance.current.reduceMotion
    var done by rememberSaveable { mutableStateOf(false) }
    val shown = remember { Animatable(if (still || done) 1f else 0f) }
    LaunchedEffect(Unit) {
        done = true
        shown.animateTo(1f, tween(if (still) 0 else Motion.SLIDE_UP, if (still) 0 else delayMs, Easing.popIn))
    }
    return graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * 12.dp.toPx()
    }
}

/** A titled section; slides up 12 dp as it appears (animate-slide-up). */
@Composable
fun Shelf(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val c = LocalColors.current
    Column(modifier.fillMaxWidth().slideUpOnce()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    title,
                    style = TextStyle(color = c.inkHi, fontSize = 21.sp, lineHeight = 26.25.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em),
                )
                if (subtitle != null) {
                    BasicText(subtitle, Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkFaint, fontSize = 13.sp, lineHeight = 19.5.sp))
                }
            }
            action?.invoke()
        }
        content()
    }
}

/** Lets a row reach [gutter] past both sides of its parent (the CSS negative margin). */
private fun Modifier.bleed(gutter: Dp): Modifier = layout { measurable, constraints ->
    val g = gutter.roundToPx()
    val wide = constraints.maxWidth + 2 * g
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-g, 0) }
}

/**
 * The phone's card row: 6 dp apart, edge to edge with a 14 dp inset, no scrollbar. The desktop arrows only showed
 * on hover and are not drawn.
 */
@Composable
fun ShelfScroller(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyRow(
        modifier.fillMaxWidth().bleed(14.dp),
        state = rememberLazyListState(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

private val CornerInk = Color(0xFF141416)

/** The cream round button of the phone's cover corners (⋯ and play). */
@Composable
private fun CornerButton(label: String, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier.graphicsLayer {
            val s = if (pressed) 0.94f else 1f
            scaleX = s
            scaleY = s
        }
            .size(32.dp)
            .cssShadow(Color.Black.copy(alpha = 0.38f), 10.dp, 3.dp, 16.dp)
            .background(if (pressed) Color.White else Color.White.copy(alpha = 0.94f), CircleShape)
            .border(1.dp, Color.Black.copy(alpha = 0.10f), CircleShape)
            .clip(CircleShape)
            .clickable(source, indication = null, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The ⋯ in a cover's top corner: put it in the cover's Box with `Alignment.TopEnd`. */
@Composable
fun CardMore(ui: UiStore, items: () -> List<MenuItem>, modifier: Modifier = Modifier, label: String = "More options") {
    val density = LocalDensity.current.density
    var anchor by remember { mutableStateOf(Pair(0f, 0f)) }
    CornerButton(
        label,
        // CSS px = dp: the menu opens at the button's left bottom corner
        { ui.openContextMenu(anchor.first, anchor.second, items()) },
        modifier.padding(top = 6.dp, end = 6.dp).onGloballyPositioned {
            val r = it.boundsInWindow()
            anchor = Pair(r.left / density, r.bottom / density)
        },
    ) {
        LucideIcon("MoreHorizontal", 18.dp, CornerInk, strokeWidth = 2.4f)
    }
}

/**
 * The play button of a cover's bottom corner (`Alignment.BottomEnd`). The web app showed it only while its card was
 * hovered or focused (on a phone: the card touched last), so the card decides [visible].
 */
@Composable
fun PlayOverlay(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, title: String = "Play") {
    val spec = tween<Float>(if (LocalAppearance.current.reduceMotion) 0 else 200)
    val shown by animateFloatAsState(if (visible) 1f else 0f, spec, label = "play")
    // hidden means gone, so it never takes a touch from the card
    if (!visible && shown == 0f) return
    CornerButton(
        title,
        { if (visible) onClick() },
        modifier.padding(end = 8.dp, bottom = 8.dp).graphicsLayer {
            alpha = shown
            translationY = (1f - shown) * 6.dp.toPx()
        },
    ) {
        LucideIcon("Play", 14.dp, CornerInk, Modifier.offset(x = 1.dp), strokeWidth = 2.4f, fill = CornerInk)
    }
}
