package com.blutheist.music.backend

/** What the player response carries for a video; every field is optional because YouTube's shapes drift. */
data class VideoInfoLike(
    val id: String? = null,
    val title: String? = null,
    val author: String? = null,
    val channelName: String? = null,
    val channelId: String? = null,
    val durationSec: Double? = null,
    val thumbnailUrl: String? = null,
    val isLive: Boolean = false,
    val isUpcoming: Boolean = false,
    val isPostLiveDvr: Boolean = false,
    val playabilityStatus: String? = null,
    val playabilityReason: String? = null,
)

/** The listener-facing reason a link can't become a song. */
class VideoUnavailableException(message: String) : Exception(message)

/** A pasted YouTube link becomes a Blutheist song (electron/yt-video.ts). */
object YtVideo {
    /** A valid video id: eleven URL-safe characters. */
    val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}\\z")
    private val TOPIC = Regex("[${JsText.JS_S}]*-[${JsText.JS_S}]*Topic\\z", RegexOption.IGNORE_CASE)

    /** "Artist - Topic" is YouTube's auto-generated channel for a catalogue artist: the artist is the name before it. */
    fun cleanChannelName(name: String): String = JsText.trim(TOPIC.replace(name, ""))

    /** Shapes a player response into a track; throws [VideoUnavailableException] for a video that can't be played here. */
    fun trackFromVideoInfo(info: VideoInfoLike?, id: String): Track {
        val reason = info?.playabilityReason?.let { JsText.trim(it) }?.ifEmpty { null }
        val title = info?.title
        if (info == null || title.isNullOrEmpty()) throw VideoUnavailableException(reason ?: "This video isn't available.")
        val status = info.playabilityStatus
        if (!status.isNullOrEmpty() && status != "OK" && status != "LIVE_STREAM_OFFLINE" && status != "CONTENT_CHECK_REQUIRED") {
            throw VideoUnavailableException(reason ?: "This video can't be played.")
        }
        if (info.isLive || info.isPostLiveDvr) throw VideoUnavailableException("Live streams can't be played as songs.")
        if (info.isUpcoming) throw VideoUnavailableException("This video hasn't started yet.")
        val channel = cleanChannelName(info.author?.ifEmpty { null } ?: info.channelName ?: "").ifEmpty { "Unknown artist" }
        val d = info.durationSec
        val duration = if (d != null && d.isFinite() && d > 0) JsText.round(d).toInt() else 0
        val channelId = info.channelId?.ifEmpty { null } ?: ""
        return Track(
            id = id, title = JsText.trim(title), artist = channel,
            artistId = if (channelId.startsWith("UC")) channelId else null,
            duration = duration,
            thumb = info.thumbnailUrl?.ifEmpty { null } ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        )
    }
}
