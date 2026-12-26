package com.blutheist.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTextTest {
    private class Line(val text: String, val time: Double, val gap: Boolean)

    private fun unhex(s: String) = if (s.isEmpty()) "" else s.split(".").map { it.toInt(16).toChar() }.joinToString("")

    @Test
    fun matchesTheOriginal() {
        val rows = javaClass.classLoader!!.getResource("lyricstext_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        var nudges = emptyMap<String, Double>()
        for (row in rows) {
            val f = row.split("\t")
            when (f[0]) {
                "load" -> assertEquals(f.drop(1), LyricsText.LOADING_LINES)
                "intro" -> assertEquals(f.drop(1), LyricsText.INTRO_LINES)
                "vis" -> {
                    val lines = if (f[1].isEmpty()) emptyList() else f[1].split(";").map {
                        val p = it.split(":")
                        Line(unhex(p[0]), p[1].toDouble(), p[2] == "1")
                    }
                    val kept = LyricsText.visibleLines(lines, { it.text }, { it.time }, { it.gap }).map { lines.indexOf(it) }
                    assertEquals(row, f[2], kept.joinToString(","))
                }
                "nudge" -> {
                    nudges = LyricsText.nextNudges(nudges, f[1], f[2].toDouble())
                    val want = if (f[3].isEmpty()) emptyList() else f[3].split(",").map { it.substringBefore("=") to it.substringAfter("=").toDouble() }
                    assertEquals(row, want, nudges.entries.map { it.key to it.value })
                }
                "cap" -> {
                    var big = emptyMap<String, Double>()
                    for (n in 0 until 520) big = LyricsText.nextNudges(big, "s$n", 0.25)
                    assertEquals(f[1].toInt(), big.size)
                    assertEquals(f[2], big.keys.first())
                }
                "say" -> assertEquals(row, f[2], LyricsText.describeShift(f[1].toDouble()))
                else -> error("unknown row " + f[0])
            }
        }
        assertEquals(true, rows.size > 6000)
    }
}
