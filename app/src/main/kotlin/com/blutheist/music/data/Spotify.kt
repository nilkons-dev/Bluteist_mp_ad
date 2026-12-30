package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import com.blutheist.music.backend.MatchTarget
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.TrackMatch
import com.blutheist.music.backend.awaitResponse
import com.blutheist.music.recs.Recs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A song from somewhere else (a Spotify row, a CSV line). Mirrors `ImportSong` in src/types.ts. */
@Serializable data class ImportSong(
    val title: String, val artist: String, val album: String? = null, val duration: Double = 0.0,
    val thumb: String? = null, val explicit: Boolean? = null, val spotifyId: String? = null,
)
@Serializable data class ImportedPlaylist(val name: String, val owner: String? = null, val thumb: String? = null, val songs: List<ImportSong>, val total: Int)
@Serializable data class SpotifyPlaylistInfo(val id: String, val name: String, val owner: String? = null, val thumb: String? = null)
@Serializable data class SpotifyStatus(val connected: Boolean, val name: String? = null, val problem: String? = null)

class SpotifySessionError(message: String) : Exception(message)
class SpotifyFormatError(message: String) : Exception(message)

/**
 * Spotify, all in the app (electron/spotify.ts). Two unofficial things: a public playlist link read without signing in (the embed
 * page, then the web player's playlist query with the anonymous token the page hands out), and Connect Spotify, where the
 * listener's own session (the `sp_dc` cookie, captured by the sign-in screen) reads their playlists and Liked Songs. The cookie is
 * sealed ([SecretBox]) in a private store, one per Blutheist owner, and never reaches sync or backups. Page/answer parsing is
 * Rust (native/src/spotify.rs, golden-tested); this class is the HTTP, the token, the store and the matching to YouTube Music.
 */
