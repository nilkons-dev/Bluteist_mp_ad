package com.blutheist.music.ui.shell

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.StartOffset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.LyricLine
import com.blutheist.music.backend.LyricsResult
import com.blutheist.music.lyrics.LyricsText
import com.blutheist.music.lyrics.LyricsViewMath
import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private const val GLIDE_MS = 600
private val GlideEase = Easing { t -> 1f - (1f - t) * (1f - t) * (1f - t) * (1f - t) }
private val DepthEase = CubicBezierEasing(0f, 0f, 0.2f, 1f)
private val PulseEase = CubicBezierEasing(0.4f, 0f, 0.6f, 1f)

/** components/SyncedLyrics.tsx at the `large` size (the phone's lyrics page). [trackId] only keys the caches. */
@Composable
fun LyricsView(container: AppContainer, trackId: String, lyrics: LyricsResult?, loading: Boolean, loadingPhrase: String, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val settings = container.settings.state.collectAsStateWithLifecycle()
    val syncedOn by remember { derivedStateOf { settings.value.syncedLyrics } }

    if (loading) {
        Box(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 48.dp), contentAlignment = Alignment.TopCenter) {
            val t = if (still) null else rememberInfiniteTransition(label = "loading")
            val a = t?.animateFloat(1f, 0.5f, infiniteRepeatable(tween(1000, easing = PulseEase), RepeatMode.Reverse), label = "a")
            BasicText(
                loadingPhrase,
                Modifier.graphicsLayer { alpha = a?.value ?: 1f },
                style = TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 28.sp, letterSpacing = (-0.56).sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center),
            )
        }
        return
    }

    val synced = lyrics?.synced
    val lines = remember(trackId, synced) {
        synced?.let { s -> LyricsText.visibleLines(s, { it.text }, { it.time }, { it.gap == true }) }
    }
    val staticText = remember(trackId, lyrics) { LyricsViewMath.staticText(lyrics?.plain, lines?.map { it.text } ?: emptyList()) }

    if (lyrics == null || staticText == null) {
        Box(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 64.dp), contentAlignment = Alignment.TopCenter) {
            BasicText("No lyrics available for this track.", style = TextStyle(color = c.inkFaint, fontSize = 16.sp, textAlign = TextAlign.Center))
        }
        return
    }

    if (lines != null && syncedOn) {
        SyncedLines(container, trackId, lines, lyrics.source, modifier)
    } else {
        Box(modifier.fillMaxWidth().padding(horizontal = 40.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            BasicText(staticText, style = TextStyle(color = c.inkDim, fontSize = 15.sp, lineHeight = 28.sp))
        }
    }
}

/** Where a line sits in the scrolled column, in px. */
private class Place(var top: Float = 0f, var height: Float = 0f)

