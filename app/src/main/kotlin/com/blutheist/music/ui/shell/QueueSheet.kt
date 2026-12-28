package com.blutheist.music.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.RightPanel
import com.blutheist.music.ui.DrawerMath
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.ui.theme.Easing
import kotlinx.coroutines.launch

private val SheetEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/** `QueueSheet` of mobile/MobileShell.tsx: the right rail (queue / room) as a bottom sheet. */
@Composable
fun QueueSheet(container: AppContainer) {
    val state = container.ui.state.collectAsStateWithLifecycle()
    val panel by remember { derivedStateOf { state.value.rightPanel } }
    if (panel == RightPanel.DETAILS) return

    val c = LocalColors.current
    val drag = remember { Animatable(0f) } // dp pulled down
    val appear = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(220, easing = Easing.popIn)) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { container.ui.closeRightPanel() },
        )
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .height(minOf(maxHeight * 0.82f, 720.dp))
                .graphicsLayer {
                    // pop-in: fade, rise 10 px, grow from .97
                    val p = appear.value
                    alpha = p
                    translationY = drag.value.dp.toPx() + 10.dp.toPx() * (1f - p)
                    scaleX = 0.97f + 0.03f * p
                    scaleY = 0.97f + 0.03f * p
                }
                .cssShadow(Color.Black.copy(alpha = 0.6f), 50.dp, (-12).dp, 24.dp)
                .clip(shape)
                .background(c.sheet)
                .semantics { paneTitle = if (panel == RightPanel.ROOM) "Room" else "Queue" }
                // swallows taps so they don't reach the scrim
                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            var dy = 0f
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                // local deltas stay right while the sheet itself moves
                                dy += change.positionChange().y.toDp().value
                                if (!change.pressed) break
                                change.consume()
                                val at = maxOf(0f, dy)
                                scope.launch { drag.snapTo(at) }
                            }
                            if (DrawerMath.sheetCloses(dy)) container.ui.closeRightPanel()
                            scope.launch { drag.animateTo(0f, tween(250, easing = SheetEase)) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(40.dp, 4.dp).background(c.tint.copy(alpha = 0.28f), RoundedCornerShape(4.dp)))
            }
            if (panel == RightPanel.ROOM) RoomPanel(container, Modifier.weight(1f)) else QueuePanel(container, Modifier.weight(1f))
        }
    }
}