class Spotify(
    private val files: DataFiles,
    private val scope: CoroutineScope,
    client: OkHttpClient,
    private val secrets: SecretBox,
    private val currentOwner: () -> String,
    /** YouTube Music search: `searchPage(query, "songs" | "videos" | "all")` → `{rows: [...]}` (MusicService.searchPage). */
    private val searchPage: suspend (String, String) -> JsonObject,
    /** Wipes the sign-in screen's own storage (its WebView cookies) when a session is forgotten. */
    private val clearSignInStorage: suspend () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val WEB = "https://open.spotify.com"
        const val PATHFINDER = "https://api-partner.spotify.com/pathfinder/v2/query"
        const val STORE = "spotify"
        const val MATCHES = "track-matches"
        const val TIMEOUT_MS = 15_000L
        const val MAX_SONGS = 5000
        const val MAX_PLAYLISTS = 1000
        const val LIKED_ID = "liked"
        const val CHANGED = "Spotify changed something, so Blutheist couldn't read it. Try again later, or reconnect Spotify."
        const val EXPIRED = "Your Spotify session has ended. Connect Spotify again."
        const val CANVAZ = "https://spclient.wg.spotify.com/canvaz-cache/v0/canvases"
        const val SPOTIFY_APP_UA = "Spotify/9.0.34.593 iOS/18.4 (iPhone15,3)"
        const val FOUND_MS = 30 * 86_400_000L
        const val MISSED_MS = 86_400_000L
        const val MAX_REMEMBERED = 5000
        val MATCH_LANGUAGES = listOf("telugu", "tamil", "hindi", "kannada", "malayalam", "english")
        /** A cookie value as RFC 6265 allows one: safe in a header. */
        val COOKIE = Regex("""^[\x21\x23-\x2b\x2d-\x3a\x3c-\x5b\x5d-\x7e]{20,4096}$""")
        /** The last query hashes known to work (the web player, 2026-11-03); its live script wins. */
        val KNOWN_HASHES = mapOf(
            "fetchPlaylist" to "21ea11a6ac75a5f3e01fd365d29c18e0a4a8b7dc09f89bbb5d73910190c6acaf",
            "libraryV3" to "390c78e5b951029bad359785e69b07b536a509c581cbcd0aded5e5067f187455",
            "fetchLibraryTracks" to "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240",
            "profileAttributes" to "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0",
            "searchTracks" to "bc1ca2fcd0ba1013a0fc88e6cc4f190af501851e3dafd3e1ef85840297694428",
            "canvas" to "575138ab27cd5c1b3e54da54d0a7cc8d85485402de26340c2145f0f6bb5e7a9f",
        )
        private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false; explicitNulls = false }
    }

    private val http = client.newBuilder().retryOnConnectionFailure(true).build()
    private val noRedirect = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private class Reply(val code: Int, val ok: Boolean, val location: String?, val bytes: ByteArray) {
        val text: String get() = String(bytes, Charsets.UTF_8)
        fun jsonOrNull(): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    /** A read of Spotify. A plain read that fails for the network's sake (not Spotify's answer) is tried once more. */
    private suspend fun get(
        url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: ByteArray? = null,
        contentType: String? = null, timeoutMs: Long = TIMEOUT_MS, redirect: Boolean = true,
    ): Reply {
        suspend fun once(): Reply {
            val req = Request.Builder().url(url).header("User-Agent", UA).apply { headers.forEach { (k, v) -> header(k, v) } }
                .method(method, body?.toRequestBody(contentType?.toMediaType())).build()
            val base = if (redirect) http else noRedirect
            return base.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(req).awaitResponse().use { r ->
                Reply(r.code, r.isSuccessful, r.header("Location"), r.body?.bytes() ?: ByteArray(0))
            }
        }
        val plain = body == null && method == "GET"
        return try { once() } catch (e: CancellationException) { throw e } catch (e: IOException) { if (!plain) throw e; once() }
    }

    /* ----------------------------- the store ----------------------------- */

    /** One Blutheist owner's Spotify record. */
    private data class Account(val cookie: String? = null, val name: String? = null, val playlists: JsonArray? = null)

    private fun saved(): JsonObject = files.read(STORE) as? JsonObject ?: JsonObject(emptyMap())
    private fun account(owner: String = currentOwner()): Account {
        val a = (saved()["owners"] as? JsonObject)?.get(owner) as? JsonObject ?: return Account()
        return Account((a["cookie"] as? JsonPrimitive)?.contentOrNull, (a["name"] as? JsonPrimitive)?.contentOrNull, a["playlists"] as? JsonArray)
    }

    /** Every write reads the file, changes one part and writes it back, so writes go through one line. */
    private val writeLine = Mutex()
    private suspend fun writeNow(patch: Map<String, JsonElement>) { files.write(STORE, JsonObject(saved().toMap() + patch)) }
    private suspend fun save(patch: Map<String, JsonElement>) = writeLine.withLock { writeNow(patch) }

    /** Updates one owner's record (null removes it); a patch replaces only the keys it names. */
    private suspend fun saveAccount(patch: Map<String, JsonElement>?, owner: String = currentOwner()) = writeLine.withLock {
        val owners = ((saved()["owners"] as? JsonObject)?.toMap() ?: emptyMap()).toMutableMap()
        if (patch != null) owners[owner] = JsonObject(((owners[owner] as? JsonObject)?.toMap() ?: emptyMap()) + patch) else owners.remove(owner)
        writeNow(mapOf("owners" to JsonObject(owners)))
    }

    /** In-session state of the current owner's connection: its token, and why it last failed. */
    private class Live { var owner = ""; var access: Pair<String, Long>? = null; var problem: String? = null }
    private val live = Live()
    private fun here(): Live {
        // Another Blutheist owner now: nothing minted for the last one carries over.
        val o = currentOwner()
        if (live.owner != o) { live.owner = o; live.access = null; live.problem = null }
        return live
    }

    /* ------------------------- the web player's script ------------------------- */

    private class PlayerInfo(val secret: Pair<Int, String>?, val hashes: Map<String, String>)
    @Volatile private var player: PlayerInfo? = null
    private var reading: Deferred<PlayerInfo>? = null

    private fun readSaved(): PlayerInfo? {
        val p = saved()["player"] as? JsonObject ?: return null
        val sec = (p["secret"] as? JsonObject)?.let { (it["version"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt() ?: 0) to (it["secret"]?.jsonPrimitive?.content ?: "") }
        val hashes = (p["hashes"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()
        return PlayerInfo(sec, hashes)
    }

    /** Its token secret and query hashes, read from its 4 MB script (once, then when they stop working). */
    private suspend fun readPlayer(): PlayerInfo {
        val job = synchronized(this) {
            reading ?: scope.async {
                try {
                    val page = get("$WEB/").text
                    val url = Recs.spotPlayerScriptUrl(page) ?: throw SpotifyFormatError("No web player script on Spotify's page")
                    // About 4 MB: on a slow connection that needs longer than a normal read.
                    val script = get(url, timeoutMs = 60_000).text
                    val hashes = KNOWN_HASHES.keys.mapNotNull { op -> Recs.spotQueryHash(script, op)?.let { op to it } }.toMap()
                    val secret = Recs.spotPlayerSecret(script)?.let { (it["version"]!!.jsonPrimitive.content.toDouble().toInt()) to it["secret"]!!.jsonPrimitive.content }
                    val info = PlayerInfo(secret, hashes)
                    player = info
                    runQuietly {
                        save(mapOf("player" to buildJsonObject {
                            if (secret != null) put("secret", buildJsonObject { put("version", secret.first); put("secret", secret.second) }) else put("secret", JsonNull)
                            put("hashes", JsonObject(hashes.mapValues { JsonPrimitive(it.value) }))
                        }))
                    }
                    info
                } finally { synchronized(this@Spotify) { reading = null } }
            }.also { reading = it }
        }
        return job.await()
    }

    private fun known(): PlayerInfo? = player ?: readSaved()
    private fun hashOf(op: String): String = known()?.hashes?.get(op) ?: KNOWN_HASHES.getValue(op)

    /** One web player query. A retired hash rereads the script once; 401 is the session's to handle. */
    private suspend fun query(op: String, variables: JsonObject, token: String, retried: Boolean = false): JsonElement {
        val body = buildJsonObject {
            put("variables", variables); put("operationName", op)
            put("extensions", buildJsonObject { put("persistedQuery", buildJsonObject { put("version", 1); put("sha256Hash", hashOf(op)) }) })
        }.toString().toByteArray()
        val res = get(
            PATHFINDER, "POST",
            mapOf("Authorization" to "Bearer $token", "Accept" to "application/json", "App-Platform" to "WebPlayer"),
            body, "application/json;charset=UTF-8",
        )
        if (res.code == 401) throw SpotifySessionError(EXPIRED)
        val parsed = res.jsonOrNull() as? JsonObject
        val errors = (parsed?.get("errors") as? JsonArray)
        if (!retried && errors?.any { Regex("PersistedQueryNotFound", RegexOption.IGNORE_CASE).containsMatchIn(((it as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull ?: "") } == true) {
            readPlayer()
            return query(op, variables, token, true)
        }
        val data = parsed?.get("data")
        val truthy = when (data) {
            null, is JsonNull -> false
            is JsonPrimitive -> data.isString && data.content.isNotEmpty() || !data.isString && data.content != "false" && data.content != "0"
            else -> true
        }
        if (!res.ok || !truthy) {
            throw SpotifyFormatError("Spotify's $op answered ${res.code}")
        }
        return parsed!!
    }

    private fun parsed(r: Recs.SpotifyParse): JsonElement = r.value ?: throw SpotifyFormatError(r.error ?: "Spotify's answer didn't read")

    private fun importedOf(e: JsonElement): ImportedPlaylist = json.decodeFromJsonElement(ImportedPlaylist.serializer(), e)

    /** Every page of a playlist (or Liked Songs), 100 at a time, up to YouTube's playlist maximum. */
    private suspend fun allSongs(read: suspend (Int) -> ImportedPlaylist): ImportedPlaylist {
        val first = read(0)
        val songs = first.songs.toMutableList()
        var offset = 100
        while (offset < minOf(first.total, MAX_SONGS)) {
            val page = read(offset)
            if (page.songs.isEmpty()) break
            songs += page.songs
            offset += 100
        }
        return first.copy(songs = songs.take(MAX_SONGS))
    }

    private suspend fun readPlaylist(id: String, token: String): ImportedPlaylist = allSongs { offset ->
        importedOf(parsed(Recs.spotParsePlaylist(query("fetchPlaylist", buildJsonObject {
            put("uri", "spotify:playlist:$id"); put("offset", offset); put("limit", 100); put("enableWatchFeedEntrypoint", false)
        }, token))))
    }

    /* ----------------------- a public playlist link, no sign-in ----------------------- */

    /** A spotify.link share link leads (by redirect, or a page naming it) to the playlist. */
    private suspend fun followShortLink(link: String): String? {
        val res = get(link, redirect = false)
        val target = res.location ?: Regex("""https://open\.spotify\.com/[^"'\s<>]+""").find(res.text)?.value ?: ""
        return Recs.spotPlaylistId(target)
    }

    suspend fun publicPlaylist(link: String): ImportedPlaylist {
        val id = Recs.spotPlaylistId(link) ?: (if (Recs.spotIsShortLink(link)) followShortLink(link) else null)
            ?: throw IllegalArgumentException("That isn't a link to a Spotify playlist.")
        val res = get("$WEB/embed/playlist/$id")
        if (res.code == 404) throw IllegalStateException("That playlist is private or no longer exists.")
        if (!res.ok) throw IllegalStateException("Spotify didn't answer (HTTP ${res.code}). Try again in a moment.")
        val embedObj = parsed(Recs.spotParseEmbed(res.text)).jsonObject
        val token = (embedObj["token"] as? JsonPrimitive)?.contentOrNull
        val embed = importedOf(JsonObject(embedObj - "token"))
        // The embed lists only the first 100 songs, without albums or covers; the web player's query, with the token the embed hands out, has all of them.
        if (token != null) {
            try {
                val full = readPlaylist(id, token)
                return embed.copy(songs = full.songs, total = full.total)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { /* keep the embed's songs */ }
        }
        return embed
    }

    /* ----------------------------- Connect Spotify ----------------------------- */

    /** A web player token for the signed-in listener. A retired secret rereads the script once. */
    private suspend fun mint(cookie: String, fresh: Boolean = false): Pair<String, Long> {
        val p = if (fresh || known()?.secret == null) readPlayer() else known()!!
        val secret = p.secret ?: throw SpotifyFormatError("No token secret in the web player's script")
        val code = Recs.spotTotp(secret.second, now())
        val params = "reason=init&productType=web-player&totp=$code&totpServer=$code&totpVer=${secret.first}"
        val res = get("$WEB/api/token?$params", headers = mapOf("Cookie" to "sp_dc=$cookie"))
        val body = res.jsonOrNull() as? JsonObject ?: JsonObject(emptyMap())
        if (res.code == 401 || (body["isAnonymous"] as? JsonPrimitive)?.booleanOrNull == true) throw SpotifySessionError(EXPIRED)
        val expired = (body["totpVerExpired"] as? JsonPrimitive)?.let { it.content != "false" && it.content != "0" && it.content != "" && it !is JsonNull } == true
        if (!fresh && (res.code == 400 || expired)) return mint(cookie, true)
        val tok = (body["accessToken"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw SpotifyFormatError("Spotify's token answered ${res.code}")
        val exp = (body["accessTokenExpirationTimestampMs"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toLong() ?: (now() + 3_600_000)
        return tok to exp
    }

    private suspend fun userToken(): String {
        val s = here()
        s.access?.let { if (now() < it.second - 30_000) return it.first }
        val cookie = secrets.open(account().cookie)
        if (cookie.isEmpty()) throw SpotifySessionError("Connect Spotify first.")
        val a = mint(cookie)
        s.access = a
        return a.first
    }

    /** Runs a signed-in read; an expired token is renewed once, and a failure is remembered for Settings. */
    private suspend fun <T> signedIn(read: suspend (String) -> T): T {
        val s = here()
        try {
            val result = try {
                read(userToken())
            } catch (e: SpotifySessionError) {
                if (s.access == null) throw e
                s.access = null
                read(userToken())
            }
            s.problem = null
            return result
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            s.problem = if (e is SpotifySessionError) e.message else CHANGED
            throw IllegalStateException(s.problem)
        }
    }

    /* --------------------------------- Canvas --------------------------------- */

    private suspend fun canvaz(trackUri: String, token: String): String? {
        val res = get(
            CANVAZ, "POST",
            mapOf("Authorization" to "Bearer $token", "Accept" to "application/protobuf", "Accept-Language" to "en", "User-Agent" to SPOTIFY_APP_UA),
            Recs.spotCanvazRequest(trackUri), "application/protobuf",
        )
        return if (res.ok) Recs.spotCanvazClip(res.bytes, trackUri) else null
    }

    /**
     * Spotify's own Canvas: the web player's track search, the first hit [accept] takes, then its clip from the canvas query, or
     * canvaz-cache when that has none. It needs the listener's session, so it answers null at once for an owner who hasn't
     * connected Spotify. Never throws, and leaves Settings' problem alone: a missing canvas isn't one.
     */
    suspend fun canvas(searchTerm: String, accept: (name: String, artists: List<String>) -> Boolean): String? {
        if (account().cookie.isNullOrEmpty()) return null
        return try {
            val token = userToken()
            val search = query("searchTracks", buildJsonObject {
                put("searchTerm", searchTerm); put("offset", 0); put("limit", 10); put("numberOfTopResults", 5)
                put("includeAudiobooks", false); put("includePreReleases", false)
            }, token)
            val hit = Recs.spotParseTrackSearch(search).map { it.jsonObject }.firstOrNull { h ->
                accept(h["name"]!!.jsonPrimitive.content, h["artists"]!!.jsonArray.map { it.jsonPrimitive.content })
            } ?: return null
            val uri = hit["uri"]!!.jsonPrimitive.content
            var url: String? = null
            try {
                url = Recs.spotParseCanvas(query("canvas", buildJsonObject { put("trackUri", uri) }, token))
            } catch (e: SpotifySessionError) { throw e } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
            url ?: canvaz(uri, token)
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            if (e is SpotifySessionError) here().access = null // minted afresh on the next track
            null
        }
    }

    fun status(): SpotifyStatus {
        val a = account()
        if (a.cookie.isNullOrEmpty()) return SpotifyStatus(false)
        return SpotifyStatus(true, a.name, here().problem)
    }

    /** Liked Songs and the library's playlists. Kept per owner, so they show at once and while Spotify can't be reached. */
    suspend fun playlists(): List<SpotifyPlaylistInfo> {
        val owner = currentOwner()
        try {
            val lists = signedIn { token ->
                val out = mutableListOf(SpotifyPlaylistInfo(LIKED_ID, "Liked Songs"))
                var offset = 0
                while (offset < MAX_PLAYLISTS) {
                    val page = parsed(Recs.spotParseLibrary(query("libraryV3", buildJsonObject {
                        put("filters", JsonArray(listOf(JsonPrimitive("Playlists")))); put("order", JsonNull); put("textFilter", "")
                        put("features", JsonArray(listOf("LIKED_SONGS", "YOUR_EPISODES_V2", "PRERELEASES", "EVENTS").map(::JsonPrimitive)))
                        put("limit", 50); put("offset", offset); put("flatten", true); put("expandedFolders", JsonArray(emptyList()))
                        put("folderUri", JsonNull); put("includeFoldersWhenFlattening", false)
                    }, token))).jsonObject
                    out += json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(SpotifyPlaylistInfo.serializer()), page["playlists"]!!)
                    val read = page["read"]!!.jsonPrimitive.content.toInt()
                    offset += read
                    if (read == 0 || offset >= page["total"]!!.jsonPrimitive.content.toDouble()) break
                }
                out
            }
            // Unless that owner disconnected (or signed out) meanwhile.
            if (!account(owner).cookie.isNullOrEmpty()) {
                saveAccount(mapOf("playlists" to json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(SpotifyPlaylistInfo.serializer()), lists)), owner)
            }
            return lists
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            val kept = account(owner).playlists
            if (kept != null) return json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(SpotifyPlaylistInfo.serializer()), kept)
            throw e
        }
    }

    suspend fun playlist(id: String): ImportedPlaylist = signedIn { token ->
        if (id == LIKED_ID) allSongs { offset ->
            importedOf(parsed(Recs.spotParseLiked(query("fetchLibraryTracks", buildJsonObject { put("offset", offset); put("limit", 100) }, token))))
        } else readPlaylist(id, token)
    }

    /** The song covers on the first page of one list, for the floating posters. */
    suspend fun coverSample(id: String): List<String> = signedIn { token ->
        val parse = if (id == LIKED_ID) {
            Recs.spotParseLiked(query("fetchLibraryTracks", buildJsonObject { put("offset", 0); put("limit", 50) }, token))
        } else {
            Recs.spotParsePlaylist(query("fetchPlaylist", buildJsonObject {
                put("uri", "spotify:playlist:$id"); put("offset", 0); put("limit", 50); put("enableWatchFeedEntrypoint", false)
            }, token))
        }
        importedOf(parsed(parse)).songs.mapNotNull { it.thumb }
    }

    /** Keeps a captured session for this Blutheist owner: checks it's a signed-in one, and learns the account's name. */
    private suspend fun adopt(cookie: String) {
        val s = here()
        val a = mint(cookie)
        s.access = a
        // A new Spotify account here starts afresh: no name or playlists of the one before.
        saveAccount(null)
        saveAccount(mapOf("cookie" to JsonPrimitive(secrets.seal(cookie))))
        s.problem = null
        // The name is nice to show, not needed to connect: it arrives on its own while the playlists load.
        val owner = currentOwner()
        scope.launch {
            try {
                val name = parsed(Recs.spotParseProfile(query("profileAttributes", JsonObject(emptyMap()), a.first))).jsonPrimitive.content
                if (!account(owner).cookie.isNullOrEmpty()) saveAccount(mapOf("name" to JsonPrimitive(name)), owner)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
        }
    }

    /** Reads the web player's script ahead of time, so the first token and playlist read don't wait for a 4 MB download. */
    suspend fun warm() {
        try { if (known()?.secret == null) readPlayer() } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
    }

    /** Connect with an `sp_dc` session cookie the sign-in screen read from its cookie jar; validated like the desktop flow's. */
    suspend fun connectWithCookie(cookie: String): SpotifyStatus {
        val value = cookie.trim()
        if (!COOKIE.matches(value)) throw IllegalArgumentException("That doesn't look like a Spotify sign-in.")
        try { adopt(value) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            // thrown on, so the screen can say why: a failed sign-in saves nothing for status() to report
            val why = (if (e is SpotifySessionError) e.message else CHANGED) ?: CHANGED
            here().problem = why
            throw IllegalStateException(why)
        }
        return status()
    }

    /** Disconnect: this owner's session and playlists, the sign-in screen's storage, tokens and remembered matches go. */
    suspend fun disconnect() {
        runQuietly { saveAccount(null) }
        forgetSessions(false)
    }

    /** A data reset: every owner's Spotify goes. */
    suspend fun forgetAll() = forgetSessions(true)

    private suspend fun forgetSessions(everyone: Boolean) {
        synchronized(this) { live.owner = ""; live.access = null; live.problem = null; matches = LinkedHashMap(); matchesLoaded = true }
        saveJob?.cancel(); saveJob = null
        if (everyone) runQuietly { files.write(STORE, JsonObject(emptyMap())) }
        runQuietly { files.write(MATCHES, JsonObject(emptyMap())) }
        runQuietly { clearSignInStorage() }
    }

    /** A guest who creates an account brings their Spotify along, as they bring their library. */
    suspend fun moveGuest(owner: String) {
        val guest = account("guest")
        if (guest.cookie.isNullOrEmpty() || !account(owner).cookie.isNullOrEmpty()) return
        val g = (saved()["owners"] as? JsonObject)?.get("guest") as? JsonObject ?: return
        saveAccount(g.toMap(), owner)
        saveAccount(null, "guest")
    }

    /* --------------------------- matching to YouTube Music --------------------------- */

    @Serializable private data class Remembered(val t: Track? = null, val at: Long)
    private var matches: LinkedHashMap<String, Remembered> = LinkedHashMap()
    private var matchesLoaded = false
    private var saveJob: kotlinx.coroutines.Job? = null
    private val matching = HashMap<String, Deferred<Track?>>()
    private val slots = Semaphore(4) // at most four searches at once, however many pages are matching

    private fun loadMatches() = synchronized(this) {
        if (matchesLoaded) return@synchronized
        matchesLoaded = true
        val o = files.read(MATCHES) as? JsonObject ?: return@synchronized
        for ((k, v) in o) runQuietly { matches[k] = json.decodeFromJsonElement(Remembered.serializer(), v) }
    }

    private fun remember(key: String, t: Track?) = synchronized(this) {
        matches[key] = Remembered(t, now())
        if (matches.size > MAX_REMEMBERED) matches.entries.sortedBy { it.value.at }.take(matches.size - MAX_REMEMBERED).forEach { matches.remove(it.key) }
        if (saveJob?.isActive != true) saveJob = scope.launch {
            delay(2000)
            val snap = synchronized(this@Spotify) { JsonObject(matches.mapValues { json.encodeToJsonElement(Remembered.serializer(), it.value) }) }
            runQuietly { files.write(MATCHES, snap) }
        }
    }

    /** One search, tried again (after a short wait) when it fails: a dropped connection or a busy moment must not read as "no such song". */
    private suspend fun searchRetrying(q: String, filter: String): JsonObject {
        var last: Throwable? = null
        for (attempt in 0 until 3) {
            try { return searchPage(q, filter) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                last = e
                delay(350L * (attempt + 1) * (attempt + 1))
            }
        }
        throw last!!
    }

    private fun tracksOf(rows: JsonObject, kinds: Set<String>): List<Track> = (rows["rows"] as? JsonArray).orEmpty().mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        if ((o["kind"] as? JsonPrimitive)?.contentOrNull in kinds) o["song"]?.let { runCatching { json.decodeFromJsonElement(Track.serializer(), it) }.getOrNull() } else null
    }
    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

    /** The YouTube Music song a song from elsewhere is, or null; remembered for a month (a miss for a day). */
    suspend fun matchSong(song: ImportSong, prefer: String): Track? {
        val lang = if (prefer in MATCH_LANGUAGES) prefer else ""
        // "|yt": answers remembered before the YouTube fallback existed called a song missing that is now found.
        val base = if (!song.spotifyId.isNullOrEmpty()) "sp:${song.spotifyId}" else "t:${song.title}|${song.artist}|${jsNum(song.duration)}".lowercase()
        val key = "$base|$lang|yt"
        loadMatches()
        synchronized(this) { matches[key] }?.let { if (now() - it.at < (if (it.t != null) FOUND_MS else MISSED_MS)) return it.t }
        val job: Deferred<Track?> = synchronized(this) {
            matching[key] ?: scope.async {
                try {
                    slots.withPermit { searchAll(song, lang, key) }
                } finally { synchronized(this@Spotify) { matching.remove(key) } }
            }.also { matching[key] = it }
        }
        return job.await()
    }

    private fun jsNum(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()

    private suspend fun searchAll(song: ImportSong, lang: String, key: String): Track? {
        val target = MatchTarget(song.title, song.artist, song.album, song.duration)
        var found: Track? = null
        for (q in TrackMatch.searchQueries(target)) {
            found = TrackMatch.bestMatch(target, tracksOf(searchRetrying(q, "songs"), setOf("track", "top")), lang)
            if (found != null) break
        }
        // Not in YouTube Music's song catalogue: look for it on YouTube itself (a lyric video, an upload by the label).
        // A failed search throws (the page shows "Couldn't check" and retries); it is never remembered as a miss.
        if (found == null) for (q in TrackMatch.videoSearchQueries(target)) {
            found = TrackMatch.bestVideoMatch(target, tracksOf(searchRetrying(q, "videos"), setOf("track")), lang)
            if (found != null) break
        }
        // Last look: the unfiltered results, judged as strictly as the song catalogue (a song filed under an unusual type).
        if (found == null) TrackMatch.searchQueries(target).firstOrNull()?.let { first ->
            found = TrackMatch.bestMatch(target, tracksOf(searchRetrying(first, "all"), setOf("track", "top")), lang)
        }
        remember(key, found)
        return found
    }
}
