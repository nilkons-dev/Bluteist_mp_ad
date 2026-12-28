package com.blutheist.music.ui

/** `scroll-snap-type: x proximity` for equal columns: a strip that stops near a column's start settles on it. */
object SnapMath {
    /** How near, as a share of one column's step, still counts as near. */
    const val NEAR = 0.3f

    /** How far to move from [offset] px (into the strip, or into the first column showing); 0 to stay. */
    fun delta(offset: Float, step: Float): Float {
        if (step <= 0f) return 0f
        val rest = offset % step
        return when {
            rest <= step * NEAR -> -rest
            rest >= step * (1f - NEAR) -> step - rest
            else -> 0f
        }
    }
}
