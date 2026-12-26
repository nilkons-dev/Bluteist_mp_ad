package com.blutheist.music.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class StringSimTest {
    @Test fun matchesOriginal() {
        val f = listOf("test/resources/stringwave_golden.tsv", "src/test/resources/stringwave_golden.tsv", "app/src/test/resources/stringwave_golden.tsv").map(::File).first { it.exists() }
        f.readLines().filter { it.isNotBlank() }.forEach { line ->
            val n = line.split('\t').map { it.toDouble() }
            val s = StringSim()
            s.pluck(n[1], n[2], n[3], n[0])
            repeat(n[4].toInt()) { s.step(n[5]) }
            listOf(1, 50, 115, 230, 345, 458).forEachIndexed { k, i -> assertEquals(line, n[6 + k], s.y[i].toDouble(), 1e-6) }
        }
    }
}
