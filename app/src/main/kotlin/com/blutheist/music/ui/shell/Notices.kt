package com.blutheist.music.ui.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.Toast
import com.blutheist.music.data.ToastKind
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.delay
import kotlin.math.sin

@Composable
private fun Modifier.press(onClick: () -> Unit): Modifier =
    this.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)

/** components/Toasts.tsx: newest first, 120 px from the top on the phone (mobile.css). */
@Composable
fun Toasts(container: AppContainer) {
    val state by container.ui.state.collectAsStateWithLifecycle()
    if (state.toasts.isEmpty()) return
    val reduce = container.settings.state.value.reduceAnimation
    Column(
        Modifier.fillMaxWidth().padding(top = 120.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.toasts.asReversed().forEach { toast ->
            key(toast.id) { ToastCard(toast, reduce) { container.ui.dismissToast(toast.id) } }
        }
    }
}

private val Drop = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Lift = CubicBezierEasing(0.55f, 0f, 0.85f, 0.5f)

@Composable
private fun ToastCard(toast: Toast, reduce: Boolean, onDone: () -> Unit) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val (icon, tint, badge) = when (toast.kind) {
        ToastKind.INFO -> Triple("Info", c.inkHi, c.inkHi.copy(alpha = 0.12f))
        ToastKind.SUCCESS -> Triple("Check", Color(0xFF6EE7B7), Color(0xFF34D399).copy(alpha = 0.16f))
        ToastKind.ERROR -> Triple("X", Color(0xFFFCA5A5), Color(0xFFF87171).copy(alpha = 0.16f))
        ToastKind.WARNING -> Triple("AlertTriangle", Color(0xFFFCD34D), Color(0xFFFBBF24).copy(alpha = 0.16f))
    }
    val (ring, glow) = when (toast.kind) {
        ToastKind.INFO -> Color.White.copy(alpha = 0.75f) to Color.White
        ToastKind.SUCCESS -> Color(0xFF6EE7B7).copy(alpha = 0.9f) to Color(0xFF34D399)
        ToastKind.ERROR -> Color(0xFFFCA5A5).copy(alpha = 0.9f) to Color(0xFFF87171)
        ToastKind.WARNING -> Color(0xFFFCD34D).copy(alpha = 0.9f) to Color(0xFFFBBF24)
    }
    var held by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val spent = remember { mutableFloatStateOf(0f) } // 0..1 of the lifetime
    val age = remember { mutableFloatStateOf(if (reduce) 9f else 0f) } // seconds since arrival
    val exit = remember { Animatable(0f) }

    // the countdown is a plain frame clock: it must not end early when system animations are off
    LaunchedEffect(held, leaving) {
        if (held || leaving) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (spent.floatValue < 1f) withFrameNanos {
            spent.floatValue = minOf(1f, spent.floatValue + (it - last) / 1e6f / toast.duration)
            last = it
        }
        leaving = true
    }
    LaunchedEffect(Unit) {
        if (reduce) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (age.floatValue < 1.1f) withFrameNanos { age.floatValue = (it - start) / 1e9f }
    }
    LaunchedEffect(leaving) {
        if (!leaving) return@LaunchedEffect
        if (!reduce) exit.animateTo(1f, tween(340, easing = Lift))
        onDone()
    }

    fun part(from: Float, length: Float) = ((age.floatValue - from) / length).coerceIn(0f, 1f)
    Row(
        Modifier
            .graphicsLayer {
                val p = Drop.transform(part(0f, 0.55f))
                val y = if (p < 0.74f) -28f + 31f * (p / 0.74f) else 3f * (1f - (p - 0.74f) / 0.26f)
                val k = if (p < 0.74f) 0.9f + 0.112f * (p / 0.74f) else 1.012f - 0.012f * ((p - 0.74f) / 0.26f)
                val out = exit.value
                translationY = (y - 20f * out).dp.toPx()
                // errors shake once after landing
                val s = part(0.3f, 0.5f)
                if (toast.kind == ToastKind.ERROR && s > 0f && s < 1f) translationX = (-5f * sin(s * 5f * Math.PI.toFloat()) * (1f - s * 0.6f)).dp.toPx()
                scaleX = k * (1f - 0.07f * out); scaleY = scaleX
                alpha = (p / 0.55f).coerceAtMost(1f) * (1f - out)
            }
            .drawBehind {
                val grow = 20.dp.toPx()
                drawOval(
                    Brush.radialGradient(listOf(glow.copy(alpha = if (held) 0.20f else 0.10f), Color.Transparent), radius = size.width / 2 + grow),
                    Offset(-grow, -grow), Size(size.width + 2 * grow, size.height + 2 * grow),
                )
            }
            .widthIn(max = 440.dp)
            .shadow(12.dp, CircleShape)
            .clip(CircleShape)
            .background(if (dark) Brush.verticalGradient(listOf(Color(0xFA36363A), Color(0xFA141416))) else SolidColor(c.panel))
            .border(0.5.dp, c.tint.copy(alpha = 0.14f), CircleShape)
            .drawWithContent {
                val p = part(0.18f, 0.9f)
                if (p > 0f && p < 1f) {
                    val w = size.width / 3
                    val x = w * (-1.4f + 4.6f * p)
                    val a = 0.10f * if (p < 0.15f) p / 0.15f else (1f - p) / 0.85f
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = a), Color.Transparent), x, x + w), Offset(x, 0f), Size(w, size.height))
                }
                drawContent()
            }
            .press { held = !held }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp)
                .graphicsLayer {
                    val p = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f).transform(part(0.14f, 0.5f))
                    scaleX = p; scaleY = p; alpha = p.coerceIn(0f, 1f)
                }
                .drawBehind {
                    val line = 1.5.dp.toPx()
                    val r = 16.75.dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.09f), r, style = Stroke(line))
                    drawArc(ring, -90f + 360f * spent.floatValue, 360f * (1f - spent.floatValue), false,
                        Offset(center.x - r, center.y - r), Size(r * 2, r * 2), style = Stroke(line, cap = StrokeCap.Round))
                }
                .padding(6.dp)
                .background(badge, CircleShape),
            contentAlignment = Alignment.Center,
        ) { LucideIcon(icon, 13.dp, tint, strokeWidth = 2.4f) }
        BasicText(toast.message, Modifier.weight(1f, fill = false), TextStyle(color = c.inkHi, fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp))
        Box(
            Modifier.size(24.dp).alpha(if (held) 1f else 0f).semantics { contentDescription = "Dismiss notification" }.press { leaving = true },
            contentAlignment = Alignment.Center,
        ) { LucideIcon("X", 14.dp, c.inkFaint) }
    }
}

