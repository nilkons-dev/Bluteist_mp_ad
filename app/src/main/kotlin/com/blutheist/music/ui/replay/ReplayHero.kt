package com.blutheist.music.ui.replay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.replay.ReplayData
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.ReplayPeriod
import com.blutheist.music.replay.periodLabel
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.DarkColors
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.text.NumberFormat
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val RecordEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val QuartOut = Easing { k -> 1f - (1f - k) * (1f - k) * (1f - k) * (1f - k) }
private val HeroBase = Color(0xFF0E0E11)

/**
 * `Hero` of views/ReplayView.tsx: minutes listened, Play and Share, and the record of the period (top song on
 * its label), turning while the Replay plays. A dark island in both themes.
 */
@Composable
fun ReplayHero(
    container: AppContainer,
    data: ReplayData,
    period: ReplayPeriod,
    photos: Map<String, String>,
    onPlay: () -> Unit,
) {
    var sharing by remember(period) { mutableStateOf(false) }
    // the same words as the header, for the shared card
    val label = periodLabel(period.id, data.months.firstOrNull(), LocalDate.now())
    val song = data.tracks.firstOrNull()?.thumb
    val sleeve = data.albums.firstOrNull()?.thumb?.ifEmpty { null }
    val colors = replayColors(container, song)
    val spinning by remember {
        container.player.state.map { it.playing && it.playingFrom == "__replay__" }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(false)
    val still = LocalAppearance.current.reduceMotion
    val shape = RoundedCornerShape(26.dp)

    val wash = replayWash(container, song)
    val fade = washFade(wash, still)
    val grain = remember { grainBrush() }

    CompositionLocalProvider(LocalColors provides DarkColors, LocalAppearance provides LocalAppearance.current.copy(dark = true)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // the original's container queries measure inside the 40 px sides
            val room = maxWidth - 80.dp
            // the art box of `.rp-art`, which the glow follows
            val art = when {
                room > 660.dp -> (room * 0.42f).coerceIn(260.dp, 430.dp).let { it to it * (28f / 43f) }
                room > 400.dp -> (room * 0.36f).coerceIn(160.dp, 236.dp).let { it to it }
                else -> null
            }
            val backdrop = Modifier.fillMaxWidth().clip(shape).background(HeroBase)
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            0f to colors[0].copy(alpha = 0.55f), 0.65f to colors[0].copy(alpha = 0f),
                            center = Offset(size.width, 0f), radius = size.width * 1.2f,
                        ),
                    )
                    if (wash != null && art != null) {
                        val w = art.first.toPx()
                        val centre = Offset(size.width - 40.dp.toPx() - w / 2f, size.height / 2f + 2.dp.toPx())
                        drawWash(wash, centre, Size(w, art.second.toPx()), fade.value)
                    }
                    drawShade(grain)
                }
                .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
            val words: @Composable (Modifier) -> Unit = { m -> Words(data, m, onPlay) { sharing = true } }
            Box(backdrop.padding(start = 40.dp, end = 40.dp, top = 36.dp, bottom = 32.dp)) {
                // at 400 and less the words keep the hero: no record (the original hides it)
                if (room > 400.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        words(Modifier.weight(1f))
                        if (room > 660.dp) {
                            val width = (room * 0.42f).coerceIn(260.dp, 430.dp)
                            SleeveAndRecord(width, sleeve, song, colors[0], spinning, still)
                        } else {
                            HeroRecord((room * 0.36f).coerceIn(160.dp, 236.dp), song, colors[0], spinning, still, fromSleeve = false)
                        }
                    }
                } else {
                    words(Modifier.fillMaxWidth())
                }
            }
        }
    }
    if (sharing) ReplayShareSheet(container, data, period, label, photos) { sharing = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Words(data: ReplayData, modifier: Modifier, onPlay: () -> Unit, onShare: () -> Unit) {
    val still = LocalAppearance.current.reduceMotion
    val minutes = Math.round(data.totalMs / 60000).toInt()
    var done by rememberSaveable { mutableStateOf(false) }
    val count = remember { Animatable(if (still || done) 1f else 0f) }
    LaunchedEffect(still) {
        done = true
        if (still) count.snapTo(1f) else count.animateTo(1f, tween(1100, easing = QuartOut))
    }
    val shown by remember(minutes) { derivedStateOf { (minutes * count.value).roundToInt() } }
    val days = remember(data) { ReplayFormat.streaks(data.days).active }
    val plays = data.plays.toLong()
    Column(modifier) {
        BasicText("Minutes listened", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
        BasicText(
            NumberFormat.getIntegerInstance().format(shown), Modifier.padding(top = 18.dp),
            style = TextStyle(
                color = Color.White, fontSize = 60.sp, lineHeight = 60.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.045).em, fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
        BasicText(
            "${NumberFormat.getIntegerInstance().format(plays)} ${if (plays == 1L) "play" else "plays"} · $days ${if (days == 1) "day" else "days"} of listening",
            Modifier.padding(top = 16.dp),
            style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp),
        )
        FlowRow(Modifier.padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Play your Replay", onPlay, variant = BtnVariant.WHITE, icon = "Play")
            Btn("Share", onShare, variant = BtnVariant.GLASS, icon = "Share2")
        }
    }
}

/** Wide screens: the top album's sleeve, the record sliding out of it (`.rp-art`, 43 : 28). */
@Composable
private fun SleeveAndRecord(width: Dp, sleeve: String?, song: String?, tint: Color, spinning: Boolean, still: Boolean) {
    if (sleeve == null) {
        Box(Modifier.size(width, width * (28f / 43f))) {
            Box(Modifier.offset(x = width * 0.174f)) { HeroRecord(width * 0.651f, song, tint, spinning, still, fromSleeve = false) }
        }
        return
    }
    var done by rememberSaveable { mutableStateOf(false) }
    val enter = remember { Animatable(if (still || done) 1f else 0f) }
    LaunchedEffect(still) {
        done = true
        if (still) enter.snapTo(1f) else enter.animateTo(1f, tween(700, easing = RecordEase))
    }
    val side = width * 0.651f
    Box(Modifier.size(width, width * (28f / 43f))) {
        Box(Modifier.offset(x = width * 0.326f)) { HeroRecord(side, song, tint, spinning, still, fromSleeve = true) }
        Box(
            Modifier.size(side)
                .graphicsLayer {
                    val p = enter.value
                    alpha = p
                    rotationZ = -4f - 5f * (1f - p)
                    translationY = 14.dp.toPx() * (1f - p)
                }
                .cssShadow(Color.Black.copy(alpha = 0.55f), 54.dp, 26.dp, 10.dp),
        ) {
            Artwork(sleeve, Modifier.fillMaxSize(), radius = 10.dp)
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(10.dp)))
        }
    }
}

