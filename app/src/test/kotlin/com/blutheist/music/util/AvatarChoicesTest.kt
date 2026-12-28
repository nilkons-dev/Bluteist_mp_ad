package com.blutheist.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarChoicesTest {
    private val nul = "\u2205"
    private fun n(s: String) = if (s == nul) null else s

    @Test
    fun matchesTheOriginal() {
        val rows = javaClass.classLoader!!.getResource("avatars_golden.tsv")!!.readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(53, rows.size)
        for (row in rows) {
            val c = row.split("\t")
            when (c[0]) {
                "isChoice" -> assertEquals(row, c[2].toBoolean(), AvatarChoices.isChoice(c[1]))
                "key" -> assertEquals(row, n(c[3]), AvatarChoices.key(n(c[1]), n(c[2])))
                "random" -> assertEquals(row, c[2], AvatarChoices.random { c[1].toDouble() })
                "builtInChoice" -> assertEquals(row, c[2], AvatarChoices.builtIn(c[1]))
                "customChoice" -> assertEquals(row, c[2], AvatarChoices.custom(c[1]))
                "limit" -> assertEquals(row, c[2].toBoolean(), AvatarChoices.isChoice("c:data:image/" + "x".repeat(c[1].toInt() - 13)))
                else -> error(row)
            }
        }
    }

    @Test
    fun readsTheChoiceBack() {
        assertEquals("03_sleepy_cat", AvatarChoices.builtInId(AvatarChoices.builtIn("03_sleepy_cat")))
        assertNull(AvatarChoices.builtInId("b:nope"))
        assertNull(AvatarChoices.builtInId(null))
        assertEquals("data:image/png;base64,QQ", AvatarChoices.customDataUrl(AvatarChoices.custom("data:image/png;base64,QQ")))
        assertNull(AvatarChoices.customDataUrl("b:01_leaping_cat"))
        assertEquals(10, AvatarChoices.ALL.size)
    }
}
