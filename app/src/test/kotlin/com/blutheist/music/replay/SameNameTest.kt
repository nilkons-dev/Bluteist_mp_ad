package com.blutheist.music.replay

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values come from running the original `sameName` in Node. */
class SameNameTest {
    @Test fun matchesTheOriginal() {
        listOf(
            Triple("Mumford & Sons", "Mumford and Sons", true),
            Triple("Earth, Wind & Fire", "Earth Wind and Fire", true),
            Triple("Luis Fonsi & Daddy Yankee", "Luis Fonsi", false),
            Triple("ＡＢＣ & Co.", "abc and co", true),
            Triple("অর্ণব & বন্ধুরা", "অর্ণব and বন্ধুরা", true),
            Triple("Simon & Garfunkel", "SIMON&GARFUNKEL", true),
            Triple("AC/DC", "ACDC", false),
        ).forEach { (a, b, same) -> assertEquals("$a | $b", same, sameName(a, b)) }
    }
}
