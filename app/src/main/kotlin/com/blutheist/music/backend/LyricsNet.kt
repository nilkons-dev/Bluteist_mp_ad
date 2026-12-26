package com.blutheist.music.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/**
 * The lyric providers' HTTP: one GET with its own whole-call timeout, the body as text, or null.
 * [onUnreachable] fires when the host never answered (DNS, refused, timed out); [onHttpError] when it answered with an HTTP error.
 * A cancelled lookup is neither — cancellation propagates and fires nothing.
 */
class LyricsNet(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().retryOnConnectionFailure(true).build()

    suspend fun getText(
        url: String,
        timeoutMs: Long = 6000,
        headers: Map<String, String> = emptyMap(),
        onUnreachable: (() -> Unit)? = null,
        onHttpError: ((Int) -> Unit)? = null,
    ): String? {
        val request = Request.Builder().url(url)
            .header("User-Agent", AGENT)
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        val call = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(request)
        return try {
            call.awaitResponse().use { r ->
                if (!r.isSuccessful) {
                    onHttpError?.invoke(r.code)
                    null
                } else {
                    r.body?.string()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            onUnreachable?.invoke()
            null
        }
    }

    companion object {
        const val AGENT = "Blutheist (https://github.com/nilkons-dev/Bluteist_mp_pc)"
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
