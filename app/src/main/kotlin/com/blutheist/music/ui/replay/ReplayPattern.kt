package com.blutheist.music.ui.replay

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import com.blutheist.music.replay.CalendarDay
import com.blutheist.music.replay.DayMs
import com.blutheist.music.replay.ReplayData
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.ReplayPeriod
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.DarkColors
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as NameStyle
import java.time.temporal.WeekFields
import java.util.Locale

private val DaysCard = Color(0xFF141416)
private val Best = Color(0xFFFFB547)
private val CellEase = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private const val CELL_MS = 400f

/** `.rp-lv0`..`.rp-lv4`: fill and day-number colour, brighter the more you listened. */
private val LEVEL_FILL = listOf(0.05f, 0.16f, 0.32f, 0.6f, 0.92f).map { Color.White.copy(alpha = it) }
private val LEVEL_INK = listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.85f), Color.White, Color(0xFF101012), Color(0xFF101012))

private fun level(day: CalendarDay, max: Double): Int = if (day.ms > 0) minOf(4, Math.ceil(day.ms / max * 4).toInt()) else 0

private fun dayLabel(iso: String, skeleton: String): String {
    val locale = Locale.getDefault()
    return LocalDate.parse(iso).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
}

/** "Mon, Nov 2 · 41 min": a calendar day's tip. */
private fun dayTip(day: CalendarDay): String {
    val heard = if (day.ms <= 0) "no music" else if (day.ms < 60_000) "under a minute" else ReplayFormat.fmtHours(day.ms)
    return "${dayLabel(day.date, "EEEMMMd")} · $heard"
}

/**
 * `Pattern` of views/ReplayView.tsx, "Your listening": the counts, then the days as a calendar with the biggest
 * one ringed. The week, this month and last month open on their month and step back through every month on
 * record; the year and all time show a grid of weeks.
 */