@Composable
private fun SyncedLines(container: AppContainer, trackId: String, lines: List<LyricLine>, source: String, modifier: Modifier) {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val player = container.player.state.collectAsStateWithLifecycle()
    val settings = container.settings.state.collectAsStateWithLifecycle()
    val nudges = container.lyricsNudges.state.collectAsStateWithLifecycle()
    val offset by remember(trackId) { derivedStateOf { (nudges.value.nudges[trackId] ?: 0.0) + settings.value.lyricsOffset } }
    val blurOn by remember { derivedStateOf { settings.value.blurUnfocusedLyrics } }
    val romanOn by remember { derivedStateOf { settings.value.romanizeLyrics } }
    val blurLines = blurOn && !look.reduceBlur
    val glowLines = blurLines && !look.reduceMotion

    val times = remember(lines) { DoubleArray(lines.size) { lines[it].time } }
    val active by remember(times) { derivedStateOf { LyricsViewMath.activeIndex(times, player.value.position - offset) } }
    // worked out once per song, never per frame
    val romans = remember(lines, romanOn) { if (romanOn) lines.map { it.roman ?: NativeBridge.romanize(it.text) } else null }

    val scroll = rememberScrollState()
    val places = remember(lines) { Array(lines.size) { Place() } }
    val edge = remember { Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .then(edge)
            .drawWithContent {
                drawContent()
                // lines melt into the dark at the edges
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.14f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                val side = (24.dp.toPx() / size.width).coerceAtMost(0.49f)
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, side to Color.Black, 1f - side to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
    ) {
        val height = maxHeight
        val heightPx = with(LocalDensity.current) { height.toPx() }

        // keep the live line's centre in the middle; a long jump lands at once
        LaunchedEffect(active, lines, heightPx) {
            if (active < 0 || active >= places.size) return@LaunchedEffect
            withFrameNanos { }
            withFrameNanos { }
            val p = places[active]
            val target = (p.top + p.height / 2f - heightPx * 0.5f).toInt().coerceIn(0, scroll.maxValue)
            if (look.reduceMotion || kotlin.math.abs(target - scroll.value) > heightPx * 1.5f) scroll.scrollTo(target)
            else scroll.animateScrollTo(target, tween(GLIDE_MS, easing = GlideEase))
        }

        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp)) {
            Spacer(Modifier.height(height * 0.1f + 4.dp))
            lines.forEachIndexed { i, line ->
                val distance = i - active
                val past = i < active
                val live = i == active
                val ms = if (look.reduceMotion) 0 else 500
                val opacity by animateFloatAsState(LyricsViewMath.opacity(distance, past), tween(ms, easing = DepthEase), label = "opacity")
                val scale by animateFloatAsState(LyricsViewMath.scale(distance), tween(ms, easing = DepthEase), label = "scale")
                val blur by animateDpAsState(if (blurLines && distance != 0) LyricsViewMath.blur(distance).dp else 0.dp, tween(ms, easing = DepthEase), label = "blur")
                val placed = Modifier
                    .padding(top = if (i == 0) 0.dp else 20.dp)
                    .onPlaced {
                        places[i].top = it.positionInParent().y
                        places[i].height = it.size.height.toFloat()
                    }

                if (line.gap == true) {
                    GapDots(placed, live, opacity)
                } else {
                    Column(
                        placed
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                alpha = opacity
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            }
                            .then(if (blur > 0.dp) Modifier.blur(blur, BlurredEdgeTreatment.Unbounded) else Modifier)
                            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                                container.player.seek(maxOf(0.0, line.time + offset - 0.15))
                            },
                    ) {
                        val glow = if (live && glowLines) with(LocalDensity.current) { Shadow(Color.White.copy(alpha = 0.28f), Offset.Zero, 22.dp.toPx()) } else null
                        val style = TextStyle(color = c.inkHi, fontSize = 40.sp, lineHeight = 50.sp, letterSpacing = (-1.2).sp, fontWeight = FontWeight.ExtraBold, shadow = glow)
                        val words = line.words
                        if (live && !words.isNullOrEmpty()) {
                            WordLine(container, line, lines.getOrNull(i + 1)?.time, style) { offset }
                        } else {
                            BasicText(line.text, style = style)
                        }
                        val sub = TextStyle(color = c.inkHi, fontSize = 22.sp, lineHeight = 28.6.sp, fontWeight = FontWeight.Bold)
                        line.bg?.let { BasicText(it.text, Modifier.padding(top = 4.dp).graphicsLayer { alpha = 0.7f }, style = sub) }
                        romans?.get(i)?.let { BasicText(it, Modifier.padding(top = 4.dp), style = sub.copy(color = c.inkHi.copy(alpha = 0.6f))) }
                    }
                }
            }
            if (source.isNotEmpty()) {
                BasicText(
                    "Lyrics from ${LyricsViewMath.sourceName(source)}",
                    Modifier.padding(top = 36.dp),
                    style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 12.sp, fontWeight = FontWeight.Medium),
                )
            }
            Spacer(Modifier.height(maxOf(12.dp, height * 0.5f - 28.dp)))
        }
    }
}

