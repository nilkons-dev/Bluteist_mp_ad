package com.blutheist.music.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** The row motion of components/CoverWall.tsx. Offsets are css px in (-width, 0]. */
object WallMath {
    class Row(var off: Double, var vel: Double, val width: Double, val base: Double, var over: Boolean = false)

    /** One frame; a [held] row only wraps, the finger moves it. */
    fun step(r: Row, dt: Double, held: Boolean) {
        if (!held) {
            val flinging = abs(r.vel) > abs(r.base) * 2 + 40
            val target = if (r.over && !flinging) 0.0 else r.base
            r.vel += (target - r.vel) * (1 - exp(-dt * (if (flinging) 1.6 else 6.0)))
            r.off += r.vel * dt
        }
        if (r.width <= 0) return
        while (r.off <= -r.width) r.off += r.width
        while (r.off > 0) r.off -= r.width
    }

    /** drumArt: the small size the wall loads. */
    fun art(url: String): String = url.replace(Regex("=w[0-9]+-h[0-9]+-l[0-9]+-rj$"), "=w240-h240-l80-rj")
}
