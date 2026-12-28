package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Golden run of the Crate's cover layout (tools/golden-generators/gen_crate.mjs). */
class CrateMathTest {
    @Test fun matchesTheOriginal() {
        val cases = javaClass.classLoader!!.getResource("crate_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(600, cases.size)
        for (line in cases) {
            val f = line.split("\t")
            val p = CrateMath.pose(f[0].toInt(), f[1].toInt(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5] == "1")
            if (f[6] == "-") {
                assertEquals(line, null, p)
                continue
            }
            val want = f[6].split(",").map { it.toDouble() }
            val got = listOf(p!!.x, p.y, p.z, p.ry, p.scale, p.opacity, p.dim)
            for (k in want.indices) assertEquals("$line #$k", want[k], got[k], 1e-9)
        }
    }
}
