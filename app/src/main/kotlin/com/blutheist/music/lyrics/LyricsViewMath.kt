package com.blutheist.music.lyrics

/** The arithmetic of components/SyncedLyrics.tsx. */
object LyricsViewMath {
    /** The last line that has started (0.35 s early), or -1. */
    fun activeIndex(times: DoubleArray, position: Double): Int {
        var idx = -1
        for (i in times.indices) {
            if (times[i] <= position + 0.35) idx = i else break
        }
        return idx
    }

    /** Where the active line's word sweep ends: the next line or the last word, whichever is sooner. */
    fun windowEnd(lineTime: Double, nextTime: Double?, lastWordEnd: Double): Double {
        var t1 = nextTime ?: (lineTime + 4)
        if (lastWordEnd > lineTime) t1 = minOf(t1, maxOf(lastWordEnd, lineTime + 1))
        if (t1 <= lineTime) t1 = lineTime + 3
        return t1
    }

    /** `resolveWordSpans`: sane spans are clamped into the line window, anything else is spread evenly over it. */
    fun wordSpans(starts: DoubleArray, ends: DoubleArray, t0: Double, t1: Double): List<Pair<Double, Double>> {
        val n = starts.size
        val sane = n > 0 && starts.indices.all { ends[it] > starts[it] && starts[it] >= t0 - 0.25 && ends[it] <= t1 + 0.5 }
        return List(n) { i ->
            if (sane) maxOf(t0, starts[i]) to minOf(t1, maxOf(starts[i] + 0.04, ends[i]))
            else (t0 + (t1 - t0) * i / n) to (t0 + (t1 - t0) * (i + 1) / n)
        }
    }

    /** How much of one word is lit, 0..1, in whole percents. */
    fun lit(position: Double, start: Double, end: Double): Float {
        val p = if (end > start) ((position - start) / (end - start)).coerceIn(0.0, 1.0) else if (position >= start) 1.0 else 0.0
        return Math.round(p * 100) / 100f
    }

    private val OPACITY = floatArrayOf(1f, 0.5f, 0.3f, 0.18f, 0.1f)
    private val BLUR = floatArrayOf(0f, 1.2f, 2.2f, 3.2f, 4f)
    private val SCALE = floatArrayOf(1f, 0.975f, 0.955f, 0.94f, 0.93f)

    private fun step(distance: Int): Int = minOf(kotlin.math.abs(distance), 4)

    /** Sung lines sink a touch further than upcoming ones. */
    fun opacity(distance: Int, past: Boolean): Float = step(distance).let { OPACITY[it] * (if (past && it > 0) 0.7f else 1f) }
    fun blur(distance: Int): Float = BLUR[step(distance)]
    fun scale(distance: Int): Float = SCALE[step(distance)]

    private val CAPTIONS = Regex("YouTube Captions", RegexOption.IGNORE_CASE)
    private val MUSIC = Regex("YouTube Music", RegexOption.IGNORE_CASE)

    fun sourceName(source: String): String = MUSIC.replaceFirst(CAPTIONS.replaceFirst(source, "Captions"), "Blutheist")

    /** The unsynced treatment's text: the plain lyrics, else the synced lines' own words. */
    fun staticText(plain: String?, lineTexts: List<String>): String? {
        if (!plain.isNullOrBlank()) return plain
        return lineTexts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n").trim().ifEmpty { null }
    }
}
