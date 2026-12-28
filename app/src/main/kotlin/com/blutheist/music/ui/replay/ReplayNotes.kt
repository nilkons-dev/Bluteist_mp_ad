package com.blutheist.music.ui.replay

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.replay.ReplayArtist
import com.blutheist.music.replay.ReplayData
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.monotoneSegments
import com.blutheist.music.replay.skyAt
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CardBase = Color(0xFF121214)
private val PhotoBase = Color(0xFF141416)
private val SweepEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val PinEase = CubicBezierEasing(0.34f, 1.45f, 0.64f, 1f)

/** `toLocaleTimeString(undefined, { hour: "numeric" })`. */
private fun hourLabel(hour: Int): String {
    val locale = Locale.getDefault()
    return LocalTime.of(hour, 0).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "j"), locale))
}

/** `LinerNotes` of views/ReplayView.tsx: the top artist's card and the "Your hour" card, one column on a phone. */
@Composable
fun LinerNotes(
    container: AppContainer,
    data: ReplayData,
    artist: ReplayArtist?,
    photo: String?,
    onOpenArtist: (String) -> Unit,
) {
    val hour = remember(data) { ReplayFormat.peakHour(data.hours) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (artist != null) ArtistCard(container, artist, photo, onOpenArtist)
        if (hour != null) HourCard(data.hours, hour)
    }
}

@Composable
private fun NoteCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 200.dp).clip(shape).then(modifier)
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            .padding(horizontal = 24.dp, vertical = 22.dp),
        content = content,
    )
}

@Composable
private fun Eyebrow(text: String) {
    BasicText(text, style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
}

private val Small = TextStyle(color = Color.White.copy(alpha = 0.75f), fontSize = 13.5.sp)

@Composable
private fun ArtistCard(container: AppContainer, artist: ReplayArtist, photo: String?, onOpen: (String) -> Unit) {
    val colors = replayColors(container, photo)
    val look = if (photo.isNullOrEmpty()) {
        Modifier.background(CardBase).drawBehind { drawRect(cardWash(colors[0], size.width, size.height)) }
    } else {
        // their colour glowing behind the portrait, low on the left
        Modifier.background(PhotoBase).drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(colors[0].copy(alpha = 0.7f), Color.Transparent),
                    center = Offset(size.width * 0.25f, size.height * 0.85f), radius = size.width * 0.55f,
                ),
            )
        }
    }
    Box(Modifier.slideUpOnce(60).clickable(interactionSource = null, indication = null) { onOpen(artist.name) }) {
        NoteCard(look) {
            Eyebrow("Top artist")
            Row(
                Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.size(108.dp).cssShadow(Color.Black.copy(alpha = 0.75f), 64.dp, 24.dp, 54.dp, (-16).dp)) {
                    Artwork(photo, Modifier.size(108.dp).clip(CircleShape), radius = 54.dp)
                }
                Column(Modifier.weight(1f)) {
                    FitLines(
                        artist.name,
                        TextStyle(
                            color = Color.White, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.02).em,
                        ),
                    )
                    val plays = artist.plays.toLong()
                    BasicText("${ReplayFormat.fmtHours(artist.ms)} · $plays ${if (plays == 1L) "play" else "plays"}", Modifier.padding(top = 6.dp), style = Small)
                }
            }
        }
    }
}

/** `linear-gradient(155deg, c .55, c .1 72%)`. */
private fun cardWash(color: Color, width: Float, height: Float): Brush = Brush.linearGradient(
    0f to color.copy(alpha = 0.55f), 0.72f to color.copy(alpha = 0.1f),
    start = Offset(width * 0.3f, 0f), end = Offset(width * 0.7f, height),
)

