package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Golden run of Home's greeting, `buildQuickPicks` and `YouMayLike` rows (tools/golden-generators/gen_home.mjs). */
class HomeMathTest {
    private fun list(s: String) = s.split(",").filter { it.isNotEmpty() }
    private fun ids(s: String) = s.split(",")

    @Test fun matchesTheOriginal() {
        val cases = javaClass.classLoader!!.getResource("home_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(424, cases.size)
        for (line in cases) {
            val f = line.split("\t")
            when (f[0]) {
                "g" -> assertEquals(line, f[2], HomeMath.greeting(f[1].toInt()))
                "q" -> {
                    // a song with no id is an empty field between commas: it must reach the function
                    fun songs(s: String) = if (s.isEmpty()) emptyList() else ids(s)
                    val got = HomeMath.quickPicks(songs(f[1]), songs(f[2]), songs(f[3]), { it.removeSuffix("!") }, { it.endsWith("!") })
                    assertEquals(line, f[4], got.joinToString(","))
                }
                else -> {
                    val rows = if (f[1].isEmpty()) emptyList() else f[1].split(";").map(::list)
                    val got = HomeMath.mayLikeRows(rows, list(f[2])) { it }
                    assertEquals(line, f[3], got.joinToString(";") { (n, t) -> "$n:${t.joinToString(",")}" })
                }
            }
        }
    }
}
