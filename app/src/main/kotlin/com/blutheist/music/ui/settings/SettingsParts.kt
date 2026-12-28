package com.blutheist.music.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.components.Switch
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.shell.LocalMenuBounds
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

// views/SettingsView.tsx "the pieces" + the .st-* rules of index.css / mobile.css.

internal val StEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
internal fun ms(duration: Int): Int = if (LocalAppearance.current.reduceMotion) 0 else duration

/** A switch row's state: the whole row flips it. */
class Flip(val checked: Boolean, val onChange: (Boolean) -> Unit, val enabled: Boolean = true)

/** One setting. [words] = what else is written on it (option names, slider ends), for the search. */
class SetRow(
    val icon: String,
    val title: String,
    val note: String? = null,
    val words: String = "",
    val glyph: (@Composable () -> Unit)? = null,
    val danger: Boolean = false,
    val toggle: Flip? = null,
    val disabled: Boolean = false,
    /** the row itself is the control; the argument is where its value sits, in window px */
    val onClick: ((IntRect) -> Unit)? = null,
    val control: (@Composable () -> Unit)? = null,
    /** under the text, in its column */
    val body: (@Composable () -> Unit)? = null,
    /** across the whole row */
    val wide: (@Composable () -> Unit)? = null,
) {
    /** a picker row's key: its own menu isn't closed by a press on it, so the click can close it */
    var menuOwner: String? = null
    val search: String get() = "$title ${note.orEmpty()} $words"
}

class SetGroup(val title: String? = null, val note: String? = null, val rows: List<SetRow>)

/** A group of rows in a card: a short title over it, a note under it. */
@Composable
fun GroupCard(group: SetGroup, rows: List<SetRow>, hairlines: Boolean, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth()) {
        group.title?.let {
            BasicText(
                it, Modifier.padding(start = 4.dp, bottom = 10.dp),
                style = TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            )
        }
        val card = if (light) {
            Modifier.cssShadow(Color(0x1A3A2C12), 3.dp, 1.dp, 16.dp).background(c.panel, shape).border(1.dp, c.inkHi.copy(alpha = 0.06f), shape)
        } else {
            Modifier.background(c.inkHi.copy(alpha = 0.045f), shape).border(1.dp, c.inkHi.copy(alpha = 0.06f), shape)
        }
        Column(card.fillMaxWidth().clip(shape)) {
            rows.forEachIndexed { i, row -> SettingRow(row, line = hairlines && i > 0) }
        }
        group.note?.let {
            BasicText(
                it, Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
                style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 12.5.sp, lineHeight = 19.sp),
            )
        }
    }
}

private val DangerInk = Color(0xFFF87171)

