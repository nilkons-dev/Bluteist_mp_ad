package com.blutheist.music.ui.shell

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.BarMath
import com.blutheist.music.ui.theme.LocalAppearance
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay

/** Whether the menu bar is out of the way. [connection] goes on the box that holds the scrolling pages. */
@Stable
class BarState {
    var hidden by mutableStateOf(false)
        private set
    private var scrolls by mutableIntStateOf(0)

    fun show() {
        hidden = false
    }

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // sideways rows report no vertical movement and are ignored
            val next = BarMath.hide(consumed.y, available.y)
            if (next != null) hidden = next
            if (consumed.y != 0f || available.y != 0f) scrolls++
            return Offset.Zero // only watches, takes nothing
        }
    }

    /** Brings the bar back once scrolling has rested. */
    suspend fun returnWhenIdle() {
        snapshotFlow { scrolls }.collectLatest {
            delay(BarMath.RETURN_MS)
            hidden = false
        }
    }
}

/**
 * Slides [content] (the menu bar) down with a soft blur and gives its height back to what is above, so the mini player
 * follows it. Only the system navigation inset stays. The animation is read in layout and draw, never in composition.
 */
@Composable
fun HidingBar(state: BarState, content: @Composable () -> Unit) {
    val still = LocalAppearance.current.reduceMotion
    val inset = WindowInsets.navigationBars
    val hide = animateFloatAsState(
        if (state.hidden) 1f else 0f,
        if (still) snap() else spring(dampingRatio = 1f, stiffness = BarMath.STIFFNESS, visibilityThreshold = 0.001f),
        label = "bar-hide",
    )
    LaunchedEffect(state) { state.returnWhenIdle() }
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val keep = inset.getBottom(this)
                val height = placeable.height - ((placeable.height - keep) * hide.value).roundToInt()
                layout(placeable.width, height.coerceAtLeast(0)) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val h = hide.value
                // the slot already moves it; this finishes the way off the screen
                translationY = h * (12.dp.toPx() + inset.getBottom(this))
                alpha = BarMath.alpha(h)
                val sigma = BarMath.blur(h).dp.toPx()
                // BlurEffect takes a radius: sigma = 0.577 * radius + 0.5
                val radius = (sigma - 0.5f) / 0.57735f
                renderEffect = if (Build.VERSION.SDK_INT >= 31 && radius > 0.5f) BlurEffect(radius, radius, TileMode.Decal) else null
            },
    ) { content() }
}
