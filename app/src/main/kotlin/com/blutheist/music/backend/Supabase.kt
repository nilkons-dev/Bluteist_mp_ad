package com.blutheist.music.backend

import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/** A server error; [message] reads as the server wrote it. */
class SupabaseException(message: String, val status: Int = 0) : Exception(message)

/** The signed-in session (supabase-js `Session`, the parts used). */
data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    /** seconds since the epoch */
    val expiresAt: Long,
    val userId: String,
    val userMetadata: JsonObject,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("access_token", accessToken); put("refresh_token", refreshToken); put("expires_at", expiresAt)
        put("user", buildJsonObject { put("id", userId); put("user_metadata", userMetadata) })
    }

    companion object {
        fun fromJson(o: JsonObject, nowMs: Long): AuthSession? {
            val at = (o["access_token"] as? JsonPrimitive)?.contentOrNull ?: return null
            val rt = (o["refresh_token"] as? JsonPrimitive)?.contentOrNull ?: return null
            val user = o["user"] as? JsonObject ?: return null
            val id = (user["id"] as? JsonPrimitive)?.contentOrNull ?: return null
            val exp = (o["expires_at"] as? JsonPrimitive)?.doubleOrNull?.toLong()
                ?: ((o["expires_in"] as? JsonPrimitive)?.doubleOrNull?.let { nowMs / 1000 + it.toLong() })
                ?: 0L
            return AuthSession(at, rt, exp, id, user["user_metadata"] as? JsonObject ?: JsonObject(emptyMap()))
        }
    }
}

/**
 * Blutheist's Supabase project over plain HTTPS (the original used supabase-js): GoTrue sign-in/refresh/PKCE, PostgREST tables
 * and functions, and a Realtime (Phoenix) channel. Implements [CloudRows] for [Sync] and [RoomBackend] for [Rooms]. Nothing here
 * is used while accounts are off (`BuildConfig.ACCOUNTS_ENABLED`).
 */
