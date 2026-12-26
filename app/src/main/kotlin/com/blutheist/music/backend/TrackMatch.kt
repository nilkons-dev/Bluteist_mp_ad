package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What to find: a song from somewhere else (a Spotify row, a CSV line, "Artist - Title" pasted in). */
@Serializable data class MatchTarget(val title: String, val artist: String, val album: String? = null, val duration: Double = 0.0)

/** A radio candidate: a track plus what kind of YouTube item it is ("song", "video", "upload", "episode"). */
data class RadioCandidate(val track: Track, val videoType: String? = null)

/** Options of [TrackMatch.pickSuggestions]. */
class PickOptions(val excludeIds: Set<String>, val excludeKeys: Set<String>, val seedArtist: String?, val limit: Int)

/**
 * Track matching and AutoPlay picking. The logic is in Rust (`matching.rs`, golden-tested against the original TypeScript:
 * ~17,000 cases); this is the typed face of it.
 */
object TrackMatch {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val strings = ListSerializer(String.serializer())

    private fun op(op: Int, input: String, arg: String = ""): JsonElement =
        try { json.parseToJsonElement(NativeBridge.matchOp(op, input, arg)) } catch (_: Exception) { JsonNull }

    private fun tracksJson(tracks: List<Track>): String = json.encodeToString(ListSerializer(Track.serializer()), tracks)
    private fun targetArg(target: MatchTarget, prefer: String): String = buildJsonObject {
        put("target", json.encodeToJsonElement(MatchTarget.serializer(), target)); put("prefer", prefer)
    }.toString()

    private fun pickById(result: JsonElement, candidates: List<Track>): Track? {
        val id = ((result as? JsonObject)?.get("id") as? JsonPrimitive)?.content ?: return null
        return candidates.firstOrNull { it.id == id }
    }

    /** A title reduced to what identifies the song (case/width folded, "(Official Video)" and "feat." credits removed). */
    fun normalizeTitle(title: String): String = (op(0, title) as? JsonPrimitive)?.content ?: ""
    fun artistKey(artist: String): String = (op(1, artist) as? JsonPrimitive)?.content ?: ""

    /** One recording's identity across its song, video and lyric uploads ("" = unknown). */
    fun recordingKey(title: String, artist: String): String = (op(2, title, artist) as? JsonPrimitive)?.content ?: ""

    /** The best candidate that really is the same recording as [target], or null. [prefer] is a language ("telugu"…). */
    fun bestMatch(target: MatchTarget, candidates: List<Track>, prefer: String = ""): Track? =
        pickById(op(3, tracksJson(candidates), targetArg(target, prefer)), candidates)

    /** What to ask YouTube Music's song search, best first. */
    fun searchQueries(target: MatchTarget): List<String> = queries(4, target)

    /** The best YouTube video that is the target song (looser about the title, as uploads are named by their uploader). */
    fun bestVideoMatch(target: MatchTarget, candidates: List<Track>, prefer: String = ""): Track? =
        pickById(op(5, tracksJson(candidates), targetArg(target, prefer)), candidates)

    /** What to ask YouTube for a song the catalogue lacks. */
    fun videoSearchQueries(target: MatchTarget): List<String> = queries(6, target)

    private fun queries(code: Int, target: MatchTarget): List<String> =
        (op(code, json.encodeToString(MatchTarget.serializer(), target)) as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList()

    /** Which radio songs AutoPlay queues: no repeats, artists varied, catalogue songs preferred. */
    fun pickSuggestions(candidates: List<RadioCandidate>, opts: PickOptions): List<Track> {
        val input = JsonArray(candidates.map { c ->
            val base = json.encodeToJsonElement(Track.serializer(), c.track) as JsonObject
            if (c.videoType == null) base else JsonObject(base + ("videoType" to JsonPrimitive(c.videoType)))
        })
        val arg = buildJsonObject {
            putJsonArray("excludeIds") { opts.excludeIds.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("excludeKeys") { opts.excludeKeys.forEach { add(JsonPrimitive(it)) } }
            opts.seedArtist?.let { put("seedArtist", it) }
            put("limit", opts.limit)
        }.toString()
        val out = op(7, input.toString(), arg) as? JsonArray ?: return emptyList()
        return out.mapNotNull { try { json.decodeFromJsonElement(Track.serializer(), it) } catch (_: Exception) { null } }
    }
}
