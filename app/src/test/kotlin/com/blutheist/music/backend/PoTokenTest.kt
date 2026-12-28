package com.blutheist.music.backend

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PoTokenTest {
    private val long = "A".repeat(60)

    @Test fun arrayTakesFirstLongStringAndNumber() {
        val d = PoToken.integrityData("""["x", 5, "short", "$long", 43200]""")
        assertEquals(long, d["integrityToken"]!!.jsonPrimitive.content)
        assertEquals("5", d["estimatedTtlSecs"]!!.jsonPrimitive.content)
        assertEquals(long, d["websafeFallbackToken"]!!.jsonPrimitive.content)
    }

    @Test fun objectUsesIntegrityTokenOrToken() {
        assertEquals(long, PoToken.integrityData("""{"integrityToken":"$long","estimatedTtlSecs":10}""")["integrityToken"]!!.jsonPrimitive.content)
        assertEquals(long, PoToken.integrityData("""{"token":"$long"}""")["integrityToken"]!!.jsonPrimitive.content)
    }

    @Test fun badAnswersAreRejected() {
        for (raw in listOf("not json", "42", "[]", """["short"]""", """{"x":1}""", """{"estimatedTtlSecs":1}""")) {
            try { PoToken.integrityData(raw); fail("accepted $raw") } catch (_: IllegalStateException) { }
        }
    }

    @Test fun onlyWebClientsCarryAPoToken() {
        assertTrue(StreamClient.WEB.needsPoToken); assertTrue(StreamClient.YTMUSIC.needsPoToken)
        assertFalse(StreamClient.IOS.needsPoToken); assertFalse(StreamClient.ANDROID_VR.needsPoToken)
        val body = StreamClient.WEB.body("abc", "vd", "US", "en", "TOK")
        assertEquals("TOK", kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["serviceIntegrityDimensions"]!!.jsonObject["poToken"]!!.jsonPrimitive.content)
        assertFalse(StreamClient.WEB.body("abc", "vd", "US", "en").contains("serviceIntegrityDimensions"))
    }
}
