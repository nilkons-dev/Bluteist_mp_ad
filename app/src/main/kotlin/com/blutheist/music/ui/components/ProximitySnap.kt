package com.blutheist.music.ui.components

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.blutheist.music.ui.SnapMath
import kotlinx.coroutines.flow.collectLatest

/**
 * Once [state] comes to rest near a column's start, settles on it. [offset] is how far the strip stands into its
 * columns and [step] one column plus its gap, both in px. A strip at its far end is left there.
 */
@Composable
internal fun ProximitySnap(state: ScrollableState, offset: () -> Float, step: Float) {
    val at by rememberUpdatedState(offset)
    LaunchedEffect(state, step) {
        var moved = false
        // a new touch cancels the settling (collectLatest), as it does a CSS snap
        snapshotFlow { state.isScrollInProgress }.collectLatest { scrolling ->
            if (scrolling) {
                moved = true
            } else if (moved && state.canScrollForward) {
                moved = false
                val delta = SnapMath.delta(at(), step)
                if (delta != 0f) state.animateScrollBy(delta)
            }
        }
    }
}
