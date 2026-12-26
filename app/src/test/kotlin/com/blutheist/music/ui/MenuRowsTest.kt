package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Golden run of components/ContextMenu.tsx `rows` (tools/golden-generators/gen_menurows.mjs). */
class MenuRowsTest {
    @Test fun matchesTheOriginal() {
        val cases = javaClass.classLoader!!.getResource("menurows_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(600, cases.size)
        for (line in cases) {
            val (items, after, expected) = line.split("\t")
            val got = menuEntries(
                items.map { it.digitToInt() }, { it and 1 != 0 }, { it and 2 != 0 }, { it and 4 != 0 }, after == "1",
            ).joinToString(",") {
                val tag = when (it) { is MenuEntry.Line -> "L"; is MenuEntry.Caption -> "C"; is MenuEntry.Row -> "R" }
                "$tag${it.index}"
            }
            assertEquals(line, expected, got)
        }
    }
}