class Supabase(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val anonKey: String,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : CloudRows {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val root: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()

    @Volatile var session: AuthSession? = null
    /** Called whenever the session changes (sign-in, refresh, sign-out): persist it sealed. */
    @Volatile var onSession: (AuthSession?) -> Unit = {}
    private val refreshLock = Any()

    /* ---------------- plumbing ---------------- */

    private fun url(vararg segments: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val b = root.newBuilder()
        for (s in segments) for (p in s.split('/')) if (p.isNotEmpty()) b.addPathSegment(p)
        for ((k, v) in query) b.addQueryParameter(k, v)
        return b.build()
    }

    private fun message(body: String, status: Int): String {
        val o = try { json.parseToJsonElement(body) as? JsonObject } catch (_: Exception) { null }
        fun s(k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull
        return s("message") ?: s("msg") ?: s("error_description") ?: s("error") ?: "Request failed ($status)."
    }

    private fun parse(body: String): JsonElement = if (body.isBlank()) JsonNull else try { json.parseToJsonElement(body) } catch (_: Exception) { JsonNull }

    private suspend fun exec(build: (Request.Builder) -> Request.Builder, token: String?, retryOnAuth: Boolean = true): JsonElement {
        val tk = token ?: freshToken()
        val req = build(Request.Builder().header("apikey", anonKey).header("Authorization", "Bearer ${tk ?: anonKey}")).build()
        val (status, body) = withContext(Dispatchers.IO) { http.newCall(req).execute().use { r: Response -> r.code to (r.body?.string() ?: "") } }
        if (status == 401 && retryOnAuth && token == null && session != null) {
            if (refresh() != null) return exec(build, null, false)
        }
        if (status !in 200..299) throw SupabaseException(message(body, status), status)
        return parse(body)
    }

    private fun body(v: JsonElement) = v.toString().toRequestBody(jsonType)

    /** The access token, refreshed first when it is about to expire (supabase-js autoRefreshToken). */
    private suspend fun freshToken(): String? {
        val s = session ?: return null
        if (s.expiresAt > 0 && s.expiresAt * 1000 - now() < 60_000) return refresh()?.accessToken ?: s.accessToken
        return s.accessToken
    }

    /* ---------------- auth (GoTrue) ---------------- */

    private fun adopt(o: JsonObject): AuthSession? {
        val s = AuthSession.fromJson(o, now()) ?: return null
        session = s
        onSession(s)
        return s
    }

    /** Sign-up result: the session (null when the project wants email confirmation) and the new user's id. */
    data class SignUp(val userId: String?, val session: AuthSession?)

    suspend fun signUp(email: String, password: String): SignUp {
        val r = exec({ it.url(url("auth", "v1", "signup")).post(body(buildJsonObject { put("email", email); put("password", password) })) }, anonKey) as? JsonObject
            ?: throw SupabaseException("Sign-up failed — no user returned.")
        val s = if (r.containsKey("access_token")) adopt(r) else null
        val id = s?.userId ?: (r["id"] as? JsonPrimitive)?.contentOrNull ?: ((r["user"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
        return SignUp(id, s)
    }

    suspend fun signInPassword(email: String, password: String): AuthSession {
        val r = exec({ it.url(url("auth", "v1", "token", query = mapOf("grant_type" to "password"))).post(body(buildJsonObject { put("email", email); put("password", password) })) }, anonKey) as JsonObject
        return adopt(r) ?: throw SupabaseException("Sign-in failed.")
    }

    /** Takes a stored session and renews it when it is (nearly) expired (restore at boot). A network failure keeps the stored one. */
    suspend fun restore(stored: AuthSession): AuthSession? {
        session = stored
        if (stored.expiresAt * 1000 - now() < 60_000) { try { refresh() } catch (_: Exception) { /* offline: keep the stored session */ } }
        return session
    }

    private var refreshing: CompletableDeferred<AuthSession?>? = null

    suspend fun refresh(): AuthSession? {
        val mine = CompletableDeferred<AuthSession?>()
        val existing = synchronized(refreshLock) { refreshing ?: run { refreshing = mine; null } }
        if (existing != null) return existing.await()
        try {
            val rt = session?.refreshToken ?: return null.also { mine.complete(null) }
            val r = try {
                exec({ it.url(url("auth", "v1", "token", query = mapOf("grant_type" to "refresh_token"))).post(body(buildJsonObject { put("refresh_token", rt) })) }, anonKey, false) as? JsonObject
            } catch (e: SupabaseException) {
                if (e.status in 400..499) { session = null; onSession(null) }
                null
            }
            val s = r?.let { adopt(it) }
            mine.complete(s)
            return s
        } catch (e: Throwable) {
            mine.complete(null); throw e
        } finally {
            synchronized(refreshLock) { refreshing = null }
        }
    }

    /** PKCE: the authorize URL to open in the browser and the verifier to keep for [exchangeCode]. */
    data class OAuthStart(val url: String, val verifier: String)

    fun startGoogle(redirectTo: String): OAuthStart {
        val raw = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val u = url("auth", "v1", "authorize", query = mapOf(
            "provider" to "google", "redirect_to" to redirectTo,
            "code_challenge" to challenge, "code_challenge_method" to "s256",
            // Never silently reuse the browser's Google session: let the listener choose the account.
            "prompt" to "select_account",
        ))
        return OAuthStart(u.toString(), verifier)
    }

    suspend fun exchangeCode(code: String, verifier: String): AuthSession {
        val r = exec({ it.url(url("auth", "v1", "token", query = mapOf("grant_type" to "pkce"))).post(body(buildJsonObject { put("auth_code", code); put("code_verifier", verifier) })) }, anonKey) as JsonObject
        return adopt(r) ?: throw SupabaseException("Google sign-in didn't complete.")
    }

    suspend fun signOut() {
        val tk = session?.accessToken
        try { if (tk != null) exec({ it.url(url("auth", "v1", "logout")).post("{}".toRequestBody(jsonType)) }, tk, false) } finally { session = null; onSession(null) }
    }

    /* ---------------- PostgREST ---------------- */

    /** GET a table; `maybeSingle` style helpers below. */
    suspend fun select(table: String, columns: String, filters: Map<String, String> = emptyMap(), limit: Int? = null): JsonArray {
        val q = LinkedHashMap<String, String>().apply { put("select", columns); putAll(filters.mapValues { "eq.${it.value}" }); if (limit != null) put("limit", limit.toString()) }
        return exec({ it.url(url("rest", "v1", table, query = q)).get() }, null) as? JsonArray ?: JsonArray(emptyList())
    }

    /** `.maybeSingle()`: null when no row; an error when several. */
    suspend fun maybeSingle(table: String, columns: String, filters: Map<String, String>): JsonObject? {
        val rows = select(table, columns, filters, 2)
        if (rows.size > 1) throw SupabaseException("JSON object requested, multiple (or no) rows returned")
        return rows.firstOrNull() as? JsonObject
    }

    suspend fun insert(table: String, row: JsonObject) {
        exec({ it.url(url("rest", "v1", table)).header("Prefer", "return=minimal").post(body(row)) }, null)
    }

    suspend fun update(table: String, filters: Map<String, String>, patch: JsonObject) {
        exec({ it.url(url("rest", "v1", table, query = filters.mapValues { e -> "eq.${e.value}" })).header("Prefer", "return=minimal").patch(body(patch)) }, null)
    }

    /** `upsert`; [onConflict] = the unique columns (null: the primary key). */
    suspend fun upsertRow(table: String, row: JsonObject, onConflict: String? = null) {
        val q = if (onConflict != null) mapOf("on_conflict" to onConflict) else emptyMap()
        exec({ it.url(url("rest", "v1", table, query = q)).header("Prefer", "resolution=merge-duplicates,return=minimal").post(body(row)) }, null)
    }

    /* ---------------- CloudRows ---------------- */

    override suspend fun select(userId: String, withDates: Boolean): JsonElement =
        select("user_data", if (withDates) "store_name,payload,updated_at" else "store_name,payload", mapOf("user_id" to userId))

    override suspend fun upsert(userId: String, storeName: String, payload: JsonElement, updatedAtIso: String) {
        upsertRow("user_data", buildJsonObject { put("user_id", userId); put("store_name", storeName); put("payload", payload); put("updated_at", updatedAtIso) }, "user_id,store_name")
    }

    /* ---------------- rooms: functions + the private channel ---------------- */

    /** Rooms' view of this client: the signed-in user and whether it is a real account. Set by [Accounts]. */
    fun roomBackend(userId: () -> String?, isAccount: () -> Boolean): RoomBackend = object : RoomBackend {
        override val userId: String? get() = userId()
        override val isAccount: Boolean get() = isAccount()

        override suspend fun rpc(fn: String, args: JsonObject?): JsonElement = try {
            exec({ it.url(url("rest", "v1", "rpc", fn)).post(body(args ?: JsonObject(emptyMap()))) }, null)
        } catch (e: SupabaseException) { throw RoomRpcException(e.message ?: "") }

        override suspend fun listen(roomId: String, onState: (JsonElement) -> Unit, onStatus: (ChannelStatus) -> Unit): AutoCloseable =
            openChannel("room:$roomId", onState, onStatus)
    }

    private val refs = AtomicInteger(0)

    /** One Realtime (Phoenix) socket joined to a private broadcast channel; "state" broadcasts go to [onState]. */
    private suspend fun openChannel(name: String, onState: (JsonElement) -> Unit, onStatus: (ChannelStatus) -> Unit): AutoCloseable {
        val token = freshToken() ?: throw SupabaseException("Rooms need a Blutheist account: sign in first.")
        val wsUrl = root.newBuilder().addPathSegments("realtime/v1/websocket").addQueryParameter("apikey", anonKey).addQueryParameter("vsn", "1.0.0").build()
            .toString().replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val topic = "realtime:$name"
        val joinRef = refs.incrementAndGet().toString()
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        var heartbeat: Job? = null
        var joinTimeout: Job? = null
        fun end(status: ChannelStatus) { if (done.compareAndSet(false, true)) { heartbeat?.cancel(); joinTimeout?.cancel(); onStatus(status) } }
        fun frame(topic: String, event: String, payload: JsonElement, ref: String) = buildJsonObject { put("topic", topic); put("event", event); put("payload", payload); put("ref", ref) }.toString()
        val ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cfg = buildJsonObject {
                    put("config", buildJsonObject {
                        put("broadcast", buildJsonObject { put("ack", false); put("self", false) })
                        put("presence", buildJsonObject { put("key", "") })
                        put("postgres_changes", JsonArray(emptyList()))
                        put("private", true)
                    })
                    put("access_token", token)
                }
                webSocket.send(frame(topic, "phx_join", cfg, joinRef))
                heartbeat = scope.launch {
                    var sent = token
                    while (true) {
                        delay(25_000)
                        webSocket.send(frame("phoenix", "heartbeat", JsonObject(emptyMap()), refs.incrementAndGet().toString()))
                        // A renewed access token goes to the open channel, or the server would end it when the old one expires.
                        val cur = try { freshToken() } catch (_: Exception) { null }
                        if (cur != null && cur != sent) { sent = cur; webSocket.send(frame(topic, "access_token", buildJsonObject { put("access_token", cur) }, refs.incrementAndGet().toString())) }
                    }
                }
                joinTimeout = scope.launch { delay(10_000); end(ChannelStatus.Failed) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = try { json.parseToJsonElement(text) as? JsonObject } catch (_: Exception) { null } ?: return
                val event = (m["event"] as? JsonPrimitive)?.contentOrNull
                val payload = m["payload"] as? JsonObject
                when (event) {
                    "phx_reply" -> if ((m["topic"] as? JsonPrimitive)?.contentOrNull == topic && (m["ref"] as? JsonPrimitive)?.contentOrNull == joinRef) {
                        joinTimeout?.cancel()
                        if ((payload?.get("status") as? JsonPrimitive)?.contentOrNull == "ok") onStatus(ChannelStatus.Subscribed) else end(ChannelStatus.Failed)
                    }
                    "broadcast" -> {
                        if (payload != null && (payload["event"] as? JsonPrimitive)?.contentOrNull == "state") payload["payload"]?.let(onState)
                    }
                    "phx_error" -> end(ChannelStatus.Failed)
                    "phx_close" -> end(ChannelStatus.Closed)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(ChannelStatus.Failed)
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(ChannelStatus.Closed)
        })
        return AutoCloseable {
            done.set(true); heartbeat?.cancel(); joinTimeout?.cancel()
            runQuietly { ws.send(frame(topic, "phx_leave", JsonObject(emptyMap()), refs.incrementAndGet().toString())) }
            runQuietly { ws.close(1000, "left") }
        }
    }
}
