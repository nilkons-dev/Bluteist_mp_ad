package com.blutheist.music.backend

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class InnerTubeTest {
    private lateinit var server: MockWebServer
    private val apiHits = AtomicInteger()
    private var apiHandler: (RecordedRequest, Int) -> MockResponse = { _, _ -> MockResponse().setBody("""{"ok":true}""") }
    private val home = """<script>ytcfg.set({"INNERTUBE_API_KEY":"AIzaSyTESTKEYTESTKEYTESTKEYTESTKEY12345","INNERTUBE_CONTEXT_CLIENT_VERSION":"1.20250101.01.00","VISITOR_DATA":"CgtVSVNJVEUw%3D="})</script>"""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path!!.startsWith("/youtubei/")) apiHandler(request, apiHits.incrementAndGet()) else MockResponse().setBody(home)
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun tube() = InnerTube(country = "BD", language = "bn", baseUrl = server.url("/").toString().trimEnd('/'))
    private fun body(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.body.readUtf8()).jsonObject

    private fun apiRequest(): RecordedRequest {
        while (true) {
            val r = server.takeRequest()
            if (r.path!!.startsWith("/youtubei/")) return r
        }
    }

    @Test fun searchSendsWebRemixContextAndFilter() = runBlocking {
        val out = tube().search("lana", SearchFilters.PARAMS["songs"])
        assertEquals("""{"ok":true}""", out)
        val r = apiRequest()
        assertTrue(r.path!!.startsWith("/youtubei/v1/search?"))
        assertTrue(r.path!!.contains("key=AIzaSyTESTKEYTESTKEYTESTKEYTESTKEY12345"))
        val b = body(r)
        val c = b["context"]!!.jsonObject["client"]!!.jsonObject
        assertEquals("WEB_REMIX", c["clientName"]!!.jsonPrimitive.content)
        assertEquals("1.20250101.01.00", c["clientVersion"]!!.jsonPrimitive.content)
        assertEquals("bn", c["hl"]!!.jsonPrimitive.content)
        assertEquals("BD", c["gl"]!!.jsonPrimitive.content)
        assertEquals("CgtVSVNJVEUw%3D=", c["visitorData"]!!.jsonPrimitive.content)
        assertEquals("lana", b["query"]!!.jsonPrimitive.content)
        assertEquals("EgWKAQIIAWoKEAkQChAFEAMQBA==", b["params"]!!.jsonPrimitive.content)
        assertEquals("67", r.getHeader("X-YouTube-Client-Name"))
        assertEquals("CgtVSVNJVEUw%3D=", r.getHeader("X-Goog-Visitor-Id"))
        assertEquals(server.url("/").toString().trimEnd('/'), r.getHeader("Origin"))
    }

    @Test fun allFilterOmitsParams() = runBlocking {
        tube().search("x", SearchFilters.PARAMS["all"])
        assertNull(body(apiRequest())["params"])
    }

    @Test fun continuationAndSuggestionsAndBrowse() = runBlocking {
        val t = tube()
        t.searchContinuation("TOK"); assertEquals("TOK", body(apiRequest())["continuation"]!!.jsonPrimitive.content)
        t.searchSuggestions("la"); val r = apiRequest()
        assertTrue(r.path!!.startsWith("/youtubei/v1/music/get_search_suggestions?")); assertEquals("la", body(r)["input"]!!.jsonPrimitive.content)
        t.browse("FEmusic_charts", "PRM"); val b = body(apiRequest())
        assertEquals("FEmusic_charts", b["browseId"]!!.jsonPrimitive.content); assertEquals("PRM", b["params"]!!.jsonPrimitive.content)
        t.browseContinuation("C2"); assertEquals("C2", body(apiRequest())["continuation"]!!.jsonPrimitive.content)
    }

    @Test fun radioBodyMatchesTheOriginal() = runBlocking {
        val t = tube()
        t.radio("abc"); val first = body(apiRequest())
        assertEquals("RDAMVM" + "abc", first["playlistId"]!!.jsonPrimitive.content)
        assertTrue(first["enablePersistentPlaylistPanel"]!!.jsonPrimitive.boolean)
        assertEquals("AUTOMIX_SETTING_NORMAL", first["tunerSettingValue"]!!.jsonPrimitive.content)
        val cfg = first["watchEndpointMusicSupportedConfigs"]!!.jsonObject["watchEndpointMusicConfig"]!!.jsonObject
        assertEquals("MUSIC_VIDEO_TYPE_ATV", cfg["musicVideoType"]!!.jsonPrimitive.content)
        assertNull(first["continuation"])
        t.radio("abc", "NEXT"); assertEquals("NEXT", body(apiRequest())["continuation"]!!.jsonPrimitive.content)
        t.nextForCredits("abc"); val c = body(apiRequest())
        assertNull(c["enablePersistentPlaylistPanel"]); assertEquals("abc", c["videoId"]!!.jsonPrimitive.content)
    }

    @Test fun retriesOnServerErrorOnce() = runBlocking {
        apiHandler = { _, n -> if (n == 1) MockResponse().setResponseCode(503) else MockResponse().setBody("""{"n":$n}""") }
        assertEquals("""{"n":2}""", tube().browse("x"))
        assertEquals(2, apiHits.get())
    }

    @Test fun clientErrorIsFinal() = runBlocking {
        apiHandler = { _, _ -> MockResponse().setResponseCode(404) }
        try { tube().browse("x"); fail("should throw") } catch (e: InnerTubeException) { assertEquals(404, e.status) }
        assertEquals(1, apiHits.get())
    }

    @Test fun forbiddenRefreshesSessionOnceThenSucceeds() = runBlocking {
        apiHandler = { _, n -> if (n == 1) MockResponse().setResponseCode(403) else MockResponse().setBody("""{"ok":2}""") }
        assertEquals("""{"ok":2}""", tube().search("q"))
        assertEquals(2, apiHits.get())
    }

    @Test fun persistentForbiddenFailsAfterOneRefresh() = runBlocking {
        apiHandler = { _, _ -> MockResponse().setResponseCode(403) }
        try { tube().search("q"); fail("should throw") } catch (e: InnerTubeException) { assertEquals(403, e.status) }
        assertEquals(2, apiHits.get())
    }

    @Test fun missingBootstrapPageFallsBackToPinnedValues() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path!!.startsWith("/youtubei/")) MockResponse().setBody("{}") else MockResponse().setResponseCode(500)
        }
        val t = tube()
        t.search("q")
        val c = body(apiRequest())["context"]!!.jsonObject["client"]!!.jsonObject
        assertEquals(InnerTube.FALLBACK_VERSION, c["clientVersion"]!!.jsonPrimitive.content)
        assertNull(c["visitorData"])
        assertNull(t.visitorData())
    }

    @Test fun marketResolution() {
        assertEquals("BD", Market.resolve(" bd ", "America/New_York"))
        assertEquals("IN", Market.resolve(null, "Asia/Kolkata"))
        assertEquals("BD", Market.resolve("", "Asia/Dhaka"))
        assertEquals("US", Market.resolve("xx1", "Mars/Base"))
        assertNotNull(Market.fromDevice())
    }
}
