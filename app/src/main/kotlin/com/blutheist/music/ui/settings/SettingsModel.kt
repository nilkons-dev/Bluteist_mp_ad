package com.blutheist.music.ui.settings

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The pure part of views/SettingsView.tsx: categories, the search rule, slider stops and readings. */
object SettingsModel {
    class Category(val id: String, val label: String, val lede: String)

    val CATEGORIES = listOf(
        Category("account", "Account", "Your name, your backup and the services you've connected"),
        Category("playback", "Playback", "How songs start, end and follow each other"),
        Category("sound", "Sound", "Quality, loudness, where it plays and how it's shaped"),
        Category("lyrics", "Lyrics", "How lyrics follow the song"),
        Category("display", "Display", "Motion, glass and how covers show"),
        Category("library", "Library", "Your music folders and downloads"),
        Category("data", "Your data", "Your listening, your backups and a fresh start"),
        Category("about", "About", "The version you're running and where Blutheist lives"),
    )

    /** An unknown or missing param lands on Account. */
    fun indexOf(id: String?): Int = max(0, CATEGORIES.indexOfFirst { it.id == id })

    /**
     * Which rows of a group stay for [query]: all when the category's or the group's title matches, else the rows whose
     * own words match. [rows] = each row's visible words. A blank query keeps everything.
     */
    fun shown(query: String, category: String, group: String?, rows: List<String>): List<Int> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || category.lowercase().contains(q) || group?.lowercase()?.contains(q) == true) return rows.indices.toList()
        return rows.indices.filter { rows[it].lowercase().contains(q) }
    }

    enum class Stop { PLAIN, MAJOR, ORIGIN }
    class Mark(val value: Double, val at: Float, val kind: Stop, val on: Boolean)

    /** Where [v] sits on the bar, 0..1. */
    fun fraction(v: Double, min: Double, max: Double): Float =
        if (max > min) min(1.0, max(0.0, (v - min) / (max - min))).toFloat() else 0f

    /** The stops ruled under a slider: one every [step], taller every [major], tallest at [origin]. */
    fun marks(min: Double, max: Double, step: Double, major: Double, origin: Double, value: Double): List<Mark> =
        List(((max - min) / step).roundToInt() + 1) { k ->
            val v = ((min + k * step) * 1000).roundToInt() / 1000.0
            val kind = when {
                abs(v - origin) < step / 2 -> Stop.ORIGIN
                abs(v / major - (v / major).roundToInt()) < 1e-6 -> Stop.MAJOR
                else -> Stop.PLAIN
            }
            Mark(v, fraction(v, min, max), kind, abs(v - value) < step / 2)
        }

    /** The stop nearest to a touch at [f] (0..1) along the bar. */
    fun valueAt(f: Float, min: Double, max: Double, step: Double): Double {
        val raw = min + min(1f, max(0f, f)) * (max - min)
        val snapped = min + ((raw - min) / step).roundToInt() * step
        return min(max, max(min, (snapped * 1000).roundToInt() / 1000.0))
    }

    private fun trimmed(v: Double): String {
        val cents = (v * 100).roundToInt()
        val text = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
        return text.trimEnd('0').trimEnd('.')
    }

    fun speed(v: Double): String = "${trimmed(v)}x"

    /** At 0 the crossfade is also the Automix blend length, so it stays visible: Automix picks 6 s then. */
    fun fade(seconds: Double, smart: Boolean): String =
        if (seconds == 0.0) (if (smart) "Auto" else "Off") else "${trimmed(seconds)}s"
}
