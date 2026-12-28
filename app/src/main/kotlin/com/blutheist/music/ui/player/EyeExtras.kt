package com.blutheist.music.ui.player

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.audio.SleepTimer
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.RightPanel
import com.blutheist.music.data.ToastKind
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val moon by lazy { path("M42 25.58A18 18 0 1 1 22.42 6A14 14 0 0 0 42 25.58Z") }
private val waves by lazy { listOf(path("M8 12Q4 18 8 24"), path("M40 12Q44 18 40 24")) }
private val micHead by lazy { path("M24 5C31 12 31 22 24 28C17 22 17 12 24 5Z") }
private val micStand by lazy { listOf(path("M14 23Q14 34 24 34Q34 34 34 23"), path("M24 34V42"), path("M18 42H30")) }
private val personBack by lazy { path("M34 27.5C39 28.5 42 32 42 38") }
private val personFront by lazy { path("M8 40C8 32 13 27.5 20 27.5C27 27.5 32 32 32 40") }

private const val SLEEP_MS = 850
private const val LYRICS_MS = 1080
private const val QUEUE_MS = 800
private const val ROOM_MS = 980

private val pen = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/**
 * components/EyeExtras.tsx as the phone shows it: sleep timer, lyrics, queue, room (volume, miniplayer and full screen are
 * hidden there; the lean toward a pointer is mouse-only).
 */
@Composable
fun EyeExtras(container: AppContainer, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val ui = container.ui.state.collectAsStateWithLifecycle()
    val room = container.room.view.collectAsStateWithLifecycle()
    val sleep = container.sleepTimer.state.collectAsStateWithLifecycle()
    val panel by remember { derivedStateOf { ui.value.rightPanel } }
    val lyrics by remember { derivedStateOf { ui.value.lyricsCenter } }
    val roomCode by remember { derivedStateOf { (room.value.state?.get("code") as? JsonPrimitive)?.contentOrNull } }
    val endsAt by remember { derivedStateOf { sleep.value.endsAt } }
    val endOfSong by remember { derivedStateOf { sleep.value.endOfSong } }

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(endsAt) {
        while (endsAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val left = endsAt?.let { SleepTimer.formatLeft(it - now) }
    val status = if (endOfSong) "Stops after this song" else left?.let { "Stops in $it" }

    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var at by remember { mutableStateOf(0f to 0f) }
        val density = LocalDensity.current.density
        ExtraButton(
            status != null,
            if (status != null) "Sleep timer: ${status.lowercase()}" else "Sleep timer",
            SLEEP_MS,
            Modifier.weight(1f).onGloballyPositioned { val p = it.positionInWindow(); at = p.x / density to p.y / density },
            { openSleepMenu(container, status, at.first, at.second) },
        ) { ink, ms -> sleepIcon(ink, ms) }
        if (left != null) {
            BasicText(left, style = TextStyle(color = c.tint.copy(alpha = 0.7f), fontSize = 11.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum"))
        }
        ExtraButton(lyrics, "Lyrics", LYRICS_MS, Modifier.weight(1f), { container.ui.toggleLyrics() }) { ink, ms -> lyricsIcon(ink, ms) }
        ExtraButton(panel == RightPanel.QUEUE, "Queue", QUEUE_MS, Modifier.weight(1f), { container.ui.toggleQueue() }) { ink, ms -> queueIcon(ink, ms) }
        ExtraButton(
            panel == RightPanel.ROOM || roomCode != null, roomCode?.let { "Room $it" } ?: "Room", ROOM_MS, Modifier.weight(1f),
            { container.ui.toggleRoom() },
        ) { ink, ms -> roomIcon(ink, ms) }
    }
}

private fun openSleepMenu(container: AppContainer, status: String?, x: Float, y: Float) {
    val ui = container.ui
    val timer = container.sleepTimer
    fun start(minutes: Int, label: String) {
        timer.start(minutes.toDouble())
        ui.toast("Music stops in $label")
    }
    fun preset(minutes: Int, label: String) = MenuItem(label = label, action = { start(minutes, label) })
    val items = mutableListOf(
        MenuItem(label = status ?: "Sleep timer", header = true),
        preset(5, "5 minutes"),
        preset(15, "15 minutes"),
        preset(30, "30 minutes"),
        preset(45, "45 minutes"),
        preset(60, "1 hour"),
        preset(120, "2 hours"),
        MenuItem(label = "End of this song", action = {
            timer.startEndOfSong()
            ui.toast("Music stops after this song")
        }),
        MenuItem(label = "Custom", action = {
            ui.openDialog(
                DialogRequest(
                    title = "Sleep timer",
                    body = "Stop the music after how long? Minutes, or hours and minutes like 1:30 — up to 12 hours.",
                    initialValue = "60",
                    placeholder = "Minutes",
                    confirmLabel = "Start",
                ) { value ->
                    val minutes = SleepTimer.parseMinutes(value)
                    if (minutes == null || minutes < 1 || minutes > SleepTimer.MAX_MINUTES) {
                        ui.toast("Enter a time from 1 minute to 12 hours", ToastKind.ERROR)
                    } else {
                        start(minutes, SleepTimer.formatLeft(minutes * 60_000L))
                    }
                },
            )
        }),
    )
    if (status != null) items.add(MenuItem(label = "Turn off", separatorBefore = true, action = { timer.cancel() }))
    ui.openContextMenu(x, y, items, above = true)
}

/** A phone extras tile: 50 high, inverted while its thing is on. [icon] draws in a 48 x 48 box; `ms` runs while its effect plays. */
@Composable
private fun ExtraButton(
    on: Boolean, label: String, duration: Int, modifier: Modifier, onClick: () -> Unit, icon: DrawScope.(Color, Float) -> Unit,
) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val scope = rememberCoroutineScope()
    val clock = remember { Animatable(duration.toFloat()) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.94f else 1f, tween(150, easing = Ease), label = "ex-press")
    val fill by animateColorAsState(
        if (on) c.inkHi else if (light) Color.Black.copy(alpha = 0.13f) else c.tint.copy(alpha = 0.08f), tween(200, easing = Ease), label = "ex-fill",
    )
    val ink by animateColorAsState(
        if (on) c.onPrimary else if (light) c.inkHi else c.tint.copy(alpha = 0.8f), tween(200, easing = Ease), label = "ex-ink",
    )
    val edge = if (on) Color.Transparent else if (light) Color.Black.copy(alpha = 0.1f) else c.tint.copy(alpha = 0.07f)
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .height(50.dp)
            .graphicsLayer { scaleX = press; scaleY = press }
            .background(fill, shape)
            .border(1.dp, edge, shape)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button) {
                scope.launch { clock.snapTo(0f); clock.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing)) }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(23.dp)) {
            val ms = clock.value
            scale(size.width / 48f, size.height / 48f, Offset.Zero) { icon(ink, ms) }
        }
    }
}

