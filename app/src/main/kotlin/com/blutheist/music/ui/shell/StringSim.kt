package com.blutheist.music.ui.shell

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** lib/searchFx.ts: the string under the search field. Kotlin, not Rust: it steps every frame. Lengths are CSS px (dp). */
class StringSim {
    val y = FloatArray(N)
    private val v = FloatArray(N)

    fun pluck(x: Double, amp: Double, spread: Double, width: Double) {
        val c = max(0.0, min(N - 1.0, (x - R) / max(1.0, width - 2 * R) * (N - 1)))
        val s = spread * SCALE
        for (i in 0 until N) { val d = i - c; v[i] = (v[i] + amp * exp(-(d * d) / (2 * s * s))).toFloat() }
    }

    fun step(dtFrames: Double) {
        val sub = max(1.0, ceil(dtFrames * 8)).toInt()
        val dt = dtFrames / sub
        val k = WAVE * WAVE
        repeat(sub) {
            for (i in 1 until N - 1) {
                val pull = k * (y[i - 1].toDouble() + y[i + 1] - 2.0 * y[i]) - DAMP * v[i] - PULL * y[i]
                v[i] = (v[i] + pull * dt).toFloat()
            }
            for (i in 1 until N - 1) y[i] = (y[i] + v[i] * dt).toFloat()
        }
    }

    fun energy(): Double {
        var e = 0.0
        for (i in 0 until N step 2) e += abs(v[i]).toDouble() + abs(y[i])
        return e / SCALE
    }

    fun rest() { y.fill(0f); v.fill(0f) }

    companion object {
        const val N = 460
        const val R = 18.0
        private const val SCALE = N / 180.0
        private const val WAVE = 2.08 * SCALE
        private const val DAMP = .064
        private const val PULL = .007
    }
}
