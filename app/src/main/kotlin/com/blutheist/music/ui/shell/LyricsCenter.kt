package com.blutheist.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.LyricsResult
import com.blutheist.music.lyrics.LyricsText
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors

private class Lookup(val result: LyricsResult?, val loading: Boolean)

/** components/LyricsCenter.tsx: the lyrics in the page area, over a flat tint of the cover's colours. */
@Composable
fun LyricsCenter(container: AppContainer, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val player = container.player.state.collectAsStateWithLifecycle()
    val track by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index) } }
    val thumb = track?.thumb
    // always the dark reading, as the original asks for it
    val palette by produceState(remember { container.coverColors.initial(thumb, false) }, thumb) {
        container.coverColors.palettes(thumb, false).collect { value = it }
    }
    var touched by remember { mutableStateOf(false) } // hover sticks after a tap on the phone
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(200, easing = LinearOutSlowInEasing)) }

    Box(
        modifier
            .graphicsLayer { alpha = enter.value }
            .background(Color(palette.background))
            .drawBehind {
                // two soft blobs on a box 10% larger than the pane (CSS ellipses)
                val w = size.width * 1.2f
                val h = size.height * 1.2f
                fun blob(cx: Float, cy: Float, rx: Float, ry: Float, color: Color, stop: Float) {
                    val centre = Offset(-size.width * 0.1f + w * cx, -size.height * 0.1f + h * cy)
                    val radius = w * rx
                    if (radius <= 0f) return
                    scale(1f, h * ry / radius, centre) {
                        drawCircle(Brush.radialGradient(0f to color, stop to color.copy(alpha = 0f), center = centre, radius = radius), radius, centre)
                    }
                }
                blob(0.24f, 0.18f, 0.46f, 0.40f, Color(palette.accent).copy(alpha = 0.16f), 0.70f)
                blob(0.78f, 0.82f, 0.42f, 0.38f, Color(palette.wash).copy(alpha = 0.22f), 0.68f)
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        touched = true
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize().padding(top = 56.dp, bottom = 24.dp)) {
            val t = track
            if (t == null) {
                Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                    BasicText("Play something to sing along.", Modifier.padding(horizontal = 40.dp), style = TextStyle(color = c.inkHi.copy(alpha = 0.6f), fontSize = 15.sp, textAlign = TextAlign.Center))
                }
            } else {
                // keyed by track: a new song starts at the top
                key(t.id) {
                    val lookup by produceState(Lookup(null, true)) {
                        value = Lookup(container.lyricsRequests.request(t).await(), false)
                    }
                    val loadingPhrase = remember { LyricsText.LOADING_LINES.random() }
                    LyricsView(container, t.id, lookup.result, lookup.loading, loadingPhrase, Modifier.weight(1f))
                }
            }
        }

        track?.let { LyricsTiming(container, it.id, touched, Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 64.dp)) }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 16.dp, end = 16.dp)
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.4f))
                .semantics { contentDescription = "Close lyrics" }
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { container.ui.closeLyrics() },
            contentAlignment = Alignment.Center,
        ) { LucideIcon("X", 18.dp, c.inkHi.copy(alpha = 0.75f)) }
    }
}

/** components/LyricsTiming.tsx: this song's earlier / later in quarter seconds; quiet until touched or nudged. */
@Composable
private fun LyricsTiming(container: AppContainer, trackId: String, revealed: Boolean, modifier: Modifier) {
    val c = LocalColors.current
    val nudges = container.lyricsNudges.state.collectAsStateWithLifecycle()
    val nudge by remember(trackId) { derivedStateOf { nudges.value.nudges[trackId] ?: 0.0 } }
    val visible = revealed || nudge != 0.0
    Row(
        modifier
            .graphicsLayer { alpha = if (visible) 1f else 0f }
            .height(36.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.4f))
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun step(icon: String, label: String, delta: Double) {
            Box(
                Modifier.size(28.dp)
                    .semantics { contentDescription = label }
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { container.lyricsNudges.nudge(trackId, delta) },
                contentAlignment = Alignment.Center,
            ) { LucideIcon(icon, 16.dp, c.inkHi.copy(alpha = 0.8f)) }
        }
        step("Minus", "Show lyrics earlier", -LyricsText.NUDGE_STEP)
        BasicText(
            if (nudge != 0.0) LyricsText.describeShift(nudge) else "Lyrics timing",
            Modifier
                .widthIn(min = 88.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null, enabled = nudge != 0.0, role = Role.Button) { container.lyricsNudges.resetNudge(trackId) }
                .padding(horizontal = 4.dp),
            style = TextStyle(color = c.inkHi.copy(alpha = 0.8f), fontSize = 12.sp, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"),
        )
        step("Plus", "Show lyrics later", LyricsText.NUDGE_STEP)
    }
}
