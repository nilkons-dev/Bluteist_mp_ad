package com.blutheist.music.backend

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Where a cover's bytes come from, for reading its pixels (the source half of `loadArtworkImage`, lib/ambient.ts):
 * a local cover from the art folder, a YouTube thumbnail through [RemoteArt], anything else over https.
 */
class ArtworkLoader(http: OkHttpClient, private val remoteArt: RemoteArt, private val localArt: AndroidLocalArt) {
    private val client = http.newBuilder().callTimeout(RemoteArt.TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

    suspend fun bytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        if (url.startsWith("localart://")) localArt.readArtFile(url.removePrefix("localart://"))?.first
        else remoteArt.bytes(url) ?: fetch(url)
    }

    /** The cover drawn into [size]×[size] as ARGB, like the original's small canvas; null when it can't be read. */
    suspend fun pixels(url: String, size: Int): IntArray? {
        val data = bytes(url) ?: return null
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            var sample = 1
            while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size * 2) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val source = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return@withContext null
            val small = Bitmap.createScaledBitmap(source, size, size, true)
            val out = IntArray(size * size)
            small.getPixels(out, 0, size, 0, 0, size, size)
            if (small !== source) small.recycle()
            source.recycle()
            out
        }
    }

    private fun fetch(url: String): ByteArray? {
        if (!url.startsWith("https://")) return null
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val source = res.body?.source() ?: return@use null
                val buf = okio.Buffer()
                while (buf.size <= MAX_BYTES) { if (source.read(buf, 8192) < 0) break }
                if (buf.size > MAX_BYTES) null else buf.readByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