@Composable
private fun HourCard(hours: List<Double>, peak: Int) {
    val sky = Color(0xFF000000 or skyAt(peak).toLong())
    val total = hours.sum()
    val percent = Math.round(hours[peak] / total.coerceAtLeast(1.0) * 100).coerceAtLeast(1)
    Box(Modifier.slideUpOnce(120)) {
        NoteCard(Modifier.background(CardBase).drawBehind { drawRect(cardWash(sky, size.width, size.height)) }) {
            Eyebrow("Your hour")
            BasicText(
                hourLabel(peak), Modifier.padding(top = 12.dp),
                style = TextStyle(color = Color.White, fontSize = 30.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
            )
            BasicText("$percent% of all your listening", Modifier.padding(top = 8.dp), style = Small)
            DayCurve(hours, peak, sky)
        }
    }
}

/** Your day, midnight to midnight: it sweeps in, then your hour is pinned on it. */
@Composable
private fun DayCurve(hours: List<Double>, peak: Int, sky: Color) {
    val still = LocalAppearance.current.reduceMotion
    var done by rememberSaveable { mutableStateOf(false) }
    // milliseconds since the card appeared: sweep 250..1350, drop line 1100..1500, pin 1100..1550
    val time = remember { Animatable(if (still || done) 1550f else 0f) }
    LaunchedEffect(still) {
        done = true
        if (still) time.snapTo(1550f) else time.animateTo(1550f, tween(((1550f - time.value)).toInt(), easing = LinearEasing))
    }
    val max = hours.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    // in the original's 240 x 64 box
    val ys = remember(hours) { DoubleArray(hours.size) { 63.0 - hours[it] / max * 55.0 } }
    val segments = remember(hours) { monotoneSegments(ys, 5.0, 10.0, 1.0, 63.0) }
    Canvas(Modifier.fillMaxWidth().padding(top = 20.dp).height(64.dp)) {
        if (ys.size != 24) return@Canvas
        val sx = size.width / 240f
        val sy = size.height / 64f
        val line = Path()
        line.moveTo(0f, ys[0].toFloat() * sy)
        line.lineTo(5f * sx, ys[0].toFloat() * sy)
        segments.forEach {
            line.cubicTo(
                it[0].toFloat() * sx, it[1].toFloat() * sy, it[2].toFloat() * sx, it[3].toFloat() * sy,
                it[4].toFloat() * sx, it[5].toFloat() * sy,
            )
        }
        line.lineTo(size.width, ys[23].toFloat() * sy)
        val area = Path()
        area.addPath(line)
        area.lineTo(size.width, size.height)
        area.lineTo(0f, size.height)
        area.close()
        val sweep = SweepEase.transform(((time.value - 250f) / 1100f).coerceIn(0f, 1f))
        clipRect(left = -8.dp.toPx(), top = -8.dp.toPx(), right = if (sweep >= 1f) size.width + 8.dp.toPx() else size.width * sweep, bottom = size.height + 8.dp.toPx()) {
            drawPath(area, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.Transparent), 0f, size.height))
            drawPath(line, Color.White.copy(alpha = 0.9f), style = Stroke(2.dp.toPx()))
        }
        val at = Offset((5f + peak * 10f) * sx, ys[peak].toFloat() * sy)
        val drop = ((time.value - 1100f) / 400f).coerceIn(0f, 1f)
        if (drop > 0f) {
            drawLine(
                Color.White.copy(alpha = 0.4f * drop), at, Offset(at.x, size.height), 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
        }
        val pin = ((time.value - 1100f) / 450f).coerceIn(0f, 1f)
        if (pin > 0f) {
            val k = PinEase.transform(pin)
            drawCircle(sky.copy(alpha = 0.6f), 9.dp.toPx() * k, at)
            drawCircle(Color.White, 5.dp.toPx() * k, at)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp).height(16.dp)) {
        val width = maxWidth
        listOf(0, 6, 12, 18).forEach { h ->
            // centred under its hour, except midnight which starts at the edge
            val place = if (h == 0) Modifier else Modifier.offset(x = width * ((h + 0.5f) / 24f) - 24.dp).width(48.dp)
            Box(place, Alignment.TopCenter) {
                BasicText(hourLabel(h), style = TextStyle(color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
            }
        }
    }
}
