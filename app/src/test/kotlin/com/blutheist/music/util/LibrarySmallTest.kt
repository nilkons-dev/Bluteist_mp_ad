package com.blutheist.music.util

import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySmallTest {
    private fun unhex(s: String): String? = if (s == "-") null else s.split(".").filter { it.isNotEmpty() }.map { it.toInt(16).toChar() }.joinToString("")
    private fun keys(s: String) = s.map { it.toString() }

    @Test
    fun matchesTheOriginal() {
        val rows = javaClass.classLoader!!.getResource("smalllib_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        for (row in rows) {
            val f = row.split("\t")
            when (f[0]) {
                "arrange" -> assertEquals(row, keys(f[3]), LibraryOrder.arrange(keys(f[1]), keys(f[2])))
                "move" -> {
                    val (from, to) = f[2].split(",").map { it.toInt() }
                    assertEquals(row, keys(f[3]), LibraryOrder.moveKey(keys(f[1]), from, to))
                }
                "avatar" -> {
                    val (color, letter) = AvatarLetter.of(f[1] == "1", unhex(f[2]), unhex(f[3]))
                    assertEquals(row, f[4].toLong(16), color and 0xffffffL)
                    assertEquals(row, unhex(f[5]), letter)
                }
                else -> error("unknown row " + f[0])
            }
        }
        assertEquals(true, rows.size > 1500)
    }
}
