package com.blutheist.music.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class BlendTest {
    private fun grid(e: kotlinx.serialization.json.JsonElement?) = (e as? JsonObject)?.let { BeatGrid(it["bpm"]!!.jsonPrimitive.content.toDouble(), it["at"]!!.jsonPrimitive.content.toDouble()) }
    private fun analysis(e: kotlinx.serialization.json.JsonElement?): TrackAnalysis? {
        val o = e as? JsonObject ?: return null
        return TrackAnalysis(o["head"]!!.jsonPrimitive.content.toDouble(), o["tail"]!!.jsonPrimitive.content.toDouble(), -14.0, null, grid(o["intro"]), grid(o["outro"]))
    }

    /** The cases come from the ORIGINAL planBlend (tools/golden-generators/gen_blend.mjs). */
    @Test fun planMatchesOriginal() {
        val text = javaClass.getResource("/blend_golden.json")!!.readText()
        val cases = Json.parseToJsonElement(text).jsonArray
        assertEquals(400, cases.size)
        for ((i, c) in cases.withIndex()) {
            val o = c.jsonObject
            val p = Blend.plan(analysis(o["out"]), o["outDuration"]!!.jsonPrimitive.content.toDouble(), analysis(o["inc"]), o["blendSec"]!!.jsonPrimitive.content.toDouble(),
                o["edges"]!!.jsonPrimitive.content.toBoolean(), o["beats"]!!.jsonPrimitive.content.toBoolean())
            val want = o["want"]!!.jsonObject
            assertEquals("case $i outAt", want["outAt"]!!.jsonPrimitive.content.toDouble(), p.outAt, 1e-9)
            assertEquals("case $i inAt", want["inAt"]!!.jsonPrimitive.content.toDouble(), p.inAt, 1e-9)
        }
    }

    @Test fun fadeMs() {
        assertEquals(0, Blend.fadeMs(false, 0.0)); assertEquals(6000, Blend.fadeMs(true, 0.0))
        assertEquals(4500, Blend.fadeMs(false, 4.5)); assertEquals(4500, Blend.fadeMs(true, 4.5)); assertEquals(0, Blend.fadeMs(false, -2.0))
    }
}
