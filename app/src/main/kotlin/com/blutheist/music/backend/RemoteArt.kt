package com.blutheist.music.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Cover bytes for the colour reading of a cover (electron/remote-art.ts). YouTube's thumbnail host sends no CORS header, so a page
 * could show those covers but never read their pixels; this fetches them instead. Only that host, only https, only images, at most
 * 4 MB: it can't be used to reach anything else.
 */
class RemoteArt(client: OkHttpClient) {
    companion object {
        private val HOST = Regex("^i\\d?\\.ytimg\\.com$")
        const val MAX_BYTES = 4 * 1024 * 1024
        const val TIMEOUT_MS = 8000L
    }

    // Redirects are errors (redirect: "error"): a thumbnail never needs one, and a redirect could leave the host.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

    /** The cover's bytes, or null when the URL isn't a YouTube thumbnail or the image can't be had. */
    suspend fun bytes(raw: String): ByteArray? {
        val url = raw.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || !HOST.matches(url.host) || url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443) return null
        return try {
            withContext(Dispatchers.IO) {
                http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    if (res.header("content-type").orEmpty().let { !it.startsWith("image/", ignoreCase = true) }) return@use null
                    if ((res.header("content-length")?.toLongOrNull() ?: 0L) > MAX_BYTES) return@use null
                    val src = res.body?.source() ?: return@use null
                    val buf = okio.Buffer()
                    while (buf.size <= MAX_BYTES) { if (src.read(buf, 8192) < 0) break }
                    if (buf.size > MAX_BYTES) null else buf.readByteArray()
                }
            }
        } catch (_: Exception) { null }
    }
}
