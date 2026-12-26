package com.blutheist.music.covers

import org.junit.Assert.assertEquals
import org.junit.Test

/** Against the original TypeScript (tools/golden-generators/gen_covers.mjs). */
class CoversTest {
    private val rows = javaClass.getResource("/covers_golden.tsv")!!.readText().trimEnd('\n').split('\n').map { it.split('\t') }

    @Test fun frontTile() {
        for (r in rows.filter { it[0] == "front" }) assertEquals(r.toString(), r[3].toInt(), CoverDrum.frontTile(r[1].toDouble(), r[2].toInt()))
    }

    @Test fun drumArtAndData() {
        val art = rows.filter { it[0] == "art" }
        assertEquals(art.map { it[1] }, CoverDrum.drum.flatten().map { it.art })
        for (r in art) assertEquals(r[2], CoverDrum.drumArt(r[1]))
        assertEquals(5, CoverDrum.rings)
        assertEquals(CoverDrum.warmOrder().size, CoverDrum.warmOrder().distinct().size)
    }

    @Test fun playlist() {
        fun list(s: String) = if (s.isEmpty()) emptyList() else s.split(',')
        // a list holding one empty thumb also joins to "", which gives the same result
        for (r in rows.filter { it[0] == "playlist" }) assertEquals(r.toString(), list(r[4]), playlistCovers(r[1], r[2], list(r[3])))
    }
}
