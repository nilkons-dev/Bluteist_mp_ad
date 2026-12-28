package com.blutheist.music.util

import kotlin.math.floor
import kotlin.math.roundToLong

/** Small formatting helpers shared across the UI (src/lib/format.ts). */
object Format {
    /** JavaScript's `\s`: Java's covers only ASCII spaces. */
    private const val S = "\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val I = RegexOption.IGNORE_CASE

    fun fmtTime(sec: Double): String {
        if (!sec.isFinite() || sec < 0) return "0:00"
        val s = floor(sec).toLong()
        val h = s / 3600
        val m = (s % 3600) / 60
        val r = s % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${r.toString().padStart(2, '0')}" else "$m:${r.toString().padStart(2, '0')}"
    }

    fun fmtBytes(bytes: Double): String {
        if (!bytes.isFinite() || bytes <= 0) return "0 MB"
        val mb = bytes / (1024 * 1024)
        if (mb < 1) return "${jsRound(bytes / 1024)} KB"
        return "%.1f MB".format(java.util.Locale.ROOT, mb)
    }

    fun plural(n: Int, one: String, many: String): String = if (n == 1) "1 $one" else "$n $many"

    /** `Math.round` (halves go up). */
    private fun jsRound(x: Double): Long = floor(x + 0.5).toLong()

    // Brackets that say where a song comes from, not what it's called.
    private val FROM_TAG = Regex("^[$S]*from[$S]", I)
    private val SOUNDTRACK_TAG = Regex("music from|motion picture|soundtrack|original series", I)
    private val VERSION_WORDS = Regex("version|mix|edit|remaster|live|acoustic", I)
    private val VIDEO_LABEL = Regex(
        "^[$S]*(?:(?:official[$S]+)?(?:music[$S]+|lyric(?:al)?[$S]+|full[$S]+)?(?:video|audio|visuali[sz]er|lyrics?|lyrical)(?:[$S]+song)?|4k|hd|hq)[$S]*$", I,
    )
    private val QUOTED = Regex("[\"\u201C\u201D]([^\"\u201C\u201D]+)[\"\u201C\u201D]")
    private val FROM_PREFIX = Regex("^[$S]*from[$S]+", I)
    private val INNER_BRACKET = Regex("[$S]*[(\\[].*$", RegexOption.DOT_MATCHES_ALL)
    private val DASH_FROM = Regex("[$S]+[-\u2013\u2014][$S]+(from[$S].+)$", I)
    private val RUNS = Regex("[$S]+")
    private val TRAIL = Regex("[$S\\-\u2013\u2014|:,]+$")

    private fun jsTrim(s: String): String {
        var a = 0
        var b = s.length
        fun ws(c: Char) = c.isWhitespace() || c == '\u00A0' || c == '\uFEFF' || c == '\u2028' || c == '\u2029'
        while (a < b && ws(s[a])) a++
        while (b > a && ws(s[b - 1])) b--
        return s.substring(a, b)
    }

    /** The film or series a "From …" tag names: the quoted name, else the words up to any inner bracket. */
    private fun sourceName(words: String): String? {
        val quoted = QUOTED.find(words)
        val name = if (quoted != null) quoted.groupValues[1] else words.replace(FROM_PREFIX, "").replace(INNER_BRACKET, "")
        return jsTrim(name).ifEmpty { null }
    }

    private class Split(val short: String, val source: String?)

    private fun splitTitle(title: String): Split {
        val out = StringBuilder()
        var source: String? = null
        var i = 0
        while (i < title.length) {
            val open = title[i]
            val close = when (open) { '(' -> ')'; '[' -> ']'; else -> null }
            if (close != null) {
                var depth = 0
                var j = i
                while (j < title.length) {
                    if (title[j] == open) depth++
                    else if (title[j] == close && --depth == 0) break
                    j++
                }
                val inner = title.substring(i + 1, minOf(j, title.length).coerceAtLeast(i + 1))
                val from = FROM_TAG.containsMatchIn(inner)
                if (j < title.length && (from || VIDEO_LABEL.containsMatchIn(inner) || (SOUNDTRACK_TAG.containsMatchIn(inner) && !VERSION_WORDS.containsMatchIn(inner)))) {
                    if (from && source == null) source = sourceName(inner)
                    i = j + 1
                    continue
                }
            }
            out.append(title[i++])
        }
        var text = out.toString()
        // The same tag without brackets: "Naatu Naatu - From "RRR"".
        val dash = DASH_FROM.find(text)
        if (dash != null) {
            if (source == null) source = sourceName(dash.groupValues[1])
            text = text.substring(0, dash.range.first)
        }
        val short = jsTrim(text.replace(RUNS, " ").replace(TRAIL, ""))
        return Split(short.ifEmpty { jsTrim(title) }, source)
    }

    /**
     * A song or album title as shown on screen: "(From "Dhurandhar")" and "(Official Video)" brackets say where a song is from, not
     * what it's called, so the screen leaves them out. Featured artists, the language and the version stay. Display only.
     */
    fun shortTitle(title: String): String = splitTitle(title).short

    /** The film or series a title names ("Dhurandhar"), for a "From …" line; null when it names none. */
    fun titleSource(title: String): String? = splitTitle(title).source

    /** A page title's size step: full size while the name is short, smaller as it grows. */
    fun titleStep(name: String): Int = if (name.length <= 26) 0 else if (name.length <= 48) 1 else 2

    /** A total running time in words: "45 min", "1 hr 2 min", "3 hr". */
    fun fmtTotal(sec: Double): String {
        val minutes = maxOf(1L, jsRound(sec / 60))
        val h = minutes / 60
        val m = minutes % 60
        if (h == 0L) return "$m min"
        return if (m != 0L) "$h hr $m min" else "$h hr"
    }
}
