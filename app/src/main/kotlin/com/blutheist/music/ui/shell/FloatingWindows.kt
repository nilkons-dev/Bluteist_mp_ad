package com.blutheist.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.BuildConfig
import com.blutheist.music.R
import com.blutheist.music.data.Floating
import com.blutheist.music.ui.components.EqualizerBoard
import com.blutheist.music.ui.components.EyeBrand
import com.blutheist.music.ui.components.Switch
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private val FadeEase = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val RiseEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val SPARK = "M0-5.5C0-2.25 2.25 0 5.5 0C2.25 0 0 2.25 0 5.5C0 2.25-2.25 0-5.5 0C-2.25 0 0-2.25 0-5.5Z"

/**
 * components/FloatingWindows.tsx: the equalizer and About, over the app. A tap outside or Back closes.
 * The profile picture window lives in AvatarWindow.kt and opens from Settings.
 */
@Composable
fun FloatingWindows(container: AppContainer) {
    val state = container.ui.state.collectAsStateWithLifecycle()
    val floating by remember { derivedStateOf { state.value.floating } }
    when (floating) {
        Floating.EQ -> key(Floating.EQ) { EqualizerWindow(container) }
        Floating.ABOUT -> key(Floating.ABOUT) { AboutWindow(container) }
        Floating.AVATAR -> key(Floating.AVATAR) { AvatarWindow(container) }
        null -> Unit
    }
}

@Composable
internal fun Shell(
    container: AppContainer,
    title: String,
    maxWidth: Dp,
    right: @Composable RowScope.() -> Unit = {},
    body: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val light = !look.dark
    val fade = remember { Animatable(if (look.reduceMotion) 1f else 0f) }
    val rise = remember { Animatable(if (look.reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(200, easing = FadeEase)) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(320, easing = RiseEase)) }
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }) {
        Box(
            Modifier.fillMaxSize()
                .background(if (light) Color(60, 50, 30).copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.62f))
                .pointerInput(Unit) { detectTapGestures(onPress = { container.ui.closeFloating() }) },
        )
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = rise.value
                        alpha = p
                        translationY = (1f - p) * 14.dp.toPx()
                        scaleX = 0.97f + 0.03f * p
                        scaleY = 0.97f + 0.03f * p
                        compositingStrategy = CompositingStrategy.ModulateAlpha // keeps the shadow unclipped
                    }
                    .cssShadow(if (light) Color(60, 50, 30).copy(alpha = 0.3f) else Color.Black.copy(alpha = 0.6f), 80.dp, 24.dp, 20.dp)
                    .background(c.sheet, shape)
                    .border(1.dp, c.tint.copy(alpha = 0.14f), shape)
                    .clip(shape)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title }
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 22.dp, end = 18.dp, top = 16.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        title,
                        Modifier.weight(1f),
                        style = TextStyle(color = c.inkHi, fontSize = 17.sp, lineHeight = 25.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.01.em),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        right()
                        CloseButton { container.ui.closeFloating() }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 20.dp), content = body)
            }
        }
    }
}

@Composable
private fun CloseButton(close: () -> Unit) {
    val ink = LocalColors.current.inkHi
    Box(
        Modifier.size(36.dp).press(1f, onClick = close).semantics { contentDescription = "Close" }
            .graphicsLayer { alpha = 0.65f },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
            val u = size.width / 48f
            drawLine(ink, Offset(12f * u, 12f * u), Offset(36f * u, 36f * u), 4f * u, StrokeCap.Round)
            drawLine(ink, Offset(36f * u, 12f * u), Offset(12f * u, 36f * u), 4f * u, StrokeCap.Round)
        }
    }
}

/** `.fw-btn` / `.fw-btn.is-solid`. */
@Composable
internal fun WindowButton(label: String, solid: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .press(1f, enabled = enabled, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .height(38.dp)
            .background(if (solid) c.inkHi else Color.Transparent, shape)
            .border(1.dp, if (solid) c.inkHi else c.tint.copy(alpha = 0.18f), shape)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = TextStyle(color = if (solid) c.onPrimary else c.inkHi, fontSize = 13.sp, lineHeight = 19.5.sp, fontWeight = FontWeight.SemiBold))
    }
}

@Composable
private fun EqualizerWindow(container: AppContainer) {
    val c = LocalColors.current
    val state = container.settings.state.collectAsStateWithLifecycle()
    val enabled by remember { derivedStateOf { state.value.eqEnabled } }
    val flat by remember { derivedStateOf { state.value.eqGains.all { it == 0.0 } } }
    Shell(
        container, "Equalizer", 640.dp,
        right = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(if (enabled) "On" else "Off", style = TextStyle(color = c.inkDim, fontSize = 12.5.sp, lineHeight = 18.75.sp, fontWeight = FontWeight.SemiBold))
                Switch(enabled, { container.settings.setEqEnabled(it) }, label = "Equalizer")
            }
        },
    ) {
        BasicText(
            "Shape the sound with ten bands. Turn it on, pick a preset or drag the sliders; double-click a slider to zero it.",
            Modifier.padding(top = 2.dp, bottom = 14.dp),
            style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 19.5.sp),
        )
        EqualizerBoard(container)
        Row(Modifier.padding(top = 16.dp)) {
            WindowButton("Reset to flat", solid = false, enabled = enabled && !flat) { container.settings.setEqGains(List(10) { 0.0 }) }
        }
    }
}

