package com.blutheist.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.ui.DrawerMath
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val SlideEase = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)
private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/** `Drawer` of mobile/MobileShell.tsx: the full-screen menu that slides in from the left. */
@Composable
fun Drawer(container: AppContainer) {
    val mobile = container.shellNav.mobile
    val state = mobile.state.collectAsStateWithLifecycle()
    val open by remember { derivedStateOf { state.value.drawerOpen } }
    val slide = remember { Animatable(0f) } // 0 closed, 1 open
    val scrim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(open) {
        launch { slide.animateTo(if (open) 1f else 0f, tween(300, easing = SlideEase)) }
        scrim.animateTo(if (open) 1f else 0f, tween(280, easing = CssEase))
    }
    // Choosing anything in the panel navigates; the panel then gets out of the way.
    LaunchedEffect(Unit) {
        container.ui.state.map { it.view }.distinctUntilChanged().drop(1).collect { mobile.setDrawer(false) }
    }

    val shown by remember { derivedStateOf { open || slide.value > 0f || scrim.value > 0f } }
    if (!shown) return

    val c = LocalColors.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrim.value }
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { mobile.setDrawer(false) },
        )
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = -1.02f * size.width * (1f - slide.value) }
                .background(c.drawer)
                .semantics { paneTitle = "Menu" }
                // Swipe left anywhere on the menu and it follows the finger; taken before the children only once sideways.
                .pointerInput(width) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var mode = DrawerMath.Mode.UNDECIDED
                        var dx = 0f
                        var dy = 0f
                        var ms = 0L
                        var lifted = false
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            // per-event deltas stay right while the panel itself moves under the finger
                            val step = change.positionChange()
                            dx += step.x.toDp().value
                            dy += step.y.toDp().value
                            ms = change.uptimeMillis - down.uptimeMillis
                            if (mode == DrawerMath.Mode.UNDECIDED) mode = DrawerMath.mode(dx, dy)
                            if (!change.pressed) { lifted = true; break }
                            if (mode == DrawerMath.Mode.HORIZONTAL) {
                                change.consume()
                                val x = minOf(0f, dx)
                                scope.launch { slide.snapTo((1f + x / (width * 1.02f)).coerceIn(0f, 1f)) }
                                scope.launch { scrim.snapTo(DrawerMath.scrim(x, width).coerceAtMost(1f)) }
                            }
                        }
                        if (mode != DrawerMath.Mode.HORIZONTAL) return@awaitEachGesture
                        if (lifted && DrawerMath.closes(minOf(0f, dx), ms.toFloat(), width)) {
                            mobile.setDrawer(false) // glides on from where the finger let go
                        } else {
                            scope.launch { slide.animateTo(1f, tween(300, easing = SlideEase)) }
                            scope.launch { scrim.animateTo(1f, tween(280, easing = CssEase)) }
                        }
                    }
                }
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    "MENU",
                    style = TextStyle(color = c.inkFaint, fontSize = 13.sp, lineHeight = 19.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.14.em),
                )
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                Box(
                    Modifier
                        .size(44.dp)
                        .graphicsLayer {
                            val s = if (pressed) 0.97f else 1f
                            scaleX = s
                            scaleY = s
                        }
                        .background(c.inkHi.copy(alpha = 0.07f), CircleShape)
                        .semantics { contentDescription = "Close menu" }
                        .clickable(source, indication = null, role = Role.Button) { mobile.setDrawer(false) },
                    contentAlignment = Alignment.Center,
                ) { LucideIcon("X", 20.dp, c.ink) }
            }
            MobileMenu(container, Modifier.weight(1f)) // composed only while the drawer shows
        }
    }
}