/** A silence: three dots that breathe while it is the live line. */
@Composable
private fun GapDots(modifier: Modifier, live: Boolean, opacity: Float) {
    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    Row(
        modifier
            .semantics { contentDescription = "Instrumental" }
            .graphicsLayer { alpha = maxOf(0.15f, opacity) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(3) { d ->
            val t = if (live && !still) rememberInfiniteTransition(label = "gap") else null
            val a = t?.animateFloat(
                1f, 1f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 2000
                        1f at 0 using PulseEase
                        0.5f at 1000 using PulseEase
                        1f at 2000
                    },
                    initialStartOffset = StartOffset(d * 220),
                ),
                label = "dot",
            )
            Canvas(Modifier.size(6.dp).graphicsLayer { alpha = a?.value ?: 1f }) {
                if (live) {
                    val reach = size.width / 2f + 12.dp.toPx()
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), center, reach), reach)
                }
                drawCircle(c.inkHi.copy(alpha = 0.8f))
            }
        }
    }
}

/** One word's box on one visual line, and which part of the word's sweep it takes. */
private class Piece(val word: Int, val box: Rect, val from: Float, val share: Float)

private fun pieces(layout: TextLayoutResult, ranges: List<IntRange>): List<Piece> {
    val out = ArrayList<Piece>()
    ranges.forEachIndexed { word, range ->
        if (range.isEmpty()) return@forEachIndexed
        val boxes = ArrayList<Rect>()
        for (row in layout.getLineForOffset(range.first)..layout.getLineForOffset(range.last)) {
            val a = maxOf(range.first, layout.getLineStart(row))
            val b = minOf(range.last, layout.getLineEnd(row, visibleEnd = true) - 1)
            if (b < a) continue
            val first = layout.getBoundingBox(a)
            val last = layout.getBoundingBox(b)
            boxes.add(Rect(minOf(first.left, last.left), layout.getLineTop(row), maxOf(first.right, last.right), layout.getLineBottom(row)))
        }
        val total = boxes.sumOf { it.width.toDouble() }.toFloat()
        var before = 0f
        for (box in boxes) {
            val share = if (total > 0f) box.width / total else 0f
            out.add(Piece(word, box, before, share))
            before += share
        }
    }
    return out
}

/** The karaoke sweep: the line drawn dim, then again in full ink clipped to what has been sung. Only the draw phase runs per frame. */
@Composable
private fun WordLine(container: AppContainer, line: LyricLine, nextTime: Double?, style: TextStyle, offset: () -> Double) {
    val words = line.words ?: return
    val player = container.player.state.collectAsStateWithLifecycle()
    val playing by remember { derivedStateOf { player.value.playing } }
    val text = remember(line) { words.joinToString(" ") { it.text } }
    val ranges = remember(line) {
        var at = 0
        words.map { w -> (at until at + w.text.length).also { at += w.text.length + 1 } }
    }
    val spans = remember(line, nextTime) {
        val t1 = LyricsViewMath.windowEnd(line.time, nextTime, words.last().end)
        LyricsViewMath.wordSpans(DoubleArray(words.size) { words[it].start }, DoubleArray(words.size) { words[it].end }, line.time, t1)
    }
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val boxes = remember(layout) { layout?.let { pieces(it, ranges) }.orEmpty() }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing) { while (playing) withFrameNanos { frame = it } }

    BasicText(
        text,
        Modifier.drawWithContent {
            drawContent()
            val l = layout ?: return@drawWithContent
            // reading these redraws every frame while playing, and on a seek while paused
            if (frame < 0L || player.value.position < 0.0) return@drawWithContent
            val at = container.playback.getPlaybackPosition() - offset()
            for (p in boxes) {
                val (start, end) = spans[p.word]
                val part = ((LyricsViewMath.lit(at, start, end) - p.from) / p.share.coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
                if (part <= 0f) continue
                clipRect(p.box.left, p.box.top, p.box.left + p.box.width * part, p.box.bottom) { drawText(l, color = style.color) }
            }
        },
        style = style.copy(color = style.color.copy(alpha = 0.28f)),
        onTextLayout = { layout = it },
    )
}
