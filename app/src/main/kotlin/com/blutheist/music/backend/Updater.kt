package com.blutheist.music.backend

import com.blutheist.music.data.DataFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

enum class UpdateStatus { Idle, Checking, Current, Available, Downloading, Ready, Error }

data class UpdateState(
    val status: UpdateStatus = UpdateStatus.Idle,
    /** the version running now */
    val current: String = "",
    /** the newer version, once one is found */
    val version: String? = null,
    val percent: Int? = null,
    val error: String? = null,
    /** This app installs updates itself. Never on Android: the update opens the download page (the original's Mac behaviour). */
    val installs: Boolean = false,
)

/**
 * Updates (electron/updater.ts). Asks GitHub for Blutheist's newest release at launch and every six hours and says so when there
 * is one; nothing installs by itself. The release check reads where `…/releases/latest` redirects to: no API, so no rate limit.
 * Off until this app has releases of its own ([UPDATES_ENABLED], as in the original); Android has no in-place installer for a
 * sideloaded app, so "Update" opens [DOWNLOAD_PAGE].
 */
class Updater(
    client: OkHttpClient,
    private val files: DataFiles,
    private val scope: CoroutineScope,
    private val currentVersion: String,
    /** A system notification, once per version (the UI stage posts it). */
    private val notify: (version: String) -> Unit = {},
    private val enabled: Boolean = UPDATES_ENABLED,
    private val releases: String = RELEASES,
) {
    companion object {
        const val UPDATES_ENABLED = false
        const val RELEASES = "https://github.com/YOUR_GITHUB_USERNAME/Blutheist/releases"
        const val DOWNLOAD_PAGE = "https://github.com/nilkons-dev/Bluteist_mp_pc"
        const val FIRST_CHECK_MS = 20_000L
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
        private val VERSION = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$")
        private val TAG = Regex("/releases/tag/([^/?#]+)/?$")

        /** `tag` as a version when it's ahead of `current` ("v1.2.0" over "1.1.9" → "1.2.0"), else null. */
        fun newerVersion(tag: String, current: String): String? {
            val a = VERSION.matchEntire(tag.trim())?.groupValues?.drop(1)?.map { it.toLong() } ?: return null
            val b = VERSION.matchEntire(current.trim())?.groupValues?.drop(1)?.map { it.toLong() } ?: return null
            for (i in 0..2) if (a[i] != b[i]) return if (a[i] > b[i]) a.joinToString(".") else null
            return null
        }

        /** The tag GitHub's /releases/latest redirects to (".../releases/tag/v1.2.0"), or null. */
        fun tagFromLocation(location: String?): String? = TAG.find(location ?: "")?.let { URLDecoder.decode(it.groupValues[1].replace("+", "%2B"), "UTF-8") }
    }

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    private val _state = MutableStateFlow(UpdateState(current = currentVersion))
    val state: StateFlow<UpdateState> = _state
    private var checking: Job? = null

    private fun set(f: (UpdateState) -> UpdateState) { _state.value = f(_state.value) }

    private fun notifyOnce(version: String) {
        val saved = ((files.read("updates") as? JsonObject)?.get("notified") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (saved == version) return
        scope.launch { try { files.write("updates", buildJsonObject { put("notified", version) }) } catch (_: Exception) { } }
        notify(version)
    }

    /** Ask GitHub. An automatic check stays quiet: no "checking", no error, a notification when it finds one. */
    suspend fun checkForUpdates(auto: Boolean = false) {
        if (!enabled) {
            if (!auto) set { it.copy(status = UpdateStatus.Current, error = null) }
            return
        }
        val s = _state.value.status
        if (s == UpdateStatus.Downloading || s == UpdateStatus.Ready) return
        if (checking?.isActive == true) { checking?.join(); return }
        val job = scope.launch {
            val before = _state.value
            if (!auto) set { it.copy(status = UpdateStatus.Checking, error = null) }
            try {
                val (code, location) = withContext(Dispatchers.IO) {
                    http.newCall(Request.Builder().url("$releases/latest").header("User-Agent", "Blutheist/${_state.value.current}").build()).execute().use { it.code to it.header("location") }
                }
                val tag = tagFromLocation(location) ?: throw IllegalStateException("GitHub answered $code")
                val version = newerVersion(tag, _state.value.current)
                if (version == null) { set { it.copy(status = UpdateStatus.Current, version = null, percent = null, error = null) }; return@launch }
                set { it.copy(status = UpdateStatus.Available, version = version, percent = null, error = null) }
                if (auto) notifyOnce(version)
            } catch (e: Exception) {
                if (auto) set { it.copy(status = if (before.status == UpdateStatus.Checking) UpdateStatus.Idle else before.status) }
                else set { it.copy(status = UpdateStatus.Error, error = "Couldn't reach GitHub (${e.message ?: e}).") }
            }
        }
        checking = job
        job.join()
    }

    /** What "Update" does here: the page to open (the UI starts the browser). */
    fun installUpdate(): String? = if (_state.value.version == null) null else DOWNLOAD_PAGE

    /** Start checking: soon after launch, then every six hours. */
    fun start() {
        if (!enabled) return
        scope.launch {
            delay(FIRST_CHECK_MS)
            while (true) { checkForUpdates(true); delay(CHECK_EVERY_MS) }
        }
    }
}