/** the effect's progress through its own easing, or null outside it */
private fun eased(ms: Float, delay: Int, duration: Int) = part(ms, delay, duration)?.let { FxEase.transform(it) }

private fun DrawScope.sleepIcon(ink: Color, ms: Float) {
    val p = eased(ms, 0, SLEEP_MS)
    val at = floatArrayOf(0f, 0.35f, 0.7f, 1f)
    val turn = if (p == null) 0f else frames(p, at, 0f, -32f, 8f, 0f)
    val k = if (p == null) 1f else frames(p, at, 1f, 1.1f, 0.97f, 1f)
    val centre = Offset(24f, 24f)
    rotate(turn, centre) { scale(k, k, centre) { drawPath(moon, ink, style = pen) } }
    translate(37f, 11f) { scale(0.75f, 0.75f, Offset.Zero) { spinningStar(ink, 0f, 0f, part(ms, 120, 620)) } }
}

private fun DrawScope.lyricsIcon(ink: Color, ms: Float) {
    waves.forEachIndexed { i, wave ->
        val t = part(ms, i * 130, 950)
        if (t == null) {
            drawPath(wave, ink, style = pen)
        } else {
            val p = EaseOut.transform(t)
            val at = floatArrayOf(0f, 0.5f, 1f)
            val drawn = frames(p, at, 0f, 1f, 1f).coerceIn(0f, 1f)
            val measure = PathMeasure()
            val segment = Path()
            measure.setPath(wave, false)
            measure.getSegment(0f, measure.length * drawn, segment, true)
            drawPath(segment, ink, alpha = frames(p, at, 1f, 1f, 0f).coerceIn(0f, 1f), style = pen)
        }
    }
    val p = eased(ms, 0, 650)
    val k = if (p == null) 1f else frames(p, floatArrayOf(0f, 0.3f, 0.6f, 1f), 1f, 1.25f, 0.94f, 1f)
    scale(k, k, Offset(24f, 16.5f)) { drawPath(micHead, ink, style = pen) }
    for (s in micStand) drawPath(s, ink, style = pen)
}

private fun DrawScope.queueIcon(ink: Color, ms: Float) {
    val p = part(ms, 0, QUEUE_MS)?.let { EaseInOut.transform(it) } ?: 0f
    val swing = frames(p, Even3, 0f, 1f, 0f)
    fun line(y: Float, to: Float) = drawLine(ink, Offset(10f, y), Offset(to, y), 2.4f, StrokeCap.Round)
    translate(0f, 20f * swing) { line(14f, 38f) }
    translate(-3f * swing, 0f) { scale(1f - 0.25f * swing, 1f, Offset(24f, 24f)) { line(24f, 38f) } }
    translate(0f, -20f * swing) {
        line(34f, 24f)
        translate(34f, 34f) { scale(0.8f, 0.8f, Offset.Zero) { drawPath(star, ink) } }
    }
}

private fun DrawScope.roomIcon(ink: Color, ms: Float) {
    translate(-1f, 0f) {
        val b = eased(ms, 120, 600)
        val shift = if (b == null) 0f else 6f * (1f - b)
        val alpha = if (b == null) 0.6f else (0.2f + 0.4f * b).coerceIn(0f, 1f)
        translate(shift, 0f) {
            drawCircle(ink, 4.5f, Offset(35f, 17f), alpha = alpha, style = pen)
            drawPath(personBack, ink, alpha = alpha, style = pen)
        }
        val f = eased(ms, 0, 700)
        val at = floatArrayOf(0f, 0.35f, 0.65f, 1f)
        val dy = if (f == null) 0f else frames(f, at, 0f, -7f, 1f, 0f)
        val k = if (f == null) 1f else frames(f, at, 1f, 1.08f, 0.96f, 1f)
        translate(0f, dy) {
            scale(k, k, Offset(20f, 26f)) {
                drawCircle(ink, 5.5f, Offset(20f, 18f), style = pen)
                drawPath(personFront, ink, style = pen)
            }
        }
    }
    listOf(Triple(40f, 7f, 0.6f), Triple(8f, 8f, 0.7f)).forEachIndexed { i, (x, y, size) ->
        val p = eased(ms, 150 + i * 130, 700) ?: return@forEachIndexed
        val turn = frames(p, Even3, 0f, 180f, 360f)
        val k = size * frames(p, Even3, 0.2f, 1.7f, 0.4f)
        translate(x, y) {
            rotate(turn, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(star, ink, alpha = frames(p, Even3, 0f, 1f, 0f).coerceIn(0f, 1f)) } }
        }
    }
}
