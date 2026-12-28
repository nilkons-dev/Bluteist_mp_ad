package com.blutheist.music.ui

import kotlin.math.abs
import kotlin.math.max

/** Pure numbers of the drawer and queue-sheet gestures (mobile/MobileShell.tsx). All distances in dp (CSS px). */
object DrawerMath {
    enum class Mode { UNDECIDED, HORIZONTAL, VERTICAL }

    fun mode(dx: Float, dy: Float): Mode = when {
        abs(dx) < 10 && abs(dy) < 10 -> Mode.UNDECIDED
        abs(dx) > abs(dy) * 1.2f && dx < 0 -> Mode.HORIZONTAL
        else -> Mode.VERTICAL
    }

    /** far enough, or a quick flick to the left */
    fun closes(dx: Float, ms: Float, width: Float): Boolean {
        val fast = dx / max(1f, ms) < -0.5f
        return dx < -width * 0.28f || (fast && dx < -40)
    }

    fun scrim(dx: Float, width: Float): Float = max(0f, 1f + dx / (width * 0.9f))

    fun sheetCloses(dy: Float): Boolean = dy > 110
}
