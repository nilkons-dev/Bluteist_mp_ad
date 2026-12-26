package com.blutheist.music.recs

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The recommendation engine's pure logic (the src/lib/recs folder), computed in Rust (native/src/recs.rs, profile.rs, mayseeds.rs,
 * sections.rs) and golden-tested against the original TypeScript. Every call is JSON in, JSON out; nothing here keeps state.
 * The network/caching orchestration around it (artist pages, searched songs, the feed's waves) lives next to it in this package.
 */
object Recs {
    private val json = Json { ignoreUnknownKeys = true }

    /** Raw call; `args` is the op's argument object (see native/src/recs.rs for the op names). */
    fun op(name: String, args: JsonElement): JsonElement = json.parseToJsonElement(NativeBridge.recsOp(name, args.toString()))

    private fun call(name: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement = op(name, buildJsonObject(build))

    /** `computeTasteProfile`: pass the stats summaries, library, searches, skips, journal, "Not interested" marks and the artist-meta cache. */
    fun tasteProfile(input: JsonObject): JsonObject = op("tasteProfile", input) as JsonObject

    /** Home's sections. `args`: profile (with recentlyPlayed/liked, playedTrackIds as array, pairs as [[k,n]]), bundles [[id,bundle]], ytShelves, market, taps, hidden, queries, variant, now, tzOffsetMin. */
    fun buildHomeSections(args: JsonObject): JsonArray = op("buildHomeSections", args) as JsonArray

    fun collectSeeds(input: JsonObject): JsonArray = op("collectSeeds", input) as JsonArray
    fun consensusNeighbours(related: JsonArray, taste: JsonArray, avoid: JsonArray): JsonArray =
        call("consensusNeighbours") { put("related", related); put("taste", taste); put("avoid", avoid) } as JsonArray
    fun weaveRow(args: JsonObject): JsonArray = op("weaveRow", args) as JsonArray
    /** Indices (into `searches`) of the searches that are about a kind of music. */
    fun moodSearches(searches: JsonArray): List<Int> =
        (call("moodSearches") { put("searches", searches) } as JsonArray).map { (it as JsonPrimitive).content.toInt() }
    fun readSearch(songs: JsonArray): JsonObject = call("readSearch") { put("songs", songs) } as JsonObject
    fun leadArtist(credit: String): String = (call("leadArtist") { put("credit", credit) } as JsonPrimitive).content
    fun usableSong(track: JsonElement): Boolean = (call("usableSong") { put("track", track) } as JsonPrimitive).content == "true"
    fun starterSeeds(country: String): JsonArray = call("starterSeeds") { put("country", country) } as JsonArray
    fun starterAssemble(seeds: JsonArray, results: JsonArray): JsonObject =
        call("starterAssemble") { put("seeds", seeds); put("results", results) } as JsonObject

    fun latelyByArtist(entries: JsonArray, now: Long): JsonArray = call("latelyByArtist") { put("entries", entries); put("now", now) } as JsonArray
    fun artistsInLine(line: String): List<String> =
        (call("artistsInLine") { put("line", line) } as JsonArray).map { (it as JsonPrimitive).content }
    fun banglaTaste(args: JsonObject): Boolean = (op("banglaTaste", args) as JsonPrimitive).content == "true"
    fun outcomeOf(heard: Double, duration: Double): String =
        (call("outcomeOf") { put("heard", heard); put("duration", duration) } as JsonPrimitive).content

    /** `pastelFor`: which of the eight pastels a card id gets. */
    fun pastelIndex(id: String): Int = (call("pastelIndex") { put("id", id) } as JsonPrimitive).content.toInt()

    /** `seededShuffle(items, hash32(key) ^ salt)` (playback's click-time shuffle). */
    fun shuffleBySeedKey(items: JsonArray, key: String, salt: Long): JsonArray =
        call("shuffleBySeedKey") { put("items", items); put("key", key); put("salt", salt) } as JsonArray

    /* ---- listening statistics (native/src/stats.rs) ---- */

    fun statsMonthKey(atMs: Long, tz: Double): String = (call("statsMonthKey") { put("atMs", atMs); put("tz", tz) } as JsonPrimitive).content
    fun statsCoerce(raw: JsonElement): JsonObject? = call("statsCoerce") { put("bucket", raw) } as? JsonObject
    fun statsPrune(bucket: JsonObject): JsonObject = call("statsPrune") { put("bucket", bucket) } as JsonObject
    fun statsExpired(months: List<String>, nowMs: Long, tz: Double): List<String> =
        (call("statsExpired") { put("months", JsonArray(months.map(::JsonPrimitive))); put("nowMs", nowMs); put("tz", tz) } as JsonArray).map { (it as JsonPrimitive).content }
    fun statsRecord(args: JsonObject): JsonObject? = op("statsRecord", args) as? JsonObject
    fun statsSummary(buckets: List<JsonObject>, period: String, nowMs: Long, tz: Double): JsonObject =
        call("statsSummary") { put("buckets", JsonArray(buckets)); put("period", period); put("nowMs", nowMs); put("tz", tz) } as JsonObject
    fun statsFitForSync(payload: JsonElement, budget: Long): JsonElement = call("statsFitForSync") { put("payload", payload); put("budget", budget) }
    fun creditNames(line: String): List<String> = (call("creditNames") { put("line", line) } as JsonArray).map { (it as JsonPrimitive).content }

    /* ---- links, playlist files, song lists, mood mix (native/src/share.rs) ---- */

    /** `{kind:"video",videoId}` / `{kind:"playlist",listId}`, or null when `raw` isn't a YouTube link. */
    fun youtubeLink(raw: String): JsonObject? = call("shareYtLink") { put("raw", raw) } as? JsonObject
    fun playlistJson(name: String, tracks: JsonArray): String = str(call("shareJson") { put("name", name); put("tracks", tracks) })!!
    fun playlistM3u8(name: String, tracks: JsonArray): String = str(call("shareM3u8") { put("name", name); put("tracks", tracks) })!!
    fun parsePlaylistFile(text: String, fallbackName: String): JsonObject =
        call("shareParseFile") { put("text", text); put("fallbackName", fallbackName) } as JsonObject
    fun parseSongList(text: String): JsonArray = call("shareSongList") { put("text", text) } as JsonArray
    fun isSpotifyLink(text: String): Boolean = str(call("shareSpotifyLink") { put("text", text) }) == "true"
    fun isUploadTitle(title: String): Boolean = str(call("shareUploadTitle") { put("title", title) }) == "true"
    /** A category's own mix: its top playlists' songs in turns (src/lib/moodMix.ts). */
    fun buildMix(lists: JsonArray, size: Int = 60): JsonArray = call("shareBuildMix") { put("lists", lists); put("size", size) } as JsonArray

    /* ---- Canvas (native/src/canvas.rs) ---- */

    private fun str(e: JsonElement): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun withAlbum(b: kotlinx.serialization.json.JsonObjectBuilder, album: String?) { if (!album.isNullOrEmpty()) b.put("album", album) }

    fun canvasCleaned(text: String): String = str(call("canvasCleaned") { put("text", text) })!!
    fun canvasKey(title: String, artist: String, album: String?): String? = str(call("canvasKey") { put("title", title); put("artist", artist); withAlbum(this, album) })
    fun canvasUrlOk(url: String): Boolean = str(call("canvasUrlOk") { put("url", url) }) == "true"
    fun canvasIsMatch(gotName: String, gotArtists: List<String>, wantName: String, wantArtist: String): Boolean =
        str(call("canvasIsMatch") { put("gotName", gotName); put("gotArtists", JsonArray(gotArtists.map(::JsonPrimitive))); put("wantName", wantName); put("wantArtist", wantArtist) }) == "true"
    fun canvasAppleTerm(title: String, artist: String, album: String?): String = str(call("canvasAppleTerm") { put("title", title); put("artist", artist); withAlbum(this, album) })!!
    fun canvasAppleRank(songs: JsonArray, title: String, artist: String, album: String?): JsonArray =
        call("canvasAppleRank") { put("songs", songs); put("title", title); put("artist", artist); withAlbum(this, album) } as JsonArray
    fun canvasIsCompilation(name: String): Boolean = str(call("canvasIsCompilation") { put("name", name) }) == "true"
    fun canvasMotionUrls(video: JsonElement?): List<String> =
        (call("canvasMotionUrls") { put("video", video ?: JsonNull) } as JsonArray).mapNotNull { str(it) }
    fun canvasHlsVariant(master: String, base: String): String? = str(call("canvasHlsVariant") { put("master", master); put("base", base) })
    fun canvasHlsSingle(media: String, base: String): String? = str(call("canvasHlsSingle") { put("media", media); put("base", base) })
    /** `{expiresAt, webPlayer}` of a JWT, or null without a usable `exp`. */
    fun canvasJwt(jwt: String): JsonObject? = call("canvasJwt") { put("jwt", jwt) } as? JsonObject
    fun canvasTidalAlbum(items: JsonArray, album: String, artist: String): String? = str(call("canvasTidalAlbum") { put("items", items); put("album", album); put("artist", artist) })
    fun canvasTidalTrack(items: JsonArray, title: String, artist: String): String? = str(call("canvasTidalTrack") { put("items", items); put("title", title); put("artist", artist) })
    fun canvasCommunityParse(manifest: JsonElement): JsonArray = call("canvasCommunityParse") { put("manifest", manifest) } as JsonArray
    fun canvasCommunityPick(index: JsonArray, title: String, artist: String, album: String?): String? =
        str(call("canvasCommunityPick") { put("index", index); put("title", title); put("artist", artist); withAlbum(this, album) })

    /* ---- Spotify's web pages and answers (native/src/spotify.rs) ---- */

    /** A parse result: the value, or the original's `SpotifyFormatError` message. */
    class SpotifyParse(val value: JsonElement?, val error: String?)

    private fun parsed(name: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): SpotifyParse {
        val r = call(name, build)
        val err = ((r as? JsonObject)?.get("error") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return if (err != null && (r as JsonObject).size == 1) SpotifyParse(null, err) else SpotifyParse(r, null)
    }
    fun spotPlaylistId(input: String): String? = str(call("spotPlaylistId") { put("input", input) })
    fun spotIsShortLink(input: String): Boolean = str(call("spotIsShortLink") { put("input", input) }) == "true"
    fun spotParseEmbed(html: String) = parsed("spotParseEmbed") { put("html", html) }
    fun spotParsePlaylist(j: JsonElement) = parsed("spotParsePlaylist") { put("json", j) }
    fun spotParseLiked(j: JsonElement) = parsed("spotParseLiked") { put("json", j) }
    fun spotParseLibrary(j: JsonElement) = parsed("spotParseLibrary") { put("json", j) }
    fun spotParseProfile(j: JsonElement) = parsed("spotParseProfile") { put("json", j) }
    fun spotPlayerScriptUrl(html: String): String? = str(call("spotPlayerScriptUrl") { put("html", html) })
    /** `{version, secret}` or null. */
    fun spotPlayerSecret(script: String): JsonObject? = call("spotPlayerSecret") { put("script", script) } as? JsonObject
    fun spotQueryHash(script: String, operation: String): String? = str(call("spotQueryHash") { put("script", script); put("operation", operation) })
    fun spotParseTrackSearch(j: JsonElement): JsonArray = call("spotParseTrackSearch") { put("json", j) } as JsonArray
    fun spotParseCanvas(j: JsonElement): String? = str(call("spotParseCanvas") { put("json", j) })
    fun spotCanvazRequest(trackUri: String): ByteArray = (str(call("spotCanvazRequest") { put("trackUri", trackUri) }) ?: "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun spotCanvazClip(bytes: ByteArray, trackUri: String): String? =
        str(call("spotCanvazClip") { put("hex", bytes.joinToString("") { "%02x".format(it) }); put("trackUri", trackUri) })
    fun spotTotp(secret: String, epochMs: Long): String = str(call("spotTotp") { put("secret", secret); put("epochMs", epochMs) })!!

    /* ---- backup document (native/src/backup.rs) ---- */

    fun backupSettingsTo(env: JsonElement?): JsonObject = call("backupSettingsTo") { put("env", env ?: JsonNull) } as JsonObject
    fun backupSearchesTo(env: JsonElement?): JsonArray = call("backupSearchesTo") { put("env", env ?: JsonNull) } as JsonArray
    /** Everything a restore writes, or `{error}`: see `prepare_import`. */
    fun backupPrepare(doc: JsonElement, currentSettings: JsonElement?): JsonObject =
        call("backupPrepare") { put("doc", doc); put("current", currentSettings ?: JsonNull) } as JsonObject

    /* ---- rooms (native/src/rooms.rs) ---- */

    fun roomCodeIn(text: String): String? = str(call("roomCodeIn") { put("text", text) })
    /** `samples`: [{sentAt, receivedAt, serverMs}]; server clock − this clock, or null. */
    fun roomClockOffset(samples: JsonArray): Double? = (call("roomClockOffset") { put("samples", samples) } as? JsonPrimitive)?.content?.toDoubleOrNull()
    /** `{ms, startsInMs}` for a room's playback position at `serverNow`. */
    fun roomPosition(positionMs: Double, anchorMs: Double, playing: Boolean, serverNow: Double): JsonObject =
        call("roomPosition") { put("positionMs", positionMs); put("anchorMs", anchorMs); put("playing", playing); put("serverNow", serverNow) } as JsonObject
    fun roomTrack(v: JsonElement): JsonObject? = call("roomTrack") { put("v", v) } as? JsonObject
    fun roomState(v: JsonElement): JsonObject? = call("roomState") { put("v", v) } as? JsonObject
    fun roomFitQueue(queue: JsonArray): JsonArray = call("roomFitQueue") { put("queue", queue) } as JsonArray

    /* ---- cloud sync rules (native/src/cloud.rs) ---- */

    private fun merge2(op: String, local: JsonElement?, remote: JsonElement?): JsonObject =
        call(op) { put("local", local ?: JsonNull); put("remote", remote ?: JsonNull) } as JsonObject
    fun cloudMergeLibrary(local: JsonElement?, remote: JsonElement?, device: JsonElement): JsonObject =
        call("cloudMergeLibrary") { put("local", local ?: JsonNull); put("remote", remote ?: JsonNull); put("device", device) } as JsonObject
    fun cloudMergeListening(local: JsonElement?, remote: JsonElement?) = merge2("cloudMergeListening", local, remote)
    fun cloudMergeSearches(local: JsonElement?, remote: JsonElement?) = merge2("cloudMergeSearches", local, remote)
    fun cloudMergeHistory(local: JsonElement?, remote: JsonElement?) = merge2("cloudMergeHistory", local, remote)
    fun cloudMergeArtistMeta(local: JsonElement?, remote: JsonElement?) = merge2("cloudMergeArtistMeta", local, remote)
    fun cloudMergeSettings(local: JsonElement?, remote: JsonElement?, device: JsonElement): JsonObject =
        call("cloudMergeSettings") { put("local", local ?: JsonNull); put("remote", remote ?: JsonNull); put("device", device) } as JsonObject
    fun cloudStripDevice(payload: JsonElement?): JsonObject = call("cloudStripDevice") { put("payload", payload ?: JsonNull) } as JsonObject
    fun cloudStripLibrary(data: JsonElement): JsonElement = call("cloudStripLibrary") { put("data", data) }
    fun cloudDeviceState(name: String, local: JsonElement?): JsonObject = call("cloudDeviceState") { put("name", name); put("local", local ?: JsonNull) } as JsonObject
    fun cloudWithDeviceState(name: String, payload: JsonElement, device: JsonElement): JsonElement =
        call("cloudWithDeviceState") { put("name", name); put("payload", payload); put("device", device) }
    /** `{stores:{name:{syncedAt,changedAt}}, lastUserId?}` of the disk copy and the running session's, freshest per store. */
    fun cloudMergeSyncMeta(disk: JsonElement, memory: JsonElement): JsonObject = call("cloudMergeSyncMeta") { put("disk", disk); put("memory", memory) } as JsonObject
    /** The rows the server sent, each checked and cleaned (unusable rows left out); throws when the answer isn't a list. */
    fun cloudValidateRows(rows: JsonElement, dated: Boolean): JsonArray {
        val r = call("cloudValidateRows") { put("rows", rows); put("dated", dated) }
        return r as? JsonArray ?: throw IllegalStateException("Invalid cloud backup data.")
    }

    @Suppress("unused") private val nothing = JsonNull
}
