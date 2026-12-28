package com.blutheist.music.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.blutheist.music.backend.LocalLibrary
import com.blutheist.music.backend.OpenedAudio
import com.blutheist.music.backend.toTrack
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Audio files opened with Blutheist: the intent half of MainActivity.java, the batching of `queueOpen` (main.ts) and
 * what the page did with them (lib/openedFiles.ts). [scope] must be main-confined.
 */
class OpenedFiles(
    private val context: Context,
    private val scope: CoroutineScope,
    private val library: LocalLibrary,
    private val player: PlayerStore,
    private val ui: UiStore,
    private val ready: CompletableDeferred<Unit>,
) {
    private val pending = ArrayList<String>()
    private var batch: Job? = null

    /** The opened list changed (the Local screen reads it again). */
    private val _updated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val updated: SharedFlow<Unit> = _updated

    /** Takes a "view" or "send" intent carrying a file; anything else (a blutheist:// link) is left alone. */
    @Suppress("DEPRECATION")
    fun onIntent(intent: Intent) {
        val uri: Uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            else -> null
        } ?: return
        if (uri.scheme != "content" && uri.scheme != "file") return
        val type = intent.type
        scope.launch {
            val path = withContext(Dispatchers.IO) { OpenedAudio.toPath(context, uri, type) } ?: return@launch
            queue(path)
        }
    }

    /** Files that arrive together are read as one batch. */
    private fun queue(path: String) {
        pending.add(path)
        if (batch != null) return
        batch = scope.launch {
            delay(300)
            val paths = pending.toList()
            pending.clear()
            batch = null
            ready.await()
            open(paths)
        }
    }

    private suspend fun open(paths: List<String>) {
        val opened = try { library.openFiles(paths) } catch (_: Exception) { return }
        if (opened.tracks.isNotEmpty()) {
            val songs = opened.tracks.map { it.toTrack() }
            if (player.state.value.queue.isEmpty()) {
                player.addToQueue(songs)
                player.setPlaying(true)
            } else {
                player.addToQueue(songs, true)
                player.next(true)
            }
            _updated.tryEmit(Unit)
        }
        if (opened.unplayable.isNotEmpty()) {
            ui.toast("Blutheist can't play ${opened.unplayable.distinct().joinToString(" or ")} files", ToastKind.WARNING)
        }
    }
}