/** .st-row: a glyph tile, the setting and what it does, its control. */
@Composable
private fun SettingRow(row: SetRow, line: Boolean) {
    val c = LocalColors.current
    val bounds = LocalMenuBounds.current
    val owner = row.menuOwner
    val off = row.disabled || row.toggle?.enabled == false
    var control by remember { mutableStateOf(IntRect.Zero) }
    val click = row.onClick
    val flip = row.toggle
    val press: (() -> Unit)? = when {
        off -> null
        click != null -> ({ click(control) })
        flip != null -> ({ flip.onChange(!flip.checked) })
        else -> null
    }
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val tint by animateColorAsState(c.inkHi.copy(alpha = if (down) 0.06f else 0f), tween(ms(160), easing = StEase), label = "row")
    val fade = if (off) 0.45f else 1f
    val hair = c.inkHi.copy(alpha = 0.06f)
    Column(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { if (owner != null) bounds?.anchors?.set(owner, it.boundsInWindow()) }
            .drawBehind { if (line) drawRect(hair, Offset(66.dp.toPx(), 0f), Size(size.width - 66.dp.toPx(), 1.dp.toPx())) }
            .background(tint)
            .then(if (press != null) Modifier.clickable(source, indication = null, onClick = press) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.graphicsLayer { alpha = fade }.size(36.dp).background(c.inkHi.copy(alpha = 0.07f), RoundedCornerShape(10.dp)),
                Alignment.Center,
            ) {
                val glyph = row.glyph
                if (glyph != null) glyph() else LucideIcon(row.icon, 18.dp, if (row.danger) DangerInk else c.inkHi.copy(alpha = 0.88f))
            }
            Column(Modifier.weight(1f).padding(start = 14.dp).graphicsLayer { alpha = fade }) {
                BasicText(
                    row.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = if (row.danger) DangerInk else c.inkHi, fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                )
                row.note?.let {
                    BasicText(it, Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 18.sp))
                }
            }
            row.control?.let { content ->
                Box(
                    Modifier.padding(start = 14.dp).graphicsLayer { alpha = fade }.onGloballyPositioned {
                        val p = it.positionInWindow()
                        control = IntRect(p.x.toInt(), p.y.toInt(), p.x.toInt() + it.size.width, p.y.toInt() + it.size.height)
                    },
                ) { content() }
            }
            flip?.let {
                Switch(it.checked, it.onChange, Modifier.padding(start = 14.dp), enabled = !off, label = row.title)
            }
        }
        // 36 tile + 14 gap
        row.body?.let { Box(Modifier.padding(start = 50.dp, top = 12.dp)) { it() } }
        row.wide?.let { Box(Modifier.fillMaxWidth().padding(top = 14.dp)) { it() } }
    }
}

/** A picker's current value, with the up-down chevrons that say it opens a list. */
@Composable
fun PickValue(text: String) {
    val c = LocalColors.current
    Row(
        Modifier.widthIn(max = 180.dp).height(32.dp).background(c.inkHi.copy(alpha = 0.07f), RoundedCornerShape(10.dp)).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = c.inkHi, fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
        )
        LucideIcon("ChevronsUpDown", 16.dp, c.inkHi.copy(alpha = 0.5f))
    }
}

/** A slider's reading beside its row's title, always as wide as its widest values, so the text never re-wraps. */
@Composable
fun Reading(text: String, widest: List<String>) {
    val style = TextStyle(color = LocalColors.current.inkHi.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
    Box(contentAlignment = Alignment.CenterEnd) {
        for (w in widest) BasicText(w, Modifier.graphicsLayer { alpha = 0f }, style = style, maxLines = 1)
        BasicText(text, style = style, maxLines = 1)
    }
}

/** A few options side by side; the thumb slides to the one picked. */
@Composable
fun <T> Choice(label: String, value: T, options: List<T>, name: (T) -> String, onChange: (T) -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(12.dp)
    val at = maxOf(0, options.indexOf(value))
    BoxWithConstraints(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().height(38.dp).background(c.inkHi.copy(alpha = 0.06f), shape)
            .border(1.dp, c.inkHi.copy(alpha = 0.05f), shape).padding(3.dp).semantics { contentDescription = label },
    ) {
        val each = maxWidth / options.size
        val x by animateDpAsState(each * at, tween(ms(360), easing = StEase), label = "choice")
        val thumb = RoundedCornerShape(9.dp)
        Box(
            Modifier.offset(x = x).width(each).fillMaxHeight()
                .cssShadow(Color.Black.copy(alpha = 0.35f), 3.dp, 1.dp, 9.dp)
                .background(c.inkHi.copy(alpha = 0.16f), thumb).border(1.dp, c.inkHi.copy(alpha = 0.08f), thumb),
        )
        Row {
            options.forEachIndexed { i, o ->
                val ink by animateColorAsState(c.inkHi.copy(alpha = if (i == at) 1f else 0.58f), tween(ms(200), easing = StEase), label = "option")
                Box(
                    Modifier.width(each).fillMaxHeight()
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onChange(o) }
                        .semantics { selected = i == at }
                        .padding(horizontal = 4.dp),
                    Alignment.Center,
                ) {
                    BasicText(
                        name(o), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    )
                }
            }
        }
    }
}

