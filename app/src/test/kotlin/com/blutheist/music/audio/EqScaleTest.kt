package com.blutheist.music.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class EqScaleTest {
    @Test
    fun matchesTheOriginal() {
        val rows = javaClass.classLoader!!.getResource("eqscale_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(165, rows.size)
        for (row in rows) {
            val (g, h, thumb, y) = row.split("\t").map { it.toDouble() }
            assertEquals(row, y, EqScale.y(g, h, thumb), 0.0)
        }
    }
}