/** assets/brand/blutheist-logo.svg: the eye-and-spark mark, masks worked out as path operations. */
private val Mark: Path by lazy {
    fun parse(d: String) = PathParser().parsePathString(d).toPath()
    val almond = parse(EyeBrand.ALMOND)
    val ring = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(EyeBrand.CX, EyeBrand.CY), 155f)) }
    val outer = Path.combine(PathOperation.Difference, parse(EyeBrand.BODY), almond)
    val iris = Path.combine(PathOperation.Difference, Path.combine(PathOperation.Intersect, ring, almond), parse(EyeBrand.PUPIL))
    Path.combine(PathOperation.Union, outer, iris)
}

private val Invert = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)),
)

private val AboutSections = listOf(
    "Your Music, Your Library" to "Take complete control of your music collection. Organize your tracks, curate personal playlists, save your favorites, and access your downloaded music through a unified library designed for effortless navigation and complete convenience.",
    "Precision in Every Sound" to "Experience your music with greater depth and control. Shape your sound using a powerful 10-band equalizer and immerse yourself in a dynamic audio visualizer that transforms real-time sound into a captivating visual experience.",
    "Lyrics in Perfect Sync" to "Stay connected to every moment of your music. Follow synchronized lyrics as each song plays, with adjustable timing controls that let you fine-tune the experience and keep every line perfectly aligned.",
    "Privacy Without Compromise" to "Your music belongs to you, and your experience should remain personal. Start listening without creating an account. Your music library and personal settings remain on your device, giving you a more private and independent listening environment.",
)

@Composable
private fun AboutWindow(container: AppContainer) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val spark = remember { PathParser().parsePathString(SPARK).toPath() }
    fun body(size: Float, line: Float, color: Color, weight: FontWeight = FontWeight.Normal) =
        TextStyle(color = color, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, textAlign = TextAlign.Center)
    Shell(container, "About Blutheist", 460.dp) {
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.foundation.Canvas(Modifier.size(72.dp)) {
                val k = size.width / EyeBrand.VIEW_W
                translate(top = (size.height - EyeBrand.VIEW_H * k) / 2f - EyeBrand.VIEW_TOP * k) {
                    scale(k, k, Offset.Zero) { drawPath(Mark, if (light) Color.Black else Color.White) }
                }
            }
            Image(
                painterResource(R.drawable.blutheist_wordmark),
                contentDescription = "Blutheist",
                Modifier.padding(top = 14.dp).height(30.dp),
                contentScale = ContentScale.Fit,
                colorFilter = if (light) Invert else null,
            )
            BasicText("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 12.dp), style = body(12.5f, 18.75f, c.inkDim).copy(letterSpacing = 0.04.em))
            BasicText("Beyond Music. Beyond Ordinary.", Modifier.padding(top = 8.dp), style = body(15f, 22.5f, c.inkHi, FontWeight.SemiBold).copy(letterSpacing = 0.01.em))
            BasicText(
                "Blutheist is a thoughtfully engineered music player built around the art of listening. Combining a refined dark interface with powerful audio features, it delivers a seamless environment where your music takes center stage. Every element is designed with purpose, bringing together performance, personalization, and simplicity to create a listening experience that feels entirely your own.",
                Modifier.padding(top = 14.dp),
                style = body(13.5f, 22.275f, c.inkDim),
            )
            Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for ((head, text) in AboutSections) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.foundation.Canvas(Modifier.padding(top = 3.dp).size(14.dp)) {
                            val k = size.width / 12f
                            translate(size.width / 2f, size.height / 2f) { scale(k, k, Offset.Zero) { drawPath(spark, c.inkHi) } }
                        }
                        Column(Modifier.weight(1f)) {
                            BasicText(head, Modifier.padding(bottom = 2.dp), style = TextStyle(color = c.inkHi, fontSize = 13.sp, lineHeight = 20.15.sp, fontWeight = FontWeight.SemiBold))
                            BasicText(text, style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 20.15.sp))
                        }
                    }
                }
            }
            BasicText(
                "Built with Purpose. Designed for Music. Defined by You.",
                Modifier.padding(top = 22.dp, bottom = 4.dp),
                style = body(13f, 19.5f, c.inkHi, FontWeight.SemiBold).copy(letterSpacing = 0.02.em),
            )
            Row(Modifier.padding(top = 16.dp)) {
                WindowButton("Close", solid = true, enabled = true) { container.ui.closeFloating() }
            }
        }
    }
}