/** mobile/OfflineBar.tsx: slides down under the top bar when an online-only song is asked for with no connection. */
@Composable
fun OfflineBar(container: AppContainer) {
    val c = LocalColors.current
    var open by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var nonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { container.online.notices.collect { title = it; open = true; nonce++ } }
    LaunchedEffect(Unit) { container.online.reconnected.collect { open = false } }
    LaunchedEffect(nonce) { if (nonce > 0) { delay(4800); open = false } }
    val slide by animateFloatAsState(if (open) 0f else 1f, tween(340, easing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)), label = "offline")
    val fade by animateFloatAsState(if (open) 1f else 0f, tween(200), label = "offline-fade")
    if (!open && fade == 0f) return
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 58.dp)
            .graphicsLayer { translationY = -1.4f * size.height * slide; alpha = fade }
            .fillMaxWidth()
            .shadow(10.dp, shape)
            .background(c.elevated, shape)
            .border(1.dp, c.tint.copy(alpha = 0.1f), shape)
            .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).background(c.tint.copy(alpha = 0.1f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            LucideIcon("WifiOff", 18.dp, c.inkHi)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            BasicText("You're offline", style = TextStyle(color = c.inkHi, fontSize = 14.sp, fontWeight = FontWeight.Bold, lineHeight = 17.5.sp))
            BasicText(
                if (title.isNotEmpty()) "\"$title\" needs an internet connection" else "This song needs an internet connection",
                style = TextStyle(color = c.inkDim, fontSize = 12.5.sp, lineHeight = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.height(36.dp).clip(CircleShape).background(c.primary)
                .press { open = false; container.shellNav.memory.switchTab(Tab.LOCAL) }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LucideIcon("HardDrive", 15.dp, c.onPrimary)
            BasicText("Local", style = TextStyle(color = c.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold))
        }
    }
}
