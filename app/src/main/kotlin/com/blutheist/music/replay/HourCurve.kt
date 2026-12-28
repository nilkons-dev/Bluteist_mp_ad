package com.blutheist.music.replay

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** `skyAt` of views/ReplayView.tsx: the hour card's colour (0xRRGGBB), the sky at that time of day. */
fun skyAt(hour: Int): Int = when {
    hour < 5 -> 0x5450D6
    hour < 11 -> 0x269EA8
    hour < 17 -> 0x3A84E2
    hour < 21 -> 0xDE547C
    else -> 0x684ECE
}

/**
 * `monotonePath` of views/ReplayView.tsx (Steffen's monotone cubic) through points [step] apart in x, the first
 * at [x0]. One `[c1x, c1y, c2x, c2y, x, y]` per segment; handles stay within [low]..[high].
 */
fun monotoneSegments(ys: DoubleArray, x0: Double, step: Double, low: Double, high: Double): List<DoubleArray> {
    val n = ys.size
    if (n < 2) return emptyList()
    val s = DoubleArray(n - 1) { (ys[it + 1] - ys[it]) / step }
    val m = DoubleArray(n) { i ->
        when (i) {
            0 -> s[0]
            n - 1 -> s[n - 2]
            else -> (sign(s[i - 1]) + sign(s[i])) * min(min(abs(s[i - 1]), abs(s[i])), abs(s[i - 1] + s[i]) / 4)
        }
    }
    fun held(v: Double) = v.coerceIn(low, high)
    return List(n - 1) { i ->
        val a = x0 + i * step
        val b = a + step
        doubleArrayOf(
            a + step / 3, held(ys[i] + m[i] * step / 3),
            b - step / 3, held(ys[i + 1] - m[i + 1] * step / 3),
            b, ys[i + 1],
        )
    }
}
