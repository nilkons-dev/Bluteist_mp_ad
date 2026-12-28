package com.blutheist.music.backend

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.blutheist.music.util.LogFailures
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What the BotGuard VM must be run by: a real browser engine (the page of `assets/po/po-page.js`). */
interface BotGuardRunner {
    /** `window.__bgParseLoose(text)` → JSON text. */
    suspend fun parseLoose(text: String): String
    /** `window.__bgSnapshot({program, globalName, interpreterJS, ytcfg})` → the BotGuard response. */
    suspend fun snapshot(program: String, globalName: String, interpreterJs: String, ytcfgJson: String?): String
    /** `window.__bgMint(integrityTokenData, contentBinding)` → the websafe PO token. */
    suspend fun mint(integrityTokenDataJson: String, contentBinding: String): String
}

/**
 * PO token minting (electron/po-token.ts). YouTube gates the web clients' stream URLs behind BotGuard tokens. Recipe:
 * the YouTube homepage's own (ytcfg, ytAtN challenge) pair (fallback `/att/get`) → BotGuard snapshot in a page whose
 * origin is https://www.youtube.com → GenerateIT with YouTube's request key → WebPO token bound to the visitor data.
 * Tokens are IP-bound and cached for 3 h; one mint at a time.
 */
class PoToken(
    http: OkHttpClient,
    private val runner: BotGuardRunner,
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + LogFailures),
    private val log: (String) -> Unit = {},
) {
    private val http = http.newBuilder().callTimeout(FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var cached: Minted? = null
    private var minting: Deferred<Minted>? = null

    private class Minted(val poToken: String, val visitorData: String, val mintedAt: Long)
    private class Challenge(val program: String, val globalName: String, val interpreterJs: String, val ytcfgJson: String?)

    /** A cached token for [visitorData], minted when missing, stale or for another visitor. */
    suspend fun get(visitorData: String): String {
        val job = synchronized(lock) {
            cached?.let { if (it.visitorData == visitorData && now() - it.mintedAt < TOKEN_TTL_MS) return it.poToken }
            minting ?: scope.async { mint(visitorData) }.also { d ->
                minting = d
                d.invokeOnCompletion { synchronized(lock) { if (minting === d) minting = null } }
            }
        }
        val result = job.await()
        synchronized(lock) { cached = result }
        return result.poToken
    }

    /** Drops the cached token so the next call mints a fresh one. */
    fun invalidate() = synchronized(lock) { cached = null }

    private suspend fun mint(visitorData: String): Minted {
        val challenge = fromHomepage() ?: fromAttGet() ?: throw IllegalStateException("Could not obtain a BotGuard challenge")
        try {
            return mintWith(challenge, visitorData)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (challenge.ytcfgJson != null) {
                log("homepage-challenge mint failed, retrying with att/get: ${e.message}")
                fromAttGet()?.let { return mintWith(it, visitorData) }
            }
            throw e
        }
    }

    private suspend fun fetch(request: Request): String = http.newCall(request).awaitResponse().use { it.body?.string().orEmpty() }

    private suspend fun fromHomepage(): Challenge? = try {
        val html = fetch(Request.Builder().url("https://www.youtube.com").header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.7").header("User-Agent", UA).build())
        val ytcfg = YTCFG.find(html)?.groupValues?.get(1)?.let { s ->
            try { json.parseToJsonElement(s).takeIf { it is JsonObject }?.toString() } catch (_: Exception) { null }
        }
        val att = ATN.find(html)?.groupValues?.get(1)
        if (att == null) { log("homepage challenge: no ytAtN payload"); null }
        else {
            val parsed = json.parseToJsonElement(runner.parseLoose(att)) as? JsonObject
            challengeOf((parsed?.get("R") as? JsonObject)?.get("bgChallenge") as? JsonObject, ytcfg)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("homepage challenge fetch failed: ${e.message}"); null
    }

    private suspend fun fromAttGet(): Challenge? = try {
        val body = buildJsonObject {
            put("context", buildJsonObject { put("client", buildJsonObject { put("clientName", "WEB"); put("clientVersion", "2.20260817.01.00") }) })
            put("engagementType", "ENGAGEMENT_TYPE_UNBOUND")
        }.toString()
        val text = fetch(waa(Request.Builder().url("https://www.youtube.com/youtubei/v1/att/get?prettyPrint=false")).post(body.toRequestBody(JSON_TYPE)).build())
        challengeOf((json.parseToJsonElement(text) as? JsonObject)?.get("bgChallenge") as? JsonObject, null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("att/get challenge failed: ${e.message}"); null
    }

    private suspend fun challengeOf(bg: JsonObject?, ytcfg: String?): Challenge? {
        val program = bg?.str("program"); val globalName = bg?.str("globalName")
        if (program.isNullOrEmpty() || globalName.isNullOrEmpty()) { log("challenge: missing program/globalName"); return null }
        var js = (bg["interpreterJavascript"] as? JsonObject)?.str("privateDoNotAccessOrElseSafeScriptWrappedValue")
        if (js.isNullOrEmpty()) {
            val wrapped = (bg["interpreterUrl"] as? JsonObject)?.str("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue")
            if (wrapped.isNullOrEmpty()) { log("challenge: no interpreter available"); return null }
            js = fetch(Request.Builder().url("https:$wrapped").header("User-Agent", UA).build())
        }
        return Challenge(program, globalName, js, ytcfg)
    }

    private suspend fun mintWith(c: Challenge, visitorData: String): Minted {
        val response = runner.snapshot(c.program, c.globalName, c.interpreterJs, c.ytcfgJson)
        if (response.isEmpty()) throw IllegalStateException("BotGuard snapshot returned nothing")
        val body = buildJsonArray { add(JsonPrimitive(REQUEST_KEY)); add(JsonPrimitive(response)) }.toString()
        val raw = fetch(waa(Request.Builder().url(GENERATE_IT)).post(body.toRequestBody(JSON_TYPE)).build())
        val data = integrityData(raw)
        val token = runner.mint(data.toString(), visitorData)
        if (token.isEmpty()) throw IllegalStateException("Minting returned no token")
        return Minted(token, visitorData, now())
    }

    private fun waa(b: Request.Builder) = b.header("Content-Type", "application/json+protobuf")
        .header("X-Goog-Api-Key", GOOG_API_KEY).header("X-User-Agent", "grpc-web-javascript/0.1").header("User-Agent", UA)

    companion object {
        const val FETCH_TIMEOUT_MS = 15_000L
        const val TOKEN_TTL_MS = 3 * 60 * 60 * 1000L
        const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        const val GOOG_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        const val GENERATE_IT = "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/GenerateIT"
        const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val JSON_TYPE = "application/json+protobuf".toMediaType()
        private val YTCFG = Regex("""ytcfg\.set\(\s*(\{.+?\})\s*\);""", RegexOption.DOT_MATCHES_ALL)
        private val ATN = Regex("""window\.ytAtN\(\s*(\{[\s\S]*?\})\s*\)""")

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        /** The integrity-token data of a GenerateIT answer (array: first string ≥40 chars; object: integrityToken/token). */
        internal fun integrityData(raw: String): JsonObject {
            val parsed = try { Json.parseToJsonElement(raw) } catch (_: Exception) {
                throw IllegalStateException("GenerateIT returned non-JSON: ${raw.take(120)}")
            }
            var token: String? = null
            var ttl: JsonElement = JsonNull
            var threshold: JsonElement = JsonNull
            when (parsed) {
                is JsonArray -> {
                    token = parsed.firstOrNull { it is JsonPrimitive && it.isString && it.content.length >= 40 }?.let { (it as JsonPrimitive).content }
                    ttl = parsed.firstOrNull { it is JsonPrimitive && !it.isString && it.content.toDoubleOrNull() != null } ?: JsonNull
                }
                is JsonObject -> {
                    token = parsed.str("integrityToken") ?: parsed.str("token")
                    ttl = parsed["estimatedTtlSecs"] ?: JsonNull
                    threshold = parsed["mintRefreshThreshold"] ?: JsonNull
                    if (token == null && ttl is JsonNull) throw IllegalStateException("GenerateIT unexpected object: ${raw.take(160)}")
                }
                else -> throw IllegalStateException("GenerateIT unexpected response: ${raw.take(160)}")
            }
            if (token == null) throw IllegalStateException("GenerateIT returned no integrity token: ${raw.take(200)}")
            return buildJsonObject {
                put("integrityToken", token); put("estimatedTtlSecs", ttl)
                put("mintRefreshThreshold", threshold); put("websafeFallbackToken", token)
            }
        }
    }
}

/**
 * The hidden-WebView [BotGuardRunner]. The page is loaded with a youtube.com base URL (BotGuard scores snapshots from other
 * origins as invalid); its network is limited to Google/YouTube hosts. Everything runs on the main thread, calls are one by one.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewBotGuard(private val context: Context) : BotGuardRunner {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var ready: CompletableDeferred<Unit>? = null
    private val pending = HashMap<Int, CompletableDeferred<String>>()
    private var nextId = 1
    private val gate = kotlinx.coroutines.sync.Mutex()

    private inner class Bridge {
        @JavascriptInterface fun done(id: Int, ok: Boolean, value: String) {
            main.post { synchronized(pending) { pending[id] }?.let { if (ok) it.complete(value) else it.completeExceptionally(IllegalStateException(value)) } }
        }
    }

    private suspend fun ensure() {
        val r = ready ?: CompletableDeferred<Unit>().also { d ->
            ready = d
            main.post {
                try {
                    val wv = WebView(context.applicationContext)
                    wv.settings.javaScriptEnabled = true
                    wv.settings.userAgentString = PoToken.UA
                    wv.settings.allowFileAccess = false
                    wv.settings.allowContentAccess = false
                    wv.addJavascriptInterface(Bridge(), "Native")
                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val u = request.url
                            val host = u.host.orEmpty()
                            val allowed = u.scheme == "https" && (host == "youtube.com" || host.endsWith(".youtube.com") ||
                                host.endsWith(".google.com") || host.endsWith(".googleapis.com") || host.endsWith(".gstatic.com") ||
                                host.endsWith(".googlevideo.com") || host.endsWith(".ytimg.com"))
                            return if (allowed) null else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                        }
                        override fun onPageFinished(view: WebView, url: String?) { d.complete(Unit) }
                    }
                    val script = context.assets.open("po/po-page.js").bufferedReader().use { it.readText() }
                    web = wv
                    wv.loadDataWithBaseURL("https://www.youtube.com", "<!doctype html><html><head><meta charset=\"utf-8\"></head><body><script>$script</script></body></html>", "text/html", "utf-8", null)
                } catch (e: Exception) { d.completeExceptionally(e) }
            }
        }
        r.await()
    }

    /** Runs the JS expression [expr] (a promise or value) and returns its string result; one call at a time. */
    private suspend fun run(expr: String): String = gate.withLock {
        ensure()
        val d = CompletableDeferred<String>()
        val id = synchronized(pending) { val i = nextId++; pending[i] = d; i }
        val js = "Promise.resolve().then(function(){return $expr}).then(function(v){Native.done($id,true,String(v))},function(e){Native.done($id,false,String(e&&e.message||e))})"
        main.post { web?.evaluateJavascript(js, null) ?: d.completeExceptionally(IllegalStateException("WebView gone")) }
        try { withTimeout(60_000) { d.await() } } finally { synchronized(pending) { pending.remove(id) } }
    }

    override suspend fun parseLoose(text: String) = run("window.__bgParseLoose(${quote(text)})")

    override suspend fun snapshot(program: String, globalName: String, interpreterJs: String, ytcfgJson: String?): String {
        val arg = buildJsonObject {
            put("program", program); put("globalName", globalName); put("interpreterJS", interpreterJs)
            put("ytcfg", ytcfgJson?.let { Json.parseToJsonElement(it) } ?: JsonNull)
        }.toString()
        return run("window.__bgSnapshot(${escapeLs(arg)})")
    }

    override suspend fun mint(integrityTokenDataJson: String, contentBinding: String): String =
        run("window.__bgMint(${escapeLs(integrityTokenDataJson)},${quote(contentBinding)})")

    private fun escapeLs(s: String) = s.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    /** A JS string literal (JSON string syntax is valid JS; U+2028/2029 escaped for old engines). */
    private fun quote(s: String): String = escapeLs(JsonPrimitive(s).toString())

    /** Frees the WebView (e.g. after minting); the next call creates a new one. */
    fun release() {
        main.post { web?.destroy(); web = null; ready = null }
    }
}
