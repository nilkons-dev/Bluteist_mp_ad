package com.blutheist.music.ui.components

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.glass
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.shimmerOffset
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

// Port of the basic parts of src/components/primitives.tsx with the phone overrides of mobile.css.

private val Red400 = Color(0xFFF87171)
private val Red500 = Color(0xFFEF4444)
private val Amber400 = Color(0xFFFBBF24)
private val Amber500 = Color(0xFFF59E0B)

/** A transition time, gone when "reduce motion" is on. */
@Composable
private fun ms(duration: Int) = if (LocalAppearance.current.reduceMotion) 0 else duration

/** Clickable with the web's `active:scale-*` (150 ms) and no ripple. */
@Composable
internal fun Modifier.press(scale: Float, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scale else 1f, tween(ms(150), easing = FastOutSlowInEasing), label = "press")
    return graphicsLayer { scaleX = s; scaleY = s }
        .clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
}

private fun text(size: Float, color: Color, weight: FontWeight = FontWeight.Normal, line: Float = size * 1.5f, align: TextAlign = TextAlign.Unspecified) =
    TextStyle(color = color, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, textAlign = align)

private val FxEasing = CubicBezierEasing(0.3f, 0.8f, 0.3f, 1f)

/** lib/buttonFx: what a click sets off, a springy squash and (for an icon) a small turn. Still under "reduce motion". */
private class ButtonFx(val scale: Animatable<Float, AnimationVector1D>, val turn: Animatable<Float, AnimationVector1D>, val fire: () -> Unit)

@Composable
private fun rememberButtonFx(): ButtonFx {
    val scale = remember { Animatable(1f) }
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val still = LocalAppearance.current.reduceMotion
    return ButtonFx(scale, turn) {
        if (!still) {
            scope.launch {
                scale.animateTo(1f, keyframes { durationMillis = 380; 1f at 0 using FxEasing; 0.86f at 114 using FxEasing; 1.08f at 247 using FxEasing })
            }
            scope.launch {
                turn.animateTo(0f, keyframes { durationMillis = 520; 0f at 0 using FxEasing; -14f at 182 using FxEasing; 9f at 364 using FxEasing })
            }
        }
    }
}

/** `Page`: 20 dp sides on the phone, 24 above, 48 below. */
@Composable
fun Page(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 48.dp)) { content() }
}

enum class BtnVariant { ACCENT, WHITE, GLASS, GHOST, DANGER }
enum class BtnSize(val height: Dp, val side: Dp, val font: Float, val line: Float, val icon: Dp) {
    SM(32.dp, 14.dp, 13f, 19.5f, 16.dp),
    MD(36.dp, 16.dp, 13f, 19.5f, 16.dp),
    LG(44.dp, 20.dp, 14f, 20f, 18.dp),
}

@Composable
fun Btn(
    label: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: BtnVariant = BtnVariant.GLASS,
    size: BtnSize = BtnSize.MD,
    icon: String? = null,
    enabled: Boolean = true,
    corner: Dp? = null,
) {
    val c = LocalColors.current
    val radius = corner ?: if (variant == BtnVariant.DANGER) 12.dp else size.height / 2
    val shape = RoundedCornerShape(radius)
    val look = when (variant) {
        BtnVariant.ACCENT -> Modifier.cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, radius).background(c.accent, shape)
        BtnVariant.WHITE -> Modifier.background(c.primary, shape)
        BtnVariant.GLASS -> Modifier.glass(radius)
        BtnVariant.GHOST -> Modifier
        BtnVariant.DANGER -> Modifier.border(1.dp, Red500.copy(alpha = 0.30f), shape)
    }
    val ink = when (variant) {
        BtnVariant.ACCENT, BtnVariant.WHITE -> c.onPrimary
        BtnVariant.GLASS -> c.ink
        BtnVariant.GHOST -> c.inkDim
        BtnVariant.DANGER -> Red400
    }
    val fx = rememberButtonFx()
    Row(
        modifier.graphicsLayer { scaleX = fx.scale.value; scaleY = fx.scale.value }
            .press(0.98f, enabled) { fx.fire(); onClick() }
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .then(look).height(size.height).padding(horizontal = size.side),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) LucideIcon(icon, size.icon, ink)
        if (label != null) BasicText(label, style = text(size.font, ink, FontWeight.Medium, size.line), maxLines = 1)
    }
}

@Composable
fun IconBtn(
    icon: String,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    small: Boolean = false,
) {
    val c = LocalColors.current
    val fx = rememberButtonFx()
    Box(
        modifier.graphicsLayer { scaleX = fx.scale.value; scaleY = fx.scale.value }
            .press(0.9f) { fx.fire(); onClick() }
            .background(if (active) c.accent.copy(alpha = 0.10f) else Color.Transparent, RoundedCornerShape(8.dp))
            .semantics { contentDescription = title }
            .padding(if (small) 6.dp else 8.dp),
    ) {
        Box(Modifier.graphicsLayer { rotationZ = fx.turn.value }) {
            LucideIcon(icon, if (small) 14.dp else 16.dp, if (active) c.accent else c.inkFaint)
        }
    }
}