@Composable
fun ReplayPattern(data: ReplayData, period: ReplayPeriod, allDays: List<DayMs>?, counts: @Composable () -> Unit) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val today = LocalDate.now()
    val firstDay = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek.value % 7 }
    val wide = period == ReplayPeriod.YEAR || period == ReplayPeriod.ALL
    var back by rememberSaveable(period) { mutableStateOf(if (period == ReplayPeriod.LAST_MONTH) 1 else 0) }
    val month = YearMonth.from(today).minusMonths(back.toLong())
    val onRecord = allDays ?: data.days
    val firstHeard = remember(onRecord, today) {
        onRecord.fold(ReplayFormat.isoDay(today)) { min, d -> if (d.ms > 0 && d.date < min) d.date else min }
    }
    val canBack = month.toString() > firstHeard.take(7)
    val weeks = remember(data, onRecord, today, month, period) {
        val (from, to) = if (wide) ReplayFormat.periodRange(period, today) else month.atDay(1).toString() to month.atEndOfMonth().toString()
        ReplayFormat.calendarWeeks(from, to, if (wide) data.days else onRecord, ReplayFormat.isoDay(today), firstDay)
    }
    val past = remember(weeks) { weeks.flatten().filterNotNull().filter { !it.ahead } }
    // all time's grid is its last twelve months; its biggest day is still all time's
    val best = remember(data, past) {
        ReplayFormat.biggestDay(if (period == ReplayPeriod.ALL) data.days else past.map { DayMs(it.date, it.ms) })
    }
    val max = maxOf(1.0, past.maxOfOrNull { it.ms } ?: 0.0)
    val active = past.count { it.ms > 0 }

    Column(Modifier.fillMaxWidth()) {
        BasicText(
            "Your listening", Modifier.padding(bottom = 16.dp),
            style = TextStyle(color = c.inkHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
        )
        counts()
        val shape = RoundedCornerShape(20.dp)
        val shadow = Color(0xFF3A2C12)
        // a dark island in both themes
        CompositionLocalProvider(LocalColors provides DarkColors) {
            BoxWithConstraints(
                Modifier.padding(top = 16.dp).fillMaxWidth()
                    .then(
                        if (dark) Modifier
                        else Modifier.cssShadow(shadow.copy(alpha = 0.45f), 30.dp, 14.dp, 20.dp, (-10).dp)
                            .cssShadow(shadow.copy(alpha = 0.14f), 4.dp, 2.dp, 20.dp),
                    )
                    .clip(shape).background(DaysCard)
                    .border(1.dp, Color.White.copy(alpha = if (dark) 0.05f else 0.07f), shape)
                    .padding(24.dp),
            ) {
                val words: @Composable (Modifier) -> Unit = { m ->
                    DaysText(m, best?.date, best?.ms ?: 0.0, active, past.size)
                }
                if (wide) {
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        words(Modifier.fillMaxWidth())
                        YearGrid(weeks, max, best?.date)
                    }
                } else {
                    val calendar: @Composable () -> Unit = {
                        MonthCalendar(month, weeks, firstDay, max, best?.date, canBack, back > 0, { back++ }, { back-- })
                    }
                    // the words beside the calendar when both fit, else above it
                    if (maxWidth >= 200.dp + 36.dp + 274.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                            words(Modifier.weight(1f))
                            calendar()
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                            words(Modifier.fillMaxWidth())
                            calendar()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DaysText(modifier: Modifier, bestDate: String?, bestMs: Double, active: Int, days: Int) {
    val c = LocalColors.current
    Column(modifier) {
        if (bestDate != null) {
            BasicText("Your biggest day", style = TextStyle(color = c.inkDim, fontSize = 13.sp))
            BasicText(
                dayLabel(bestDate, "EEEEMMMMd"), Modifier.padding(top = 4.dp),
                style = TextStyle(color = c.inkHi, fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em),
            )
            BasicText("${ReplayFormat.fmtHours(bestMs)} of music", Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkDim, fontSize = 14.sp))
        }
        Row(Modifier.padding(top = if (bestDate != null) 20.dp else 0.dp)) {
            BasicText("$active", style = TextStyle(color = c.inkHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
            BasicText(" of $days days with music", style = TextStyle(color = c.inkDim, fontSize = 13.sp))
        }
        val faint = TextStyle(color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
        Row(
            Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText("Less", Modifier.padding(end = 4.dp), style = faint)
            LEVEL_FILL.forEach { Box(Modifier.size(10.dp).background(it, RoundedCornerShape(3.dp))) }
            BasicText("More", Modifier.padding(start = 4.dp), style = faint)
        }
    }
}

/** The tip's place: centred above its day, kept inside the window. */
private class Above(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        return IntOffset(x.coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width)), anchorBounds.top - popupContentSize.height - gap)
    }
}

/** `.rp-tip`: what a tapped day held (a touch is the original's hover). */
@Composable
private fun DayTip(text: String, onClose: () -> Unit) {
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    Popup(popupPositionProvider = remember(gap) { Above(gap) }, onDismissRequest = onClose) {
        BasicText(
            text,
            Modifier.cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 10.dp, 8.dp)
                .background(Color(0xFFF4F4F5), RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
            style = TextStyle(color = Color(0xFF111111), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

/** Milliseconds since [key]'s days appeared, for their staggered pop-in; played once, at the end if "reduce motion". */
@Composable
private fun popClock(key: String, total: Int): Animatable<Float, AnimationVector1D> {
    val still = LocalAppearance.current.reduceMotion
    var played by rememberSaveable { mutableStateOf("") }
    val time = remember(key) { Animatable(if (still || played == key) total.toFloat() else 0f) }
    LaunchedEffect(key, still) {
        played = key
        if (still) time.snapTo(total.toFloat()) else time.animateTo(total.toFloat(), tween((total - time.value).toInt(), easing = LinearEasing))
    }
    return time
}

/** `.rp-cal-wrap`: the month, its arrows and seven 34 dp columns of days. */
@Composable
private fun MonthCalendar(
    month: YearMonth,
    weeks: List<List<CalendarDay?>>,
    firstDay: Int,
    max: Double,
    best: String?,
    canBack: Boolean,
    canForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
) {
    val c = LocalColors.current
    var tip by remember(month) { mutableStateOf<String?>(null) }
    val time = popClock(month.toString(), (CELL_MS + 42 * 12).toInt())
    val locale = Locale.getDefault()
    Column(Modifier.width(274.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Arrow("ChevronLeft", canBack, onBack)
            BasicText(
                month.atDay(1).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMyyyy"), locale)),
                Modifier.weight(1f),
                style = TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            )
            Arrow("ChevronRight", canForward, onForward)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val sunday = DayOfWeek.SUNDAY
                repeat(7) { i ->
                    BasicText(
                        sunday.plus(((firstDay + i) % 7).toLong()).getDisplayName(NameStyle.NARROW_STANDALONE, locale),
                        Modifier.width(34.dp).padding(bottom = 2.dp),
                        style = TextStyle(color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                    )
                }
            }
            weeks.forEachIndexed { w, week ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    week.forEachIndexed { d, day ->
                        if (day == null) {
                            Spacer(Modifier.size(34.dp))
                        } else {
                            key(day.date) {
                                val delay = (w * 7 + d) * 12f
                                val lv = level(day, max)
                                val shape = RoundedCornerShape(9.dp)
                                Box(
                                    Modifier.size(34.dp)
                                        .graphicsLayer {
                                            val p = CellEase.transform(((time.value - delay) / CELL_MS).coerceIn(0f, 1f))
                                            alpha = p
                                            scaleX = 0.6f + 0.4f * p
                                            scaleY = 0.6f + 0.4f * p
                                        }
                                        // the biggest day's amber ring sits 2 dp outside it
                                        .then(if (day.date == best) Modifier.ring(Best, 2.dp, 1.5.dp, 9.dp) else Modifier)
                                        .background(if (day.ahead) Color.Transparent else LEVEL_FILL[lv], shape)
                                        .then(if (day.ahead) Modifier.border(1.dp, Color.White.copy(alpha = 0.06f), shape) else Modifier)
                                        .clickable(interactionSource = null, indication = null, enabled = !day.ahead) {
                                            tip = if (tip == day.date) null else day.date
                                        },
                                    Alignment.Center,
                                ) {
                                    BasicText(
                                        day.date.takeLast(2).toInt().toString(),
                                        style = TextStyle(
                                            color = if (day.ahead) Color.White.copy(alpha = 0.22f) else LEVEL_INK[lv],
                                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
                                        ),
                                    )
                                    if (tip == day.date) DayTip(dayTip(day)) { tip = null }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A ring outside the box: [gap] away, [width] thick. */
private fun Modifier.ring(color: Color, gap: Dp, width: Dp, radius: Dp): Modifier = drawBehind {
    val out = gap.toPx() + width.toPx() / 2f
    drawRoundRect(
        color, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2),
        CornerRadius(radius.toPx() + out), style = Stroke(width.toPx()),
    )
}

@Composable
private fun Arrow(icon: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).clickable(interactionSource = null, indication = null, enabled = enabled, onClick = onClick),
        Alignment.Center,
    ) {
        LucideIcon(icon, 16.dp, Color.White.copy(alpha = if (enabled) 0.75f else 0.225f))
    }
}

/** `.rp-yr`: a column per week, months named above, drawn in one canvas. */
@Composable
private fun YearGrid(weeks: List<List<CalendarDay?>>, max: Double, best: String?) {
    if (weeks.isEmpty()) return
    val locale = Locale.getDefault()
    val months = remember(weeks) {
        val named = weeks.mapIndexedNotNull { wi, week ->
            val first = week.firstOrNull { d -> d != null && (d.date.endsWith("-01") || wi == 0) } ?: return@mapIndexedNotNull null
            wi to LocalDate.parse(first.date).format(DateTimeFormatter.ofPattern("MMM", locale))
        }
        if (named.size > 1 && named[1].first - named[0].first < 3) named.drop(1) else named
    }
    var tip by remember(weeks) { mutableStateOf<Pair<Int, Int>?>(null) }
    val time = popClock("${weeks.size}:${weeks.first().firstOrNull { it != null }?.date}", (CELL_MS + weeks.size * 14).toInt())
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 3.dp
        val cell = (maxWidth - gap * (weeks.size - 1)) / weeks.size
        val pitch = cell + gap
        Column {
            Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(16.dp)) {
                months.forEach { (wi, label) ->
                    BasicText(
                        label, Modifier.offset(x = pitch * wi),
                        style = TextStyle(color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp), maxLines = 1, softWrap = false,
                    )
                }
            }
            Box {
                Canvas(
                    Modifier.fillMaxWidth().height(pitch * 7 - gap).pointerInput(weeks) {
                        detectTapGestures { at ->
                            val step = pitch.toPx()
                            val wi = (at.x / step).toInt()
                            val di = (at.y / step).toInt()
                            val day = weeks.getOrNull(wi)?.getOrNull(di)
                            tip = if (day == null || day.ahead || tip == wi to di) null else wi to di
                        }
                    },
                ) {
                    val side = cell.toPx()
                    val step = pitch.toPx()
                    val round = 3.dp.toPx()
                    weeks.forEachIndexed { wi, week ->
                        val p = CellEase.transform(((time.value - wi * 14f) / CELL_MS).coerceIn(0f, 1f))
                        if (p <= 0f) return@forEachIndexed
                        val s = side * (0.6f + 0.4f * p)
                        val radius = CornerRadius(minOf(round, s / 2f))
                        week.forEachIndexed { di, day ->
                            if (day == null) return@forEachIndexed
                            val at = Offset(wi * step + (side - s) / 2f, di * step + (side - s) / 2f)
                            if (day.ahead) {
                                drawRoundRect(Color.White.copy(alpha = 0.06f * p), at, Size(s, s), radius, style = Stroke(1.dp.toPx()))
                            } else {
                                val fill = LEVEL_FILL[level(day, max)]
                                drawRoundRect(fill.copy(alpha = fill.alpha * p), at, Size(s, s), radius)
                            }
                            if (day.date == best) {
                                val out = 0.75.dp.toPx()
                                drawRoundRect(
                                    Best.copy(alpha = p), Offset(at.x - out, at.y - out), Size(s + out * 2, s + out * 2),
                                    CornerRadius(radius.x + out), style = Stroke(1.5.dp.toPx()),
                                )
                            }
                        }
                    }
                }
                tip?.let { (wi, di) ->
                    val day = weeks.getOrNull(wi)?.getOrNull(di)
                    if (day != null) {
                        Box(Modifier.offset(x = pitch * wi, y = pitch * di).size(cell)) { DayTip(dayTip(day)) { tip = null } }
                    }
                }
            }
        }
    }
}
