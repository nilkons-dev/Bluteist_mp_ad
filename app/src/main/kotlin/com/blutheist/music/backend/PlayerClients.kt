package com.blutheist.music.backend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * The YouTube clients the player endpoint is asked through, as youtubei.js 18 (the original's library) presents them.
 * The first three (VISIONOS, IOS, ANDROID_VR) answer with plain, already-playable URLs and need no PO token, which is what
 * the phone build always streamed from; the others are kept as later rotation entries.
 */
enum class StreamClient(
    val clientName: String,
    val nameId: String,
    val version: String,
    val userAgent: String?,
    private val fill: (MutableMap<String, JsonElement>) -> Unit = {},
) {
    VISIONOS(
        "VISIONOS", "101", "1.02",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        { c ->
            c["deviceMake"] = JsonPrimitive("Apple"); c["deviceModel"] = JsonPrimitive("RealityDevice17,1")
            c["platform"] = JsonPrimitive("MOBILE"); c["osName"] = JsonPrimitive("visionOS"); c["osVersion"] = JsonPrimitive("26.5.23O471")
        },
    ),
    IOS(
        "iOS", "5", "20.11.6", "com.google.ios.youtube/20.11.6 (iPhone10,4; U; CPU iOS 16_7_7 like Mac OS X)",
        { c ->
            c["deviceMake"] = JsonPrimitive("Apple"); c["deviceModel"] = JsonPrimitive("iPhone10,4")
            c["platform"] = JsonPrimitive("MOBILE"); c["osName"] = JsonPrimitive("iOS"); c["osVersion"] = JsonPrimitive("16.7.7.20H330")
        },
    ),
    ANDROID_VR(
        "ANDROID_VR", "28", "1.65.10",
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        { c ->
            c["androidSdkVersion"] = JsonPrimitive(32); c["osName"] = JsonPrimitive("Android"); c["osVersion"] = JsonPrimitive("12L")
            c["platform"] = JsonPrimitive("MOBILE"); c["deviceMake"] = JsonPrimitive("Oculus"); c["deviceModel"] = JsonPrimitive("Quest 3")
            c["clientFormFactor"] = JsonPrimitive("SMALL_FORM_FACTOR")
        },
    ),
    WEB("WEB", "1", "2.20260623.01.00", null, { c -> c["platform"] = JsonPrimitive("DESKTOP") }),
    YTMUSIC("WEB_REMIX", "67", "1.20250219.01.00", null, { c -> c["platform"] = JsonPrimitive("DESKTOP") }),
    ANDROID(
        "ANDROID", "3", "21.03.36", "com.google.android.youtube/21.03.36(Linux; U; Android 16; en_US; SM-S908E Build/TP1A.220624.014) gzip",
        { c ->
            c["androidSdkVersion"] = JsonPrimitive(36); c["osName"] = JsonPrimitive("Android"); c["osVersion"] = JsonPrimitive("13")
            c["platform"] = JsonPrimitive("MOBILE"); c["clientFormFactor"] = JsonPrimitive("SMALL_FORM_FACTOR")
        },
    ),
    TV("TVHTML5", "7", "7.20260311.12.00", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version", { c -> c["platform"] = JsonPrimitive("TV") });

    /** The `context` of a player request through this client. */
    fun context(visitorData: String?, country: String, language: String): JsonObject {
        val client = linkedMapOf<String, JsonElement>(
            "hl" to JsonPrimitive(language), "gl" to JsonPrimitive(country),
            "clientName" to JsonPrimitive(clientName), "clientVersion" to JsonPrimitive(version),
        )
        visitorData?.let { client["visitorData"] = JsonPrimitive(it) }
        fill(client)
        // The in-context user agent is sent by the clients whose own app puts it there.
        if (this == ANDROID_VR || this == VISIONOS || this == ANDROID || this == TV) client["userAgent"] = JsonPrimitive(userAgent!!)
        return buildJsonObject {
            put("client", JsonObject(client))
            put("user", buildJsonObject { put("lockedSafetyMode", false) })
            put("request", buildJsonObject { put("useSsl", true) })
        }
    }

    fun headers(visitorData: String?): Map<String, String> = buildMap {
        put("Accept", "*/*"); put("Accept-Language", "*")
        put("X-Goog-Visitor-Id", visitorData ?: "")
        put("X-Youtube-Client-Version", version); put("X-Youtube-Client-Name", nameId)
        put("Origin", "https://www.youtube.com")
        userAgent?.let { put("User-Agent", it) }
        if (this@StreamClient == ANDROID) put("X-GOOG-API-FORMAT-VERSION", "2")
    }

    /** Whether this client's stream URLs are gated behind a PO token (the web family). */
    val needsPoToken: Boolean get() = this == WEB || this == YTMUSIC

    fun body(videoId: String, visitorData: String?, country: String, language: String, poToken: String? = null): String = buildJsonObject {
        put("context", context(visitorData, country, language))
        put("videoId", videoId)
        if (poToken != null) put("serviceIntegrityDimensions", buildJsonObject { put("poToken", poToken) })
        put("racyCheckOk", true); put("contentCheckOk", true)
        put("playbackContext", buildJsonObject {
            put("contentPlaybackContext", buildJsonObject { put("vis", 0); put("splay", false); put("lactMilliseconds", "-1") })
        })
    }.toString()

    companion object {
        const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false&alt=json"
        /** The rotation order of the original (`STREAM_CLIENTS`). */
        val ROTATION = listOf(VISIONOS, IOS, ANDROID_VR, WEB, YTMUSIC, ANDROID, TV)
    }
}

/** What one player response tells: whether the video plays, who it is, and its audio renditions with direct URLs. */
class PlayerInfo(val video: VideoInfoLike, val renditions: List<Rendition>)

object PlayerResponse {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): PlayerInfo? {
        val root = try { json.parseToJsonElement(body) as? JsonObject } catch (_: Exception) { null } ?: return null
        val playability = root["playabilityStatus"] as? JsonObject
        val details = root["videoDetails"] as? JsonObject
        val thumbs = ((details?.get("thumbnail") as? JsonObject)?.get("thumbnails") as? JsonArray)
        val best = thumbs?.mapNotNull { it as? JsonObject }?.maxByOrNull { it["width"].jsNumberOrZero() * it["height"].jsNumberOrZero() }
        val video = VideoInfoLike(
            id = details?.get("videoId")?.jsString()?.ifEmpty { null },
            title = details?.get("title")?.jsString()?.ifEmpty { null },
            author = details?.get("author")?.jsString()?.ifEmpty { null },
            channelId = details?.get("channelId")?.jsString()?.ifEmpty { null },
            durationSec = details?.get("lengthSeconds")?.let { it.jsNumberOrZero() },
            thumbnailUrl = best?.get("url")?.jsString()?.ifEmpty { null },
            isLive = truthy(details?.get("isLive")),
            isUpcoming = truthy(details?.get("isUpcoming")),
            isPostLiveDvr = truthy(details?.get("isPostLiveDvr")),
            playabilityStatus = playability?.get("status")?.jsString()?.ifEmpty { null },
            playabilityReason = playability?.get("reason")?.jsString()?.ifEmpty { null },
        )
        val sd = root["streamingData"] as? JsonObject
        fun audioOnly(key: String): List<Rendition> =
            ((sd?.get(key) as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { (it as? JsonObject)?.let(::rendition) }
        // Adaptive audio-only formats; progressive ones only when there are none.
        val adaptive = audioOnly("adaptiveFormats")
        return PlayerInfo(video, adaptive.ifEmpty { audioOnly("formats") })
    }

    private fun truthy(e: JsonElement?): Boolean = (e as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.content == "true") } ?: false

    /** One format as a [Rendition], or null when it is not audio-only or carries no direct URL (a ciphered one needs deciphering). */
    private fun rendition(f: JsonObject): Rendition? {
        val hasAudio = f["audioBitrate"].jsNumberOrZero() != 0.0 || f["audioQuality"].jsString().isNotEmpty()
        val hasVideo = f["qualityLabel"].jsString().isNotEmpty()
        if (!hasAudio || hasVideo) return null
        val url = f["url"].jsString()
        if (url.isEmpty()) return null
        val tags = xtags(f["xtags"].jsString())
        val acont = tags["acont"]
        val isDrc = truthy(f["isDrc"]) || tags["drc"] == "1"
        val dubbed = acont == "dubbed"
        val original = acont == "original" || (!dubbed && acont != "descriptive" && acont != "secondary" && acont != "dubbed-auto" && !isDrc)
        return Rendition(
            itag = f["itag"].jsNumberOrZero().toInt(),
            mime = f["mimeType"].jsString().ifEmpty { "audio/mp4" },
            bitrate = f["bitrate"].jsNumberOrZero().toInt(),
            averageBitrate = f["averageBitrate"]?.let { it.jsNumberOrZero().toInt().takeIf { n -> n > 0 } },
            contentLength = f["contentLength"]?.let { it.jsNumberOrZero().toLong().takeIf { n -> n > 0 } },
            isDrc = isDrc,
            isOriginal = original,
            url = url,
            absoluteLoudnessLkfs = (f["trackAbsoluteLoudnessLkfs"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull,
            loudnessDb = (f["loudnessDb"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull,
        )
    }

    /**
     * `xtags` is URL-encoded base64 of a protobuf `{ repeated {1: key, 2: value} xtags = 1 }`; only the key/value strings matter.
     * Anything undecodable reads as "no tags", like the original's empty list.
     */
    internal fun xtags(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        return try {
            val bytes = java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(raw, "UTF-8").replace('-', '+').replace('_', '/').trim())
            decodeXtags(bytes)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    internal fun decodeXtags(bytes: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var pos = 0
        fun varint(): Int {
            var shift = 0; var result = 0
            while (pos < bytes.size) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("truncated varint")
        }
        while (pos < bytes.size) {
            val tag = varint()
            if (tag == 10) {
                val len = varint()
                val end = pos + len
                var key = ""; var value = ""
                while (pos < end) {
                    val t = varint()
                    val l = varint()
                    val s = String(bytes, pos, l, Charsets.UTF_8)
                    pos += l
                    if (t == 10) key = s else if (t == 18) value = s
                }
                // The first tag with a key wins, like `find` in the original.
                if (key.isNotEmpty()) out.putIfAbsent(key, value)
            } else {
                when (tag and 7) {
                    0 -> varint()
                    2 -> pos += varint()
                    1 -> pos += 8
                    5 -> pos += 4
                    else -> return out
                }
            }
        }
        return out
    }
}