/** A slider under a row's text: the stops it rests on ruled under the bar, then what its two ends mean. */
@Composable
fun Range(
    label: String,
    valueText: String,
    min: Double,
    max: Double,
    step: Double,
    value: Double,
    onChange: (Double) -> Unit,
    ends: Pair<String, String>,
    major: Double,
    origin: Double = min,
    enabled: Boolean = true,
) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val rest = c.tint.copy(alpha = 0.14f)
    val fill = if (light) c.inkHi else Color.White
    val knob = if (light) c.inkHi else Color.White
    var held by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (held) 1.15f else 1f, tween(ms(150)), label = "knob")
    val latest by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.45f }) {
        Box(
            Modifier.fillMaxWidth().height(34.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), min.toFloat()..max.toFloat())
                    if (enabled) setProgress { v ->
                        change(SettingsModel.valueAt(SettingsModel.fraction(v.toDouble(), min, max), min, max, step))
                        true
                    } else disabled()
                }
                .pointerInput(enabled, min, max, step) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val half = 6.5.dp.toPx()
                        fun put(x: Float) {
                            val v = SettingsModel.valueAt((x - half) / (size.width - half * 2), min, max, step)
                            if (v != latest) change(v)
                        }
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // a sideways drag slides it; a vertical one scrolls the page; a tap jumps there
                        var sideways = false
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { moved, _ ->
                            moved.consume()
                            sideways = true
                        }
                        if (drag != null) {
                            held = true
                            put(drag.position.x)
                            horizontalDrag(drag.id) { put(it.position.x); it.consume() }
                            held = false
                        } else if (!sideways) {
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (up != null && !up.pressed && !up.isConsumed) put(up.position.x)
                        }
                    }
                }
                .drawBehind {
                    val half = 6.5.dp.toPx()
                    val span = size.width - half * 2
                    fun x(v: Double) = half + span * SettingsModel.fraction(v, min, max)
                    val bar = 4.dp.toPx()
                    val top = 14.dp.toPx()
                    val radius = CornerRadius(bar / 2)
                    drawRoundRect(rest, Offset(0f, top), Size(size.width, bar), radius)
                    val lo = minOf(origin, value)
                    val from = if (lo <= min) 0f else x(lo)
                    val to = x(maxOf(origin, value))
                    if (to > from) drawRoundRect(fill, Offset(from, top), Size(to - from, bar), radius)
                    val centre = Offset(x(value), top + bar / 2)
                    drawCircle(Color.Black.copy(alpha = 0.28f), 6.5.dp.toPx() * grow + 1.dp.toPx(), centre + Offset(0f, 1.dp.toPx()))
                    drawCircle(knob, 6.5.dp.toPx() * grow, centre)
                    for (m in SettingsModel.marks(min, max, step, major, origin, value)) {
                        val h = when (m.kind) {
                            SettingsModel.Stop.ORIGIN -> 9.dp
                            SettingsModel.Stop.MAJOR -> 7.dp
                            SettingsModel.Stop.PLAIN -> 4.dp
                        }.toPx()
                        val ink = c.inkHi.copy(
                            alpha = if (m.on) 1f else when (m.kind) {
                                SettingsModel.Stop.ORIGIN -> 0.5f
                                SettingsModel.Stop.MAJOR -> 0.3f
                                SettingsModel.Stop.PLAIN -> 0.18f
                            },
                        )
                        drawRoundRect(ink, Offset(half + span * m.at - 1.dp.toPx(), 25.dp.toPx()), Size(2.dp.toPx(), h), CornerRadius(1.dp.toPx()))
                    }
                },
        )
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = TextStyle(color = c.inkHi.copy(alpha = 0.4f), fontSize = 11.5.sp, fontFeatureSettings = "tnum")
            BasicText(ends.first, style = style)
            BasicText(ends.second, style = style)
        }
    }
}
