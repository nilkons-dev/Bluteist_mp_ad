package com.blutheist.music.ui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The layout numbers of components/Crate.tsx for one cover with no pointer over it. */
object CrateMath {
    const val MAX = 40
    const val AUTO_MS = 3200L
    const val INTRO_MS = 1800.0

    class Pose(val x: Double, val y: Double, val z: Double, val ry: Double, val scale: Double, val opacity: Double, val dim: Double)

    /** JS Math.round */
    fun round(v: Double): Double = floor(v + 0.5)
    fun wrap(i: Double, n: Int): Int = ((round(i).toInt() % n) + n) % n
    fun around(d: Double, n: Int): Double = d - n * round(d / n)

    /** Stage width under 720 dp is a phone. */
    fun card(width: Double): Double = if (width < 720) 150.0 else if (width < 1000) 176.0 else 200.0

    /** Null when the cover is out of sight. [still] is reduce-motion. */
    fun pose(i: Int, n: Int, pos: Double, width: Double, intro: Double, still: Boolean): Pose? {
        val d = around(i - pos, n)
        val a = abs(d)
        val s = if (d < 0) -1.0 else 1.0
        val op = min((1 - max(a - 7, 0.0) * 0.3).coerceIn(0.0, 1.0), if (n >= 4) ((n / 2.0 - a) / 0.9).coerceIn(0.0, 1.0) else 1.0)
        if (op < 0.01) return null
        val small = width < 720
        val u = card(width) / 200
        val st = if (still) 1.0 else 1 - (1 - (intro * 1.6 - (abs(i - (n - 1) / 2.0) / n) * 0.9).coerceIn(0.0, 1.0)).pow(4)
        val near = min(a, 1.0)
        val far = max(a - 1, 0.0)
        val x = s * (near * (if (small) 118 else 190) * u + far * (if (small) 34 else 52) * u) * st
        val ry = -s * near * 40 * st
        val z = (-near * 70 - far * 14) * st * u + (1 - st) * -200
        val base = 1.22 - near * 0.34 - min(far, 6.0) * 0.012
        val sc = 1 + (base - 1) * st - (1 - st) * 0.2
        return Pose(x, (1 - st) * 40, z, ry, sc, op * st, (min(a, 3.0) * 0.11).coerceIn(0.0, 0.5))
    }
}
