package com.blutheist.music.ui.shell

import com.blutheist.music.util.runQuietly
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.UpdateStatus
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.replay.DayMs
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private val Spring = CubicBezierEasing(0.34f, 1.45f, 0.64f, 1f)
private val DaysJson = Json { ignoreUnknownKeys = true }

/** A pill that presses to 0.97 and pops in from [from]. */
@Composable
private fun Chip(label: String, height: Dp, modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.97f else 1f, tween(250, easing = Spring), label = "chip")
    Row(
        Modifier.height(height).scale(press).clip(CircleShape).then(modifier).semantics { contentDescription = label }
            .clickable(source, indication = null, onClick = onClick).padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        content = content,
    )
}

/** components/Streak.tsx: days in a row with music; music playing now counts today. A tap opens Replay. */
@Composable
fun StreakChip(container: AppContainer) {
    val c = LocalColors.current
    val player by container.player.state.collectAsStateWithLifecycle()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val listening = player.playing && player.current()?.episode != true
    var days by remember { mutableStateOf<List<DayMs>?>(null) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val owner = LocalLifecycleOwner.current
    // read again when music starts or stops, when the app comes back, and when the day turns
    LaunchedEffect(listening, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        (container.stats.summary("all")["days"] as JsonArray).map { DaysJson.decodeFromJsonElement(DayMs.serializer(), it) }
                    }.getOrNull()
                }?.let { days = it }
                val now = LocalDateTime.now()
                today = now.toLocalDate()
                delay(Duration.between(now, today.plusDays(1).atTime(0, 0, 5)).toMillis())
            }
        }
    }
    val list = days ?: return
    val n = remember(list, listening, today) {
        ReplayFormat.streakNow(if (listening) list + DayMs(today.toString(), 1.0) else list, today).current
    }
    val words = "$n ${if (n == 1) "day" else "days"}"
    Chip(
        "Listening streak: $words. Open Encore", 36.dp,
        Modifier.background(Brush.verticalGradient(listOf(c.tint.copy(alpha = 0.07f), c.tint.copy(alpha = 0.02f))))
            .border(1.dp, c.tint.copy(alpha = if (n > 0) 0.12f else 0.07f), CircleShape),
        { container.ui.navigate(View(ViewName.REPLAY)) },
    ) {
        FireMark(n > 0, settings.reduceAnimation)
        key(n) {
            val enter = remember { Animatable(if (settings.reduceAnimation) 1f else 0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(450, easing = Spring)) }
            BasicText(
                words,
                Modifier.graphicsLayer {
                    alpha = enter.value.coerceIn(0f, 1f); translationY = 4.dp.toPx() * (1f - enter.value)
                    scaleX = 0.8f + 0.2f * enter.value; scaleY = scaleX
                },
                TextStyle(color = c.inkHi.copy(alpha = if (n > 0) 1f else 0.6f), fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = 0.01.em, fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

private fun path(d: String) = PathParser().parsePathString(d).toPath()

private val Outer = listOf(
    "M20 46C10 46 5 39 5 31C5 24 9 20 12 15C12.5 19 14 21 15.5 21.5C15 14 17 8 21 2C22 9 26 12 27.5 17C28.5 15 30 13.5 31 11C34 18 35 25 35 31C35 39 30 46 20 46Z",
    "M20 46C10 46 5 39 5 31C5 24 8.5 20.5 10.5 16C11.5 19.5 13.5 21.5 15 22C14 14.5 16 8.5 19 3C21 9.5 25.5 12.5 27 17.5C28.5 15.5 30.5 14 32.5 12C35 19 35 25.5 35 31C35 39 30 46 20 46Z",
    "M20 46C10 46 5 39 5 31C5 24.5 9.5 19.5 13 14C13.5 18.5 15 20.5 16.5 21C16.5 13.5 19 7.5 23 3C23.5 9.5 26.5 12.5 28 16.5C29 14.5 29.5 12.5 30 10C33.5 17.5 35 24.5 35 31C35 39 30 46 20 46Z",
)
private val Inner = listOf(
    "M20 44C13.5 44 10.5 39.5 10.5 34C10.5 28 15 25 18 19C18.5 23 20 25 21.5 25.5C22.5 22 24 20.5 25 19C28 24 29.5 28.5 29.5 33.5C29.5 39.5 26 44 20 44Z",
    "M20 44C13.5 44 10.5 39.5 10.5 34C10.5 28.5 14 25.5 16.5 20C17.5 23.5 19 25.5 20.5 26C22 22.5 24 21 26 19.5C28.5 24.5 29.5 29 29.5 33.5C29.5 39.5 26 44 20 44Z",
    "M20 44C13.5 44 10.5 39.5 10.5 34C10.5 27.5 15.5 24.5 19 18C19.5 22.5 21 24.5 22.5 25C23.5 21.5 24.5 20 24.5 18.5C27.5 23.5 29.5 28 29.5 33.5C29.5 39.5 26 44 20 44Z",
)
private const val CORE = "M20 42C16.5 42 15 39.5 15 37C15 33.5 17.5 31 20 27C22.5 31 25 33.5 25 37C25 39.5 23.5 42 20 42Z"
private const val BIG_STAR = "M0 -3.2L0.9 -0.9L3.2 0L0.9 0.9L0 3.2L-0.9 0.9L-3.2 0L-0.9 -0.9Z"
private const val SMALL_STAR = "M0 -2.6L0.75 -0.75L2.6 0L0.75 0.75L0 2.6L-0.75 0.75L-2.6 0L-0.75 -0.75Z"

/** CSS keyframes: [e] eases each segment. */
private fun keys(p: Float, e: Easing, vararg k: Pair<Float, Float>): Float {
    val i = (1 until k.size).firstOrNull { p <= k[it].first } ?: (k.size - 1)
    val (a, x) = k[i - 1]
    val (b, y) = k[i]
    return x + (y - x) * e.transform(((p - a) / (b - a)).coerceIn(0f, 1f))
}

/** `.fire`: pops alight, rocks, boils between three cels and throws sparks. Unlit = flat grey; reduced = lit and still. */
@Composable
fun FireMark(lit: Boolean, reduce: Boolean, modifier: Modifier = Modifier.size(22.dp, 27.dp)) {
    val dark = LocalAppearance.current.dark
    val time = remember { mutableFloatStateOf(0f) }
    val moving = lit && !reduce
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) withFrameNanos { time.floatValue = (it - start) / 1e9f }
    }
    val outer = remember { Outer.map(::path) }
    val inner = remember { Inner.map(::path) }
    val core = remember { path(CORE) }
    val stars = remember { listOf(path(BIG_STAR), path(SMALL_STAR)) }
    Canvas(modifier) {
        val t = time.floatValue
        val light = if (dark) Color(0xFFF4F4F5) else Color(0xFF1B1B1F)
        val heart = if (dark) Color(0xFF141416) else Color(0xFFFAF7F0)
        if (moving) {
            val p = ((t - 0.55f) / 0.6f).coerceIn(0f, 1f)
            val e = CubicBezierEasing(0f, 0f, 0.58f, 1f).transform(p)
            val k = 0.3f + 1.4f * e
            val ring = if (dark) Color.White.copy(alpha = 0.85f) else Color(0xFF111113).copy(alpha = 0.6f)
            drawCircle(ring.copy(alpha = ring.alpha * 0.9f * (1f - e)), 12.dp.toPx() * k,
                Offset(size.width / 2, size.height * 0.62f), style = Stroke(2.dp.toPx() * k))
        }
        val unit = size.width / 40f
        translate(top = (size.height - 48f * unit) / 2) {
            scale(unit, pivot = Offset.Zero) {
                var sx = 1f
                var sy = 1f
                var turn = 0f
                if (moving && t < 1.1f) {
                    val p = ((t - 0.4f) / 0.7f).coerceIn(0f, 1f)
                    val e = CubicBezierEasing(0.3f, 1.4f, 0.5f, 1f)
                    sx = keys(p, e, 0f to 0f, .4f to 1.25f, .62f to .86f, .8f to 1.06f, 1f to 1f)
                    sy = keys(p, e, 0f to 0f, .4f to .78f, .62f to 1.2f, .8f to .95f, 1f to 1f)
                } else if (moving) {
                    val p = ((t - 1.1f) % 1.3f) / 1.3f
                    turn = keys(p, EaseInOut, 0f to 0f, .25f to -6f, .75f to 6f, 1f to 0f)
                    sx = keys(p, EaseInOut, 0f to 1f, .25f to 1.03f, .75f to .97f, 1f to 1f)
                    sy = keys(p, EaseInOut, 0f to 1f, .25f to .97f, .75f to 1.04f, 1f to 1f)
                }
                fun cel(from: Float) = if (moving && t > from) (((t - from) % 0.48f) / 0.16f).toInt().coerceIn(0, 2) else 0
                withTransform({
                    rotate(turn, Offset(20f, 46f))
                    scale(sx, sy, Offset(20f, 46f))
                }) {
                    if (!lit) drawPath(outer[0], if (dark) Color.White.copy(alpha = 0.24f) else Color(0xFF111113).copy(alpha = 0.28f))
                    else {
                        drawPath(outer[cel(1.1f)], light)
                        drawPath(inner[cel(1.26f)], heart)
                        var bob = 0f
                        if (moving && t > 1.1f) {
                            val x = (t - 1.1f) / 0.32f
                            val f = x % 2f
                            bob = EaseInOut.transform(if (f <= 1f) f else 2f - f)
                        }
                        scale(1f - 0.08f * bob, 1f + 0.12f * bob, Offset(20f, 42f)) { drawPath(core, light) }
                        rotate(-18f, Offset(11.5f, 31f)) {
                            drawOval(heart.copy(alpha = if (dark) 0.22f else 0.35f), Offset(9.8f, 27.8f), Size(3.4f, 6.4f))
                        }
                    }
                }
                if (moving) listOf(Triple(13f to 9f, -7f, 1.3f), Triple(28f to 7f, 7f, 2.1f), Triple(21f to 4f, 2f, 2.9f))
                    .forEachIndexed { i, (at, drift, after) ->
                        if (t < after) return@forEachIndexed
                        val p = ((t - after) % 2.4f) / 2.4f
                        val out = CubicBezierEasing(0f, 0f, 0.58f, 1f)
                        val alpha = keys(p, out, 0f to 0f, .12f to 1f, .45f to 0f, 1f to 0f)
                        val dx = keys(p, out, 0f to 0f, .12f to drift * .3f, .45f to drift, 1f to drift)
                        val dy = keys(p, out, 0f to 0f, .12f to -3f, .45f to -12f, 1f to -12f)
                        val s = keys(p, out, 0f to .2f, .12f to 1.1f, .45f to .3f, 1f to .3f)
                        val r = keys(p, out, 0f to 0f, .12f to 30f, .45f to 110f, 1f to 110f)
                        val color = (if (dark) Color.White else light).copy(alpha = alpha)
                        withTransform({
                            translate(at.first + dx, at.second + dy)
                            rotate(r, Offset.Zero)
                            scale(s, s, Offset.Zero)
                        }) { if (i < 2) drawPath(stars[i], color) else drawCircle(color, 1.6f, Offset.Zero) }
                    }
            }
        }
    }
}

/** TopBar.tsx UpdateChip: only while there is a newer version (never, while updates are off). */
@Composable
fun UpdateChip(container: AppContainer) {
    val u by container.updater.state.collectAsStateWithLifecycle()
    val version = u.version ?: return
    if (u.status == UpdateStatus.Current) return
    val context = LocalContext.current
    val c = LocalColors.current
    val label = when (u.status) {
        UpdateStatus.Downloading -> "Updating ${u.percent ?: 0}%"
        UpdateStatus.Ready -> "Restart to update"
        else -> "Update"
    }
    Chip("$label: Blutheist $version", 32.dp, Modifier.background(c.accent), {
        val page = if (u.status == UpdateStatus.Available) container.updater.installUpdate() else null
        if (page != null) runQuietly { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
        else container.ui.openSettings("about")
    }) {
        LucideIcon(if (u.status == UpdateStatus.Ready) "RotateCw" else "ArrowDownToLine", 16.dp, Color.Black, strokeWidth = 2.5f)
        BasicText(label, style = TextStyle(color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}
