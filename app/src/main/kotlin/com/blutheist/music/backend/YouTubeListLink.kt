package com.blutheist.music.backend

import java.net.URI

/** A pasted YouTube / YouTube Music link that names a list: a playlist or a Mix. [videoId] = the song it was copied on. */
data class YouTubeListLink(val listId: String, val videoId: String? = null) {
    /** Mixes are generated queues, read from the player's queue; `RDCLAK…` are ordinary editorial playlists. */
    val isMix: Boolean get() = listId.startsWith("RD") && !listId.startsWith("RDCLAK")

    /** Liked videos, liked music and Watch later exist only for a signed-in account. */
    val isPrivate: Boolean get() = listId == "LL" || listId == "LM" || listId == "WL"

    /** The song a Mix starts from: the one on the link, else the one some Mix ids end in. */
    val seedVideoId: String?
        get() = videoId ?: SEEDED.matchEntire(listId)?.groupValues?.get(1)

    companion object {
        private val SEEDED = Regex("RD(?:AMVM|MM)?([A-Za-z0-9_-]{11})")
        private val LIST = Regex("[A-Za-z0-9_-]{2,80}")
        private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")

        fun parse(raw: String): YouTubeListLink? {
            val text = raw.trim()
            if (text.isEmpty() || text.length > 600 || text.any { it.isWhitespace() }) return null
            val full = if (text.startsWith("http://", true) || text.startsWith("https://", true)) text else "https://$text"
            val uri = try { URI(full) } catch (_: Exception) { return null }
            val host = uri.host?.lowercase() ?: return null
            val path = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
            val query = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val list = query["list"]?.takeIf { LIST.matches(it) } ?: return null
            val video = when {
                host == "youtu.be" || host == "www.youtu.be" -> path.firstOrNull()
                host in HOSTS && path.firstOrNull()?.lowercase() in setOf("watch", "playlist") -> query["v"]
                else -> return null
            }
            return YouTubeListLink(list, video?.takeIf { VIDEO.matches(it) })
        }
    }
}
