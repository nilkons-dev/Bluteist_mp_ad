package com.blutheist.music.data

import com.blutheist.music.backend.InnerTube
import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.YtmAuth
import com.blutheist.music.backend.YtmParser
import com.blutheist.music.util.runQuietly
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

@Serializable
data class YtMusicStatus(val connected: Boolean, val name: String? = null, val problem: String? = null)

@Serializable
data class YtMusicPlaylistInfo(val id: String, val name: String, val subtitle: String = "", val thumb: String = "")

class YtMusicSessionError(message: String) : Exception(message)

/**
 * The listener's own YouTube Music session: the cookie the sign-in screen captured, sealed on this device (never synced or
 * backed up), and what it can read. This is the web player's private interface, not an official one.
 */
class YtMusic(
    private val files: DataFiles,
    private val secrets: SecretBox,
    http: OkHttpClient,
    private val music: MusicService,
) {
    companion object {
        const val STORE = "ytmusic"
        const val LIKED = "LM"
        private const val MAX_PAGES = 40
        private const val EXPIRED = "Your YouTube Music sign-in ran out. Connect it again."
    }

    /** the cookie being checked during sign-in */
    @Volatile private var trial: String? = null

    // a redirect must not carry the cookie anywhere else
    private val tube = InnerTube(
        http.newBuilder().followRedirects(false).followSslRedirects(false).build(),
        cookie = { trial ?: session() },
    )

    /** the opened cookie, kept: the Android keystore can take long, and every request asks */
    @Volatile private var opened: Pair<String, String>? = null

    private fun session(): String? {
        val sealed = saved("cookie") ?: return null
        opened?.let { if (it.first == sealed) return it.second }
        val plain = secrets.open(sealed).takeIf { it.isNotEmpty() } ?: return null
        opened = sealed to plain
        return plain
    }

    private fun JsonObject.string(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun saved(k: String): String? = (files.read(STORE) as? JsonObject)?.string(k)

    private fun refuseSignedOut(raw: String) { if (YtmAuth.isSignedOut(raw)) throw YtMusicSessionError(EXPIRED) }

    fun status(): YtMusicStatus =
        if (session() == null) YtMusicStatus(false) else YtMusicStatus(true, saved("name"))

    /** Keeps [cookie] only when YouTube Music names an account for it. */
    suspend fun connect(cookie: String) {
        if (!YtmAuth.hasSession(cookie)) throw YtMusicSessionError("YouTube Music didn't finish signing in.")
        trial = cookie
        try {
            tube.resetSession()
            val name = YtmParser.account(tube.accountMenu())?.string("name")
                ?: throw YtMusicSessionError("YouTube Music didn't accept that sign-in.")
            val sealed = secrets.seal(cookie)
            // a whole Google session is never written unencrypted
            if (!sealed.startsWith("enc:")) throw YtMusicSessionError("This phone couldn't encrypt the sign-in, so it wasn't kept.")
            files.write(STORE, JsonObject(mapOf("cookie" to JsonPrimitive(sealed), "name" to JsonPrimitive(name))))
        } finally {
            trial = null
        }
    }

    suspend fun disconnect() {
        runQuietly { files.write(STORE, null) }
        opened = null
        tube.resetSession()
    }

    /** Liked Music first, then the playlists the account made or saved. */
    suspend fun playlists(): List<YtMusicPlaylistInfo> {
        val out = LinkedHashMap<String, YtMusicPlaylistInfo>()
        out[LIKED] = YtMusicPlaylistInfo(LIKED, "Liked Music")
        var raw = tube.browse("FEmusic_liked_playlists")
        refuseSignedOut(raw)
        var pages = 0
        while (true) {
            val page = YtmParser.libraryPlaylists(raw)
            val before = out.size
            (page["items"] as? JsonArray)?.forEach { item ->
                val o = item as? JsonObject ?: return@forEach
                val id = o.string("id") ?: return@forEach
                // "Episodes for later" holds podcasts
                if (id != "SE" && id != LIKED) out[id] = YtMusicPlaylistInfo(id, o.string("title").orEmpty(), o.string("subtitle").orEmpty(), o.string("thumb").orEmpty())
            }
            val next = page.string("next")
            if (next.isNullOrEmpty() || out.size == before || ++pages >= MAX_PAGES) break
            raw = tube.browseContinuation(next)
        }
        return out.values.toList()
    }

    /** The song covers on the first page of one list, for the floating posters. */
    suspend fun coverSample(id: String): List<String> {
        val raw = tube.browse("VL${id.removePrefix("VL")}")
        refuseSignedOut(raw)
        val tracks = YtmParser.remotePlaylistPage(raw, "[]")["tracks"] as? JsonArray
        return tracks.orEmpty().mapNotNull { (it as? JsonObject)?.string("thumb") }
    }

    /** The `{title, credit, meta, thumb, tracks}` page of one of the account's lists, private ones included. */
    suspend fun playlistPage(id: String): JsonObject = music.playlistPageVia(tube, "VL${id.removePrefix("VL")}", ::refuseSignedOut)
}
