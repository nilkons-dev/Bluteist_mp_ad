package com.blutheist.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.audio.EqBoard
import com.blutheist.music.audio.EqMath
import com.blutheist.music.audio.EqScale
import com.blutheist.music.backend.JsSpace
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private val StEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val LightLine = Color(58, 44, 18)
private const val EQ_H = 160f // dp
private const val EQ_THUMB = 16f // dp
private const val DOUBLE_TAP_MS = 300L

/**
 * components/EqualizerBoard.tsx: presets, a line per band on a board ruled every 6 dB, then "Prevent clipping".
 * Shared by the floating equalizer window and (later) Settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerBoard(container: AppContainer, modifier: Modifier = Modifier) {
    val state = container.settings.state.collectAsStateWithLifecycle()
    val s = state.value
    val enabled = s.eqEnabled
    val gains = s.eqGains
    val c = LocalColors.current
    val look = LocalAppearance.current
    val reduce = look.reduceMotion
    val builtIn = EqBoard.PRESETS.firstOrNull { EqBoard.same(it.second, gains) }?.first
    val preset = builtIn ?: s.eqPresets.firstOrNull { EqBoard.same(it.gains, gains) }?.name
    val dim by animateFloatAsState(if (enabled) 1f else 0.42f, tween(if (reduce) 0 else 250, easing = StEase), label = "eq-off")

    // While a band is dragged its knob and fill follow the finger without easing; a preset eases.
    var dragging by remember { mutableStateOf(false) }

    fun askName(title: String, initial: String, confirm: String, except: String = "", done: (String) -> Unit) {
        container.ui.openDialog(
            DialogRequest(
                title = title,
                initialValue = initial,
                placeholder = "Preset name",
                confirmLabel = confirm,
                onConfirm = { value ->
                    val name = JsSpace.trim(value).take(40)
                    when {
                        name.isEmpty() -> Unit
                        EqBoard.PRESETS.any { it.first == name } ->
                            container.ui.toast("\"$name\" is a built-in preset. Pick another name", ToastKind.ERROR)
                        name != except && container.settings.state.value.eqPresets.any { it.name == name } ->
                            container.ui.toast("You already have a preset called \"$name\"", ToastKind.ERROR)
                        else -> done(name)
                    }
                },
            ),
        )
    }

    Column(modifier.fillMaxWidth().graphicsLayer { alpha = dim }) {
        FlowRow(
            Modifier.fillMaxWidth().padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for ((name, curve) in EqBoard.PRESETS) {
                EqChip(name, name == preset, enabled, onClick = { container.settings.setEqGains(curve) })
            }
            for (p in s.eqPresets) {
                EqChip(
                    p.name, p.name == preset, enabled,
                    onClick = { container.settings.setEqGains(p.gains) },
                    onHold = { x, y ->
                        val now = container.settings.state.value.eqGains
                        container.ui.openContextMenu(
                            x, y,
                            listOf(
                                MenuItem(label = "Rename", action = {
                                    askName("Rename preset", p.name, "Rename", p.name) { to -> container.settings.renameEqPreset(p.name, to) }
                                }),
                                MenuItem(
                                    label = "Update to current curve",
                                    disabled = EqBoard.same(p.gains, now),
                                    action = { container.settings.saveEqPreset(p.name, now) },
                                ),
                                MenuItem(label = "Delete", danger = true, separatorBefore = true, action = { container.settings.deleteEqPreset(p.name) }),
                            ),
                        )
                    },
                )
            }
            EqChip("Save as preset", false, enabled && preset == null, isNew = true, fade = enabled && preset != null, onClick = {
                askName("Save preset", "My preset", "Save") { name ->
                    container.settings.saveEqPreset(name, container.settings.state.value.eqGains)
                }
            })
        }
        Board(container, gains, enabled, dragging) { dragging = it }
        Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.06f)))
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText("Prevent clipping", style = TextStyle(color = c.inkHi, fontSize = 13.5.sp, lineHeight = 20.25.sp, fontWeight = FontWeight.Medium))
                BasicText(
                    "Lowers the level only when your boosts would distort at the current volume",
                    style = TextStyle(color = c.inkDim, fontSize = 12.5.sp, lineHeight = 18.75.sp),
                )
            }
            Switch(s.eqAutoHeadroom, { container.settings.setEqAutoHeadroom(it) }, enabled = enabled, label = "Prevent clipping")
        }
    }
}

/** `.st-chip`; [fade] is the 40% of a disabled chip on a switched-on board. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EqChip(
    label: String,
    pressed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    isNew: Boolean = false,
    fade: Boolean = false,
    onHold: ((x: Float, y: Float) -> Unit)? = null,
) {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val light = !look.dark
    val spec = if (look.reduceMotion) 0 else 160
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down && enabled) 0.97f else 1f, tween(spec, easing = StEase), label = "chip-press")
    val fill by animateColorAsState(
        when {
            pressed -> c.inkHi
            isNew -> Color.Transparent
            light -> c.panel
            else -> c.inkHi.copy(alpha = 0.06f)
        },
        tween(spec, easing = StEase), label = "chip-fill",
    )
    val ink by animateColorAsState(
        when {
            pressed -> if (light) c.onPrimary else Color.Black
            isNew -> c.inkHi.copy(alpha = if (light) 0.85f else 0.75f)
            else -> c.inkHi.copy(alpha = if (light) 0.86f else 0.8f)
        },
        tween(spec, easing = StEase), label = "chip-ink",
    )
    val shape = RoundedCornerShape(999.dp)
    val line = when {
        pressed || isNew -> Color.Transparent
        light -> LightLine.copy(alpha = 0.1f)
        else -> c.inkHi.copy(alpha = 0.05f)
    }
    Box(
        Modifier
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                alpha = if (fade) (if (light) 0.55f else 0.4f) else 1f
            }
            .then(
                when {
                    light && pressed -> Modifier.cssShadow(Color(17, 17, 19).copy(alpha = 0.3f), 6.dp, 2.dp, 15.dp)
                    light && !isNew -> Modifier.cssShadow(LightLine.copy(alpha = 0.1f), 2.dp, 1.dp, 15.dp)
                    else -> Modifier
                },
            )
            .height(30.dp)
            .background(fill, shape)
            .then(
                if (isNew && !pressed) Modifier.drawBehind {
                    val w = 1.dp.toPx()
                    drawRoundRect(
                        c.inkHi.copy(alpha = if (light) 0.4f else 0.3f),
                        Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(size.height / 2),
                        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
                    )
                } else Modifier.border(1.dp, line, shape),
            )
            .combinedClickable(
                source, null, enabled = enabled,
                onLongClick = onHold?.let { hold -> { hold(at.x / density, at.y / density) } },
                onClick = onClick,
            )
            .semantics { selected = pressed }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = TextStyle(color = ink, fontSize = 12.5.sp, lineHeight = 18.75.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun Board(container: AppContainer, gains: List<Double>, enabled: Boolean, dragging: Boolean, onDrag: (Boolean) -> Unit) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val shape = RoundedCornerShape(14.dp)
    val measurer = rememberTextMeasurer()
    val ruleStyle = TextStyle(color = c.inkHi.copy(alpha = 0.32f), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val labels = remember(ruleStyle) { EqBoard.RULES.map { measurer.measure(EqBoard.gainText(it), ruleStyle, maxLines = 1) } }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (light) c.surface else Color.Black.copy(alpha = 0.22f), shape)
            .border(1.dp, if (light) LightLine.copy(alpha = 0.1f) else c.inkHi.copy(alpha = 0.05f), shape)
            .drawBehind {
                // .st-eq-rules: level with the rails, below each band's gain (18) and the gap under it (8)
                val left = 42.dp.toPx()
                val right = size.width - 12.dp.toPx()
                val top = (14 + 26).dp.toPx()
                EqBoard.RULES.forEachIndexed { i, g ->
                    val y = top + EqScale.y(g, EQ_H.toDouble(), EQ_THUMB.toDouble()).toFloat().dp.toPx()
                    drawRect(
                        c.inkHi.copy(alpha = if (g == 0.0) 0.16f else 0.06f),
                        Offset(left, y - 0.5.dp.toPx()), Size(right - left, 1.dp.toPx()),
                    )
                    val t = labels[i]
                    drawText(t, topLeft = Offset(left - 10.dp.toPx() - t.size.width, y - t.size.height / 2f))
                }
            }
            .padding(start = 42.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
    ) {
        EqMath.BANDS.forEachIndexed { i, hz ->
            Band(container, i, EqBoard.bandLabel(hz), gains.getOrNull(i) ?: 0.0, enabled, dragging, onDrag, Modifier.weight(1f))
        }
    }
}

private fun setBand(container: AppContainer, index: Int, gain: Double) {
    val now = container.settings.state.value.eqGains
    if (now.getOrNull(index) == gain) return
    container.settings.setEqGains(now.mapIndexed { j, v -> if (j == index) gain else v })
}

@Composable
private fun Band(
    container: AppContainer,
    index: Int,
    label: String,
    gain: Double,
    enabled: Boolean,
    dragging: Boolean,
    onDrag: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val c = LocalColors.current
    val reduce = LocalAppearance.current.reduceMotion
    var held by remember { mutableStateOf(false) }
    val drag = rememberUpdatedState(onDrag)
    val target = EqScale.y(gain, EQ_H.toDouble(), EQ_THUMB.toDouble()).toFloat()
    val knob = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (dragging || reduce) knob.snapTo(target) else knob.animateTo(target, tween(320, easing = StEase))
    }
    val grow = animateFloatAsState(if (held) 1.18f else 1f, tween(if (reduce || dragging) 0 else 320, easing = StEase), label = "knob")
    val gainInk by animateColorAsState(
        c.inkHi.copy(alpha = if (held) 1f else if (gain != 0.0) 0.9f else 0.36f),
        tween(if (reduce) 0 else 160, easing = StEase), label = "gain",
    )
    val lastTap = remember { longArrayOf(0L) }
    Column(
        modifier
            .pointerInput(enabled, index) {
                if (!enabled) return@pointerInput
                val railTop = 26.dp.toPx()
                val railEnd = railTop + EQ_H.dp.toPx()
                val thumb = EQ_THUMB.dp.toPx().toDouble()
                val height = EQ_H.dp.toPx().toDouble()
                awaitEachGesture {
                    val first = awaitFirstDown()
                    first.consume() // the window must not scroll while a band is held
                    val onRail = first.position.y in railTop..railEnd
                    fun aim(y: Float) = setBand(container, index, EqScale.gainAt((y - railTop).toDouble(), height, thumb))
                    var moved = false
                    held = true
                    drag.value(true)
                    try {
                        if (onRail) aim(first.position.y)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                            if ((change.position - first.position).getDistance() > viewConfiguration.touchSlop) moved = true
                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) {
                                // double-tap a band for 0
                                if (!moved && change.uptimeMillis - lastTap[0] <= DOUBLE_TAP_MS) {
                                    setBand(container, index, 0.0)
                                    lastTap[0] = 0L
                                } else {
                                    lastTap[0] = if (moved) 0L else change.uptimeMillis
                                }
                                break
                            }
                            if (onRail) aim(change.position.y)
                        }
                    } finally {
                        held = false
                        drag.value(false)
                    }
                }
            }
            .semantics(mergeDescendants = true) {
                contentDescription = "$label Hz"
                stateDescription = EqBoard.db(gain)
                progressBarRangeInfo = ProgressBarRangeInfo(gain.toFloat(), -12f..12f, 23)
                if (!enabled) disabled()
                setProgress { v ->
                    if (enabled) setBand(container, index, kotlin.math.floor(v + 0.5))
                    enabled
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.height(18.dp), contentAlignment = Alignment.Center) {
            BasicText(
                EqBoard.gainText(gain),
                style = TextStyle(color = gainInk, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
        }
        Box(
            Modifier.fillMaxWidth().height(EQ_H.dp).drawBehind {
                // rail, fill from 0 dB and knob, all in the draw phase
                val x = size.width / 2f
                val w = 4.dp.toPx()
                val round = CornerRadius(2.dp.toPx())
                val y = knob.value.dp.toPx()
                val zero = EqScale.y(0.0, EQ_H.toDouble(), EQ_THUMB.toDouble()).toFloat().dp.toPx()
                drawRoundRect(c.inkHi.copy(alpha = 0.12f), Offset(x - w / 2, 8.dp.toPx()), Size(w, size.height - 16.dp.toPx()), round)
                drawRoundRect(c.inkHi, Offset(x - w / 2, minOf(y, zero)), Size(w, kotlin.math.abs(y - zero)), round)
                val k = grow.value
                val r = 8.dp.toPx() * k
                if (held) drawCircle(c.tint.copy(alpha = 0.1f), r + 9.dp.toPx() * k, Offset(x, y))
                for (step in 4 downTo 1) {
                    drawCircle(Color.Black.copy(alpha = 0.07f), r + 3.dp.toPx() * k + step * 1.5.dp.toPx(), Offset(x, y + 2.dp.toPx()))
                }
                drawCircle(Color.Black.copy(alpha = 0.5f), r + 3.dp.toPx() * k, Offset(x, y))
                drawCircle(Color.White, r, Offset(x, y))
            },
        )
        Box(Modifier.height(18.dp), contentAlignment = Alignment.Center) {
            BasicText(
                label,
                style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 11.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