@Composable
fun Pill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    icon: String? = null,
    small: Boolean = false,
    content: @Composable RowScope.(Color) -> Unit,
) {
    val c = LocalColors.current
    val height = if (small) 28.dp else 32.dp
    val ink = if (active) c.onPrimary else c.inkHi.copy(alpha = 0.65f)
    val fill = if (active) {
        Modifier.cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, height / 2).background(c.primary, CircleShape)
    } else {
        Modifier.background(c.inkHi.copy(alpha = 0.06f), CircleShape)
    }
    Row(
        modifier.press(0.97f, onClick = onClick).then(fill).height(height).padding(horizontal = if (small) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) LucideIcon(icon, if (small) 14.dp else 16.dp, ink)
        content(ink)
    }
}

@androidx.compose.runtime.Immutable
data class PillOption<K>(val key: K, val label: String, val count: Int? = null, val icon: String? = null)

/** Segmented filter pills (search filters, library tabs). */
@Composable
fun <K> Pills(
    options: List<PillOption<K>>,
    value: K,
    onChange: (K) -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    height: Dp = 32.dp,
) {
    val c = LocalColors.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (opt in options) {
            val active = opt.key == value
            val ink = if (active) c.onPrimary else c.inkDim
            val fill = if (active) {
                Modifier.cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, 16.dp).background(c.primary, CircleShape)
            } else {
                Modifier.background(c.inkHi.copy(alpha = 0.045f), CircleShape)
            }
            Row(
                Modifier.press(0.97f) { onChange(opt.key) }.then(fill).height(height).padding(horizontal = if (small) 12.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (opt.icon != null) LucideIcon(opt.icon, 16.dp, ink)
                BasicText(opt.label, style = text(13f, ink, FontWeight.Medium), maxLines = 1, softWrap = false)
                if (opt.count != null) {
                    BasicText(
                        opt.count.toString(),
                        Modifier.padding(start = 6.dp),
                        style = text(12f, ink.copy(alpha = ink.alpha * if (active) 0.6f else 0.5f), FontWeight.Medium, 16f),
                    )
                }
            }
        }
    }
}

/** The 64 dp glass tile with an icon that heads the empty and error states. */
@Composable
private fun StateTile(icon: String, wash: Color, ink: Color) {
    Box(Modifier.size(64.dp).glass(16.dp).clip(RoundedCornerShape(16.dp)).background(wash), contentAlignment = Alignment.Center) {
        LucideIcon(icon, 28.dp, ink)
    }
}

@Composable
private fun StateText(title: String, body: String?) {
    val c = LocalColors.current
    BasicText(title, Modifier.padding(top = 20.dp), style = text(15f, c.inkHi, FontWeight.SemiBold, align = TextAlign.Center))
    if (body != null) {
        BasicText(body, Modifier.padding(top = 6.dp).widthIn(max = 384.dp), style = text(13f, c.inkDim, line = 21.125f, align = TextAlign.Center))
    }
}

@Composable
fun EmptyState(icon: String, title: String, modifier: Modifier = Modifier, body: String? = null, action: (@Composable () -> Unit)? = null) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    // animate-fade-in: 0.2s ease-out
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(if (still) 0 else 200, easing = CubicBezierEasing(0f, 0f, 0.2f, 1f))) }
    Column(
        modifier.fillMaxWidth().graphicsLayer { alpha = shown.value }.padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateTile(icon, c.accent.copy(alpha = 0.08f), c.accent)
        StateText(title, body)
        if (action != null) Box(Modifier.padding(top = 20.dp)) { action() }
    }
}

/** [detail] is the engine's own message (the phone build showed it small, first 220 characters). */
@Composable
fun ErrorState(
    modifier: Modifier = Modifier,
    title: String = "Something went wrong",
    body: String? = null,
    detail: String? = null,
    retryLabel: String = "Try again",
    onRetry: (() -> Unit)? = null,
) {
    val c = LocalColors.current
    Column(modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        StateTile("AlertTriangle", Amber500.copy(alpha = 0.08f), Amber400)
        StateText(title, body)
        if (!detail.isNullOrEmpty()) {
            BasicText(
                detail.take(220),
                Modifier.padding(top = 8.dp).widthIn(max = 320.dp),
                style = text(11f, c.inkFaint.copy(alpha = 0.70f), align = TextAlign.Center),
            )
        }
        if (onRetry != null) Btn(retryLabel, onRetry, Modifier.padding(top = 20.dp))
    }
}

// ---------------------------------------------------------------- skeletons

