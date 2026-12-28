package com.blutheist.music.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class LockArtTest {
    /** Golden rows: offline flag, input, what the original lockScreenArt returned (local covers at the loopback address). */
    @Test
    fun matchesTheOriginal() {
        val rows = javaClass.classLoader!!.getResource("lockart_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(36, rows.size)
        for (row in rows) {
            val (offline, input, expected) = row.split("\t")
            assertEquals(row, expected, LockArt.address(input, offline == "1") { "http://127.0.0.1:1/art/$it" })
        }
    }

    @Test
    fun localCoverIsItsFileAndNothingWhenGone() {
        val src = "localart://0123456789abcdef.jpg"
        assertEquals("file:///art/0123456789abcdef.jpg", LockArt.address(src, false) { "file:///art/$it" })
        assertEquals("", LockArt.address(src, true) { "file:///art/$it" })
        assertEquals("", LockArt.address(src, false) { null })
    }
}
