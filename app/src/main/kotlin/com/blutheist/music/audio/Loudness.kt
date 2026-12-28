package com.blutheist.music.audio

import com.blutheist.music.data.LoudnessLevel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Loudness normalisation (the first half of src/lib/audio.ts): every stream is levelled towards a target loudness, attenuation
 * only (scaling down is lossless, boosting would clip masters near full scale). Pure; the controller owns the clock.
 */
object Loudness {
    /** Integrated-loudness targets by level; null = leveling off (songs play as mastered). */
    fun target(level: LoudnessLevel): Double? = when (level) {
        LoudnessLevel.QUIET -> -19.0
        LoudnessLevel.NORMAL -> -14.0
        LoudnessLevel.LOUD -> -11.0
        LoudnessLevel.OFF -> null
    }

    /** Loudness assumed for a song whose loudness hasn't landed yet or whose measurement failed. */
    const val FALLBACK_LUFS = -9.0
    const val MASTER_TRIM = 1.0
    const val GAINS_MAX = 600
    /** A level that lands on a song being heard glides this long instead of stepping. */
    const val LEVEL_GLIDE_MS = 2000.0

    fun gainForLufs(lufs: Double, target: Double): Double = min(1.0, max(0.05, 10.0.pow((target - lufs) / 20.0)))

    /** Eased position along a glide: [from] → [to] after [elapsedMs]. */
    fun glided(from: Double, to: Double, elapsedMs: Double): Double {
        val p = min(1.0, elapsedMs / LEVEL_GLIDE_MS)
        return from + ((to - from) * (1 - cos(PI * p))) / 2
    }

    /** Insertion-ordered (LRU) track id → loudness (LUFS). */
    class Book {
        private val map = LinkedHashMap<String, Double>()
        operator fun get(id: String): Double? = map[id]
        fun has(id: String) = map.containsKey(id)
        fun remember(id: String, lufs: Double) {
            map.remove(id)
            map[id] = lufs
            while (map.size > GAINS_MAX) map.remove(map.keys.first())
        }
    }
}
