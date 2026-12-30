package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * YouTube Music response parsing (Rust, byte-for-byte checked against the original TypeScript on real responses).
 * Input is the raw InnerTube JSON text; output is typed JSON, decoded lazily by the callers (stage 4 models).
 */
object YtmParser {
    private val json = Json { ignoreUnknownKeys = true }
    private fun run(op: Int, raw: String, arg: String = ""): JsonElement =
        try { json.parseToJsonElement(NativeBridge.ytmParse(op, raw, arg)) } catch (_: Exception) { JsonNull }

    /** `{rows: [...], continuation: String?}`; includeVideos only for the Videos filter. */
    fun searchPage(rawResponse: String, includeVideos: Boolean): JsonObject =
        run(0, rawResponse, if (includeVideos) "videos" else "") as? JsonObject ?: JsonObject(emptyMap())

    fun searchSuggestions(rawResponse: String, query: String): JsonArray = run(1, rawResponse, query) as? JsonArray ?: JsonArray(emptyList())

    fun continuationToken(rawResponse: String): String? = (run(3, rawResponse) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    fun chartsShelves(raw: String): JsonArray = run(4, raw) as? JsonArray ?: JsonArray(emptyList())
    fun moods(raw: String): JsonArray = run(5, raw) as? JsonArray ?: JsonArray(emptyList())
    fun moodCovers(raw: String, max: Int = 2): List<String> =
        (run(6, raw, max.toString()) as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()

    /** `{kind, header, tracks, continuation, description}` for an album / playlist page. */
    fun releasePage(raw: String, browseId: String): JsonObject = run(7, raw, browseId) as? JsonObject ?: JsonObject(emptyMap())

    /** `{songs, continuation}`; [creditJson] is the page credit from [pageCredit]. */
    fun playlistContinuation(raw: String, creditJson: String = "{}"): JsonObject = run(8, raw, creditJson) as? JsonObject ?: JsonObject(emptyMap())
    fun podcastPage(raw: String, id: String): JsonObject = run(9, raw, id) as? JsonObject ?: JsonObject(emptyMap())
    fun podcastShelves(raw: String): JsonArray = run(10, raw) as? JsonArray ?: JsonArray(emptyList())
    fun pageCredit(raw: String): JsonObject = run(11, raw) as? JsonObject ?: JsonObject(emptyMap())

    fun moodPage(raw: String): JsonObject = run(12, raw) as? JsonObject ?: JsonObject(emptyMap())
    fun artistPage(raw: String): JsonObject = run(13, raw) as? JsonObject ?: JsonObject(emptyMap())

    /** [moreTracksJson] is a JSON array of tracks from later pages (already parsed), "[]" for none. */
    fun remotePlaylistPage(raw: String, moreTracksJson: String = "[]"): JsonObject = run(14, raw, moreTracksJson) as? JsonObject ?: JsonObject(emptyMap())

    /** `{tracks, next, seed}`; the seed row and unplayable rows are left out. */
    fun radioPage(raw: String, seedId: String): JsonObject = run(15, raw, seedId) as? JsonObject ?: JsonObject(emptyMap())

    /** `{title, tracks, next}` of a pasted Mix: every row of the queue, the first song included. */
    fun mixPage(raw: String): JsonObject = run(23, raw) as? JsonObject ?: JsonObject(emptyMap())

    /** `{items: [{id, title, subtitle, thumb}], next}` of the signed-in library's playlists. */
    fun libraryPlaylists(raw: String): JsonObject = run(24, raw) as? JsonObject ?: JsonObject(emptyMap())

    /** `{name}` of the signed-in account, or null. */
    fun account(raw: String): JsonObject? = run(25, raw) as? JsonObject

    /** `{artist, album?, durationSec}` or null when the video isn't in the queue. */
    fun queueCredits(raw: String, videoId: String): JsonObject? = run(16, raw, videoId) as? JsonObject
    fun browseToAlbum(itemJson: String): JsonObject = run(17, itemJson) as? JsonObject ?: JsonObject(emptyMap())
    fun browseToArtist(itemJson: String): JsonObject = run(18, itemJson) as? JsonObject ?: JsonObject(emptyMap())

    /** Home feed page (first or continuation): {shelves, continuation}. */
    fun homePage(raw: String): JsonObject = run(19, raw) as? JsonObject ?: JsonObject(emptyMap())
    /** More podcast episodes: {episodes, continuation}; [showJson] = {title, author, thumb} of the show. */
    fun podcastEpisodes(raw: String, showJson: String): JsonObject = run(20, raw, showJson) as? JsonObject ?: JsonObject(emptyMap())
    /** The continuation token of a playlist page's own track shelf (null when none). */
    fun playlistShelfContinuation(raw: String): String? = (run(21, raw) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
}