/** `.rp-record`: tinted grooves and the song on the label; it turns once every 6 s and holds its angle when stopped. */
@Composable
private fun HeroRecord(side: Dp, song: String?, tint: Color, spinning: Boolean, still: Boolean, fromSleeve: Boolean) {
    var done by rememberSaveable { mutableStateOf(false) }
    val enter = remember { Animatable(if (still || done) 1f else 0f) }
    LaunchedEffect(still) {
        done = true
        if (still) enter.snapTo(1f) else enter.animateTo(1f, tween(1200, 150, RecordEase))
    }
    var angle by rememberSaveable { mutableFloatStateOf(0f) }
    LaunchedEffect(spinning, still) {
        if (!spinning || still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            angle = (angle + (now - last) / 1_000_000_000f * 60f) % 360f
            last = now
        }
    }
    Box(
        Modifier.size(side)
            .graphicsLayer {
                val rest = 1f - enter.value
                if (fromSleeve) {
                    translationX = -size.width * 0.5f * rest
                    rotationZ = -150f * rest
                } else {
                    alpha = enter.value
                    rotationZ = -120f * rest
                    scaleX = 1f - 0.1f * rest
                    scaleY = 1f - 0.1f * rest
                }
            }
            .cssShadow(Color.Black.copy(alpha = 0.55f), 54.dp, 26.dp, side / 2),
    ) {
        // the angle is read in the layer, so a turn redraws nothing
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }, Alignment.Center) {
            val dark = lerp(Color(0xFF0E0E10), tint, 0.08f)
            val light = lerp(Color(0xFF19191C), tint, 0.16f)
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(dark, r)
                val step = 1.5.dp.toPx()
                var ring = step * 1.5f
                while (ring + step / 2f <= r) {
                    drawCircle(light, ring, style = Stroke(step))
                    ring += step * 2f
                }
                rotate(110f) {
                    drawCircle(
                        Brush.sweepGradient(
                            0f to Color.White.copy(alpha = 0.17f), 0.14f to Color.White.copy(alpha = 0f),
                            0.48f to Color.White.copy(alpha = 0f), 0.62f to Color.White.copy(alpha = 0.1f),
                            0.80f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f),
                        ),
                        r,
                    )
                }
                drawCircle(Color.Black.copy(alpha = 0.25f), r - 5.dp.toPx(), style = Stroke(10.dp.toPx()))
                drawCircle(Color.White.copy(alpha = 0.08f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
            val face = side * 0.34f
            Box(Modifier.size(face + 6.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape), Alignment.Center) {
                Artwork(song, Modifier.size(face).clip(CircleShape), radius = face / 2)
            }
            Box(Modifier.size(face * 0.09f).background(Color(0xFF050505), CircleShape))
        }
    }
}
