package com.blutheist.music.ui.shell

import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.blutheist.music.AppContainer
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TRIGGER = 64f // dp of (damped) pull that counts
private const val MAX = 96f
private val SNAP = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)
private val SPIN = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * mobile/PullToRefresh.tsx: pull down on a page already at its top; past the threshold the page is rebuilt and Home and
 * Spotify are re-read. [content] must scroll with a nested-scroll aware container.
 */
@Composable
fun PullToRefresh(container: AppContainer, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }

    val connection = remember(container, density) {
        object : NestedScrollConnection {
            var raw = 0f // dp the finger has pulled past the top
            var busy = false

            private fun paint() {
                val pull = if (raw < 8f) 0f else minOf(MAX, raw * 0.5f)
                scope.launch { shown.snapTo(pull) }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (busy || raw <= 0f || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                val used = maxOf(available.y / density, -raw)
                raw += used
                paint()
                return Offset(0f, used * density)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (busy || available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                raw += available.y / density
                paint()
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (busy || raw <= 0f) return Velocity.Zero
                val pull = minOf(MAX, raw * 0.5f)
                raw = 0f
                scope.launch {
                    if (pull < TRIGGER) {
                        shown.animateTo(0f, tween(240, easing = SNAP))
                        return@launch
                    }
                    busy = true
                    try {
                        launch { shown.animateTo(TRIGGER - 8, tween(200, easing = SNAP)) }
                        launch {
                            turn.snapTo(0f)
                            turn.animateTo(360f, tween(700, easing = SPIN))
                        }
                        container.ui.bumpViewReload()
                        container.ui.bumpHomeReload()
                        // its own scope: a slow or failing network must not hold the button
                        container.scope.launch {
                            try {
                                container.spotifyHub.refresh()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) { }
                        }
                        container.scope.launch {
                            try {
                                container.ytMusicHub.refresh()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) { }
                        }
                        delay(750)
                        shown.animateTo(0f, tween(240, easing = SNAP))
                        turn.snapTo(0f)
                    } finally {
                        busy = false
                    }
                }
                return available
            }
        }
    }

    Box(modifier.nestedScroll(connection)) {
        content()
        val light = c.shell.luminance() > 0.5f
        Box(
            Modifier.align(Alignment.TopCenter)
                .graphicsLayer {
                    translationY = (shown.value - 52f) * density
                    alpha = minOf(1f, shown.value / 36f)
                    // an offscreen layer would cut the round shadow into a square
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .size(40.dp)
                .cssShadow(if (light) Color(0x383C3014) else Color(0x8C000000), 18.dp, 6.dp, 20.dp)
                .background(c.sheet, CircleShape)
                .border(1.dp, c.inkHi.copy(alpha = 0.1f), CircleShape),
            Alignment.Center,
        ) {
            LucideIcon(
                "RefreshCw", 20.dp, if (light) Color(0xFF111113) else c.inkHi,
                Modifier.graphicsLayer { rotationZ = if (turn.value > 0f) turn.value else shown.value * 4f },
            )
        }
    }
}
