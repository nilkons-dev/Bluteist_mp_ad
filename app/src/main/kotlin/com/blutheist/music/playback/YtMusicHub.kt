package com.blutheist.music.playback

import com.blutheist.music.backend.InnerTubeException
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.YtMusic
import com.blutheist.music.data.YtMusicPlaylistInfo
import com.blutheist.music.data.YtMusicSessionError
import com.blutheist.music.data.YtMusicStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class YtMusicUi(
    val status: YtMusicStatus = YtMusicStatus(false),
    val playlists: List<YtMusicPlaylistInfo> = emptyList(),
    /** the sign-in screen is open, or its answer is being checked */
    val connecting: Boolean = false,
)

/** Connect YouTube Music as the screens see it. The last good list is kept, so it shows at once. */
class YtMusicHub(private val files: DataFiles, private val account: YtMusic) {
    private companion object { const val CACHE = "ytmusic-ui-cache" }
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(readCache() ?: YtMusicUi())
    val state: StateFlow<YtMusicUi> get() = _state

    private fun readCache(): YtMusicUi? = try {
        files.read(CACHE)?.let { json.decodeFromJsonElement(YtMusicUi.serializer(), it) }?.takeIf { it.status.connected }?.copy(connecting = false)
    } catch (_: Exception) { null }

    private suspend fun writeCache() {
        val s = _state.value
        try {
            files.write(CACHE, if (s.status.connected) json.encodeToJsonElement(YtMusicUi.serializer(), s.copy(connecting = false)) else null)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* the live read still works */ }
    }

    suspend fun refresh(): Unit = withContext(Dispatchers.IO) {
        val status = account.status()
        if (!status.connected) {
            _state.update { YtMusicUi(status, connecting = it.connecting) }
        } else {
            try {
                val lists = account.playlists()
                // disconnected while the list was being read: keep it gone
                if (account.status().connected) _state.update { it.copy(status = status, playlists = lists) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val expired = e is InnerTubeException && e.status == 401
                val problem = if (e is YtMusicSessionError) e.message else if (expired) "Your YouTube Music sign-in ran out. Connect it again." else "Couldn't read your YouTube Music library."
                if (account.status().connected) _state.update { it.copy(status = status.copy(problem = problem)) }
            }
        }
        writeCache()
    }

    /** [signIn] shows the sign-in screen and returns the session's cookie header, or null when it was closed. */
    suspend fun connect(signIn: suspend () -> String?): Boolean {
        if (_state.value.connecting) return false
        _state.update { it.copy(connecting = true) }
        try {
            val cookie = signIn() ?: return false
            withContext(Dispatchers.IO) { account.connect(cookie) }
            // another account's lists must not linger
            _state.update { it.copy(playlists = emptyList()) }
            refresh()
            return true
        } finally {
            _state.update { it.copy(connecting = false) }
        }
    }

    suspend fun disconnect(): Unit = withContext(Dispatchers.IO) {
        account.disconnect()
        _state.value = YtMusicUi()
        writeCache()
    }

    /** After a reset: start over from what is really there. */
    suspend fun reload(): Unit = withContext(Dispatchers.IO) {
        _state.value = YtMusicUi(account.status())
        writeCache()
        if (_state.value.status.connected) refresh()
    }
}
