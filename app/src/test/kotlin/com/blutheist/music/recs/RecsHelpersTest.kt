package com.blutheist.music.recs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure helpers of the recs orchestration (no native code): query keys and the artist-bundle harvest. Written, not yet run. */
class RecsHelpersTest {
    @Test fun usableQueryRules() {
        assertTrue(QueryCache.usable("lofi"))
        assertFalse(QueryCache.usable("ab"))
        assertFalse(QueryCache.usable("https://x.y"))
        assertFalse(QueryCache.usable("12345"))
    }

    @Test fun latestQueriesDedupeAndCap() {
        val out = QueryCache.latest(listOf("Lofi  Beats", "lofi beats", "ab", "arijit", "pritam", "kaavish", "atif", "extra"))
        assertEquals(listOf("Lofi  Beats", "arijit", "pritam", "kaavish"), out)
    }

    @Test fun harvestPicksAlbumsRelatedAndPlaylists() {
        val page = Json.parseToJsonElement(
            """{"artist":{"name":"A","thumb":"t"},"songs":[{"id":"s1"}],"shelves":[{"items":[
              {"kind":"album","album":{"id":"al1"}},{"kind":"album","album":{"id":"al1"}},
              {"kind":"artist","artist":{"id":"UC9"}},{"kind":"artist","artist":{"id":"UC1"}},
              {"kind":"playlist","playlist":{"id":"p1","thumb":"x"}},{"kind":"playlist","playlist":{"id":"p2","thumb":""}}]}]}"""
        ).jsonObject
        val b: JsonObject = BundleCache.harvest(page, "UC1", 5L)
        assertEquals(1, b["albums"]!!.jsonArray.size)
        assertEquals(listOf("UC9"), b["related"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals(1, b["playlists"]!!.jsonArray.size)
        assertEquals("A", b["name"]!!.jsonPrimitive.content)
    }
}
