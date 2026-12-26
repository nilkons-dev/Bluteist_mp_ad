package com.blutheist.music.ui.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LucideDataTest {
    @Test fun `every icon has well formed path data`() {
        assertEquals(114, LucideData.shapes.size)
        val d = Regex("^[Mm][MmLlHhVvCcSsQqTtAaZz0-9 .eE+-]*$")
        for ((name, shapes) in LucideData.shapes) {
            assertTrue(name, shapes.isNotEmpty())
            for (s in shapes) assertTrue("$name: ${s.d}", d.matches(s.d))
        }
    }

    @Test fun `every menu icon name used by the app exists`() {
        // Gradle runs unit tests in app/, the pure-test script in app/src
        val root = listOf("src/main/kotlin", "main/kotlin").map(::File).first { it.isDirectory }
        val used = root.walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> Regex("\\bicon = \"([A-Za-z0-9]+)\"").findAll(f.readText()).map { it.groupValues[1] } }
            .toSet()
        assertTrue("no icon names found", used.isNotEmpty())
        assertEquals(emptySet<String>(), used - LucideData.shapes.keys)
    }
}