/** `.skeleton`: its 10 px radius wins over the rounded-* classes. The shimmer is read in the draw phase only. */
@Composable
fun Skeleton(modifier: Modifier) {
    val tint = LocalColors.current.tint
    val still = LocalAppearance.current.reduceMotion
    val t = if (still) null else rememberInfiniteTransition(label = "shimmer")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "shimmer")
    Box(
        modifier.drawBehind {
            val x = if (t == null) 0f else shimmerOffset(t.value, size.width)
            val low = tint.copy(alpha = 0.045f)
            drawRoundRect(
                Brush.linearGradient(
                    0.25f to low, 0.37f to tint.copy(alpha = 0.085f), 0.63f to low,
                    start = Offset(x, 0f), end = Offset(x + 2 * size.width, 0f), tileMode = TileMode.Repeated,
                ),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
        },
    )
}

@Composable
fun CardSkeleton(modifier: Modifier = Modifier, width: Dp = 176.dp) {
    Column(modifier.width(width).background(LocalColors.current.inkHi.copy(alpha = 0.03f), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(1f))
        Skeleton(Modifier.padding(top = 12.dp).fillMaxWidth(0.85f).height(14.dp))
        Skeleton(Modifier.padding(top = 8.dp).fillMaxWidth(0.55f).height(12.dp))
    }
}

@Composable
fun ShelfSkeleton(modifier: Modifier = Modifier) {
    Column(modifier) {
        Skeleton(Modifier.padding(bottom = 16.dp).width(160.dp).height(20.dp))
        // overflow hidden: a row that never scrolls
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), userScrollEnabled = false) {
            items(7) { CardSkeleton() }
        }
    }
}

@Composable
fun RowSkeleton(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Skeleton(Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Skeleton(Modifier.fillMaxWidth(0.38f).height(14.dp))
            Skeleton(Modifier.padding(top = 8.dp).fillMaxWidth(0.22f).height(12.dp))
        }
        Skeleton(Modifier.width(40.dp).height(12.dp))
    }
}

@Composable
fun ListSkeleton(modifier: Modifier = Modifier, rows: Int = 8) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) { repeat(rows) { RowSkeleton() } }
}

@Composable
fun HeroSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(bottom = 32.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Bottom) {
        Skeleton(Modifier.size(192.dp))
        Column(Modifier.weight(1f).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Skeleton(Modifier.width(64.dp).height(12.dp))
            Skeleton(Modifier.fillMaxWidth(0.45f).height(36.dp))
            Skeleton(Modifier.fillMaxWidth(0.28f).height(14.dp))
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) { Skeleton(Modifier.width(96.dp).height(36.dp)) }
            }
        }
    }
}

// ---------------------------------------------------------------- badge, switch, equalizer

@Composable
fun ExplicitBadge(modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Box(
        modifier.size(15.dp).border(1.dp, c.inkHi.copy(alpha = 0.40f), RoundedCornerShape(2.dp))
            .semantics { contentDescription = "Explicit" },
        contentAlignment = Alignment.Center,
    ) {
        BasicText("E", style = text(10f, c.inkFaint, FontWeight.SemiBold, 10f))
    }
}

@Composable
fun Switch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, label: String? = null) {
    val c = LocalColors.current
    val spec = ms(200)
    val track by animateColorAsState(if (checked) c.primary else c.inkHi.copy(alpha = 0.16f), tween(spec, easing = FastOutSlowInEasing), label = "track")
    val thumb by animateColorAsState(if (checked) c.onPrimary else Color.White, tween(spec, easing = FastOutSlowInEasing), label = "thumb")
    val left by animateDpAsState(if (checked) 19.dp else 3.dp, tween(spec, easing = FastOutSlowInEasing), label = "left")
    Box(
        modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .size(42.dp, 26.dp)
            .background(track, CircleShape)
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .semantics {
                if (label != null) contentDescription = label
                toggleableState = androidx.compose.ui.state.ToggleableState(checked)
            },
    ) {
        Box(Modifier.offset(x = left, y = 3.dp).size(20.dp).background(thumb, CircleShape))
    }
}

/** The "now playing" bars: scaleY 0.35 → 1 → 0.35 every 0.9 s, each bar 160 ms after the one before. */
@Composable
fun EqBars(modifier: Modifier = Modifier, color: Color = LocalColors.current.accent) {
    val still = LocalAppearance.current.reduceMotion
    val t = if (still) null else rememberInfiniteTransition(label = "eq")
    Row(
        modifier.height(14.dp).semantics { contentDescription = "Playing" },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (delay in intArrayOf(0, 160, 320)) {
            val ease = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
            val s = t?.animateFloat(
                0.35f, 0.35f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 900
                        0.35f at 0 using ease
                        1f at 450 using ease
                        0.35f at 900
                    },
                    RepeatMode.Restart,
                    StartOffset(delay),
                ),
                label = "bar",
            )
            Box(
                Modifier.width(2.dp).fillMaxHeight()
                    .graphicsLayer { scaleY = s?.value ?: 1f; transformOrigin = TransformOrigin(0.5f, 1f) }
                    .background(color, RoundedCornerShape(2.dp)),
            )
        }
    }
}
