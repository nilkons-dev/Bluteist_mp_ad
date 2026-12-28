package com.blutheist.music.playback

import com.blutheist.music.backend.DownloadManager
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.staleDownloadIds
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.DownloadItem
import com.blutheist.music.data.DownloadQuality
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.SettingsStore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Per-id progress coalescer (port of createProgressBuffer): latest payload per id, applied at most once per tick. */
class ProgressBuffer(
    private val scope: CoroutineScope,
    private val tickMs: Long,
    private val apply: (id: String, downloaded: Long, total: Long) -> Unit,
) {
    private val lock = Any()
    private val timers = HashMap<String, Job>()
    private val args = HashMap<String, Pair<Long, Long>>()

    fun push(id: String, downloaded: Long, total: Long) {
        synchronized(lock) {
            args[id] = downloaded to total
            if (timers.containsKey(id)) return
            timers[id] = scope.launch {
                delay(tickMs)
                val a = synchronized(lock) { timers.remove(id); args.remove(id) }
                if (a != null) apply(id, a.first, a.second)
            }
        }
    }

    /** Terminal events drop the buffered value so state is never stale at completion. */
    fun flush(id: String) {
        synchronized(lock) { timers.remove(id)?.cancel(); args.remove(id) }
    }
}

/**
 * Download orchestration (port of src/lib/downloads.ts): registry rows in the library store follow the
 * DownloadManager's lifecycle events; startDownload / downloadAll are what menus call.
 */
class DownloadFlow(
    private val scope: CoroutineScope,
    private val manager: DownloadManager,
    private val library: LibraryStore,
    private val settings: SettingsStore,
    private val ui: UiStore,
) {
    private val buffer = ProgressBuffer(scope, 500) { id, d, t -> applyProgress(id, d, t) }

    fun get(id: String): DownloadItem? = library.state.value.downloads[id]
    fun isDownloaded(id: String): Boolean = get(id)?.status == DownloadStatus.DONE

    fun startDownload(track: Track, dirOverride: String? = null) {
        val existing = get(track.id)
        if (existing?.status == DownloadStatus.DOWNLOADING || existing?.status == DownloadStatus.QUEUED) return
        if (existing?.status == DownloadStatus.DONE) {
            ui.toast("Already downloaded — see the Downloads view", ToastKind.INFO)
            return
        }
        library.setDownload(track.id, DownloadItem(track = track, path = existing?.path, status = DownloadStatus.QUEUED))
        try {
            val s = settings.state.value
            val kbps = when (s.downloadQuality) { DownloadQuality.STANDARD -> 128; DownloadQuality.HIGH -> 192; DownloadQuality.LOSSLESS -> null }
            manager.enqueue(track, dirOverride ?: s.downloadDir, kbps, s.exportDownloads)
        } catch (e: Exception) {
            library.patchDownload(track.id) { it.copy(status = DownloadStatus.FAILED, progress = 0.0) }
            ui.toast("Download failed: ${e.message ?: "unknown error"}", ToastKind.ERROR)
        }
    }

    /** Cancelling takes the song off the Downloads list (its partial file is deleted). */
    fun cancelDownload(id: String) {
        manager.cancel(id)
        library.removeDownload(id)
    }

    private fun applyProgress(id: String, downloaded: Long, total: Long) {
        library.patchDownload(id) {
            it.copy(
                status = DownloadStatus.DOWNLOADING,
                progress = if (total > 0) minOf(1.0, downloaded.toDouble() / total) else 0.0,
                downloaded = downloaded, total = total,
            )
        }
    }

    /** The manager's queue is memory-only: rows persisted as queued/downloading died with the last session. */
    private fun reconcileStale() {
        val live = manager.queueSnapshot().map { it.id }.filter { it.isNotEmpty() }
        val statuses = library.state.value.downloads.mapValues { (_, v) ->
            when (v.status) {
                DownloadStatus.QUEUED -> "queued"; DownloadStatus.DOWNLOADING -> "downloading"
                DownloadStatus.DONE -> "done"; DownloadStatus.FAILED -> "failed"
            }
        }
        for (id in staleDownloadIds(statuses, live)) library.patchDownload(id) { it.copy(status = DownloadStatus.FAILED, progress = 0.0) }
    }

    fun start() {
        reconcileStale()
        scope.launch {
            manager.events.collect { e ->
                when (e.type) {
                    "start" -> applyProgress(e.id, 0, 0)
                    "progress" -> buffer.push(e.id, e.downloaded ?: 0, e.total ?: 0)
                    "done" -> if (!e.path.isNullOrEmpty()) {
                        buffer.flush(e.id)
                        val item = library.state.value.downloads[e.id]
                        library.setDownload(
                            e.id,
                            DownloadItem(
                                track = item?.track ?: Track(id = e.id, title = e.id, artist = "", duration = 0, thumb = ""),
                                path = e.path, status = DownloadStatus.DONE, progress = 1.0,
                            ),
                        )
                        // one toast when the queue drains, not one per song of a "Download all"
                        val busy = library.state.value.downloads.values.any { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
                        if (!busy) ui.toast("Downloads finished", ToastKind.SUCCESS)
                    }
                    "failed" -> {
                        buffer.flush(e.id)
                        library.patchDownload(e.id) { it.copy(status = DownloadStatus.FAILED, progress = 0.0) }
                        ui.toast("Download failed: ${e.reason ?: "unknown error"}", ToastKind.ERROR)
                    }
                    "cancelled" -> { buffer.flush(e.id); library.removeDownload(e.id) }
                }
            }
        }
    }

    /** "Download all" for a playlist or album: every song not already downloaded or on its way; local files skipped. */
    fun downloadAll(tracks: List<Track>, what: String) {
        val seen = HashSet<String>()
        val fresh = tracks.filter { t ->
            if (!t.localPath.isNullOrEmpty() || t.id.startsWith("local:") || !seen.add(t.id)) return@filter false
            val st = get(t.id)?.status
            st != DownloadStatus.DONE && st != DownloadStatus.DOWNLOADING && st != DownloadStatus.QUEUED
        }
        if (fresh.isEmpty()) { ui.toast("Everything in $what is already downloaded", ToastKind.INFO); return }
        val go = {
            ui.toast("Downloading ${fresh.size} ${if (fresh.size == 1) "song" else "songs"} from $what", ToastKind.INFO)
            fresh.forEach { startDownload(it) }
        }
        if (fresh.size <= DOWNLOAD_ALL_CONFIRM) return go()
        val gb = maxOf(0.1, Math.floor(fresh.size * 0.04 * 10 + 0.5) / 10)
        ui.openDialog(
            DialogRequest(
                title = "Download ${fresh.size} songs?",
                body = "That's roughly $gb GB. They download two at a time; you can cancel any of them in Downloads.",
                confirmLabel = "Download all",
                onConfirm = { go() },
            ),
        )
    }

    companion object { const val DOWNLOAD_ALL_CONFIRM = 25 }
}
