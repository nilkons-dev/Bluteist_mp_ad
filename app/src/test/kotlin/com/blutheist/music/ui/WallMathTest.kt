package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Golden frames of CoverWall's row motion (tools/golden-generators/gen_wall.mjs). */
class WallMathTest {
    @Test fun matchesTheOriginal() {
        val cases = javaClass.classLoader!!.getResource("wall_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(500, cases.size)
        for (line in cases) {
            val f = line.split("\t").map { it.toDouble() }
            val r = WallMath.Row(f[0], f[1], f[2], f[3], f[4] == 1.0)
            WallMath.step(r, f[5], f[6] == 1.0)
            assertEquals(line, f[7], r.off, 1e-9)
            assertEquals(line, f[8], r.vel, 1e-9)
        }
    }

    @Test fun drum() {
        assertEquals(5, CoverDrum.rings.size)
        assertEquals(listOf(12), CoverDrum.rings.map { it.size }.distinct())
        assertEquals("x=w240-h240-l80-rj", WallMath.art("x=w544-h544-l90-rj"))
    }
}
