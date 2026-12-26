package com.blutheist.music.playback

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.Spotify
import com.blutheist.music.data.SpotifyPlaylistInfo
import com.blutheist.music.data.SpotifyStatus
import com.blutheist.music.recs.SpotifyArtists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SpotifyUi(
    val status: SpotifyStatus = SpotifyStatus(false),
    val playlists: List<SpotifyPlaylistInfo> = emptyList(),
    /** the sign-in screen is open */
    val connecting: Boolean = false,
)

/** Connect Spotify as the screens see it (the store in lib/spotify.ts). The last good answer is kept, so the menu fills at once. */
class SpotifyHub(
    private val files: DataFiles,
    private val spotify: Spotify,
    private val scope: CoroutineScope,
    private val onPlaylists: (List<SpotifyPlaylistInfo>) -> Unit,
) {
    private companion object { const val CACHE = "spotify-ui-cache" }
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(readCache() ?: SpotifyUi())
    val state: StateFlow<SpotifyUi> get() = _state

    init { onPlaylists(_state.value.playlists) }

    private fun readCache(): SpotifyUi? = try {
        files.read(CACHE)?.let { json.decodeFromJsonElement(SpotifyUi.serializer(), it) }?.takeIf { it.status.connected }?.copy(connecting = false)
    } catch (_: Exception) { null }

    private suspend fun writeCache() {
        val s = _state.value
        try {
            if (s.status.connected && s.status.problem == null && s.playlists.isNotEmpty())
                files.write(CACHE, json.encodeToJsonElement(SpotifyUi.serializer(), s.copy(connecting = false)))
            else if (!s.status.connected) files.write(CACHE, null)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* the live read still works */ }
    }

    private fun publish(f: (SpotifyUi) -> SpotifyUi) { _state.update(f); onPlaylists(_state.value.playlists) }

    suspend fun refresh(): Unit = withContext(Dispatchers.IO) {
        val status = spotify.status()
        publish { it.copy(status = status, playlists = if (status.connected) it.playlists else emptyList()) }
        if (status.connected) {
            try {
                val lists = spotify.playlists()
                publish { it.copy(playlists = lists) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* the failure is in the status now */ }
            val after = spotify.status()
            publish { it.copy(status = after) }
        }
        writeCache()
    }

    /** [signIn] shows the sign-in screen and returns the `sp_dc` cookie, or null when it was closed. */
    suspend fun connect(signIn: suspend () -> String?) {
        if (_state.value.connecting) return
        _state.update { it.copy(connecting = true) }
        try {
            val cookie = signIn()
            val status = if (cookie == null) spotify.status() else withContext(Dispatchers.IO) { spotify.connectWithCookie(cookie) }
            publish {
                it.copy(status = status, playlists = if (status.connected && it.playlists.isEmpty()) listOf(SpotifyPlaylistInfo("liked", "Liked Songs")) else it.playlists)
            }
        } finally {
            _state.update { it.copy(connecting = false) }
        }
        if (_state.value.status.connected) scope.launch { try { refresh() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    suspend fun disconnect(): Unit = withContext(Dispatchers.IO) {
        spotify.disconnect()
        val status = spotify.status()
        publish { SpotifyUi(status) }
        writeCache()
        // The artists of that library no longer steer "You may like".
        files.write(SpotifyArtists.FILE, null)
    }

    /** After a reset or an account change (the original reloaded the page): start over from what is really there. */
    suspend fun reload(): Unit = withContext(Dispatchers.IO) {
        publish { SpotifyUi(spotify.status()) }
        writeCache()
        if (_state.value.status.connected) refresh()
    }
}
