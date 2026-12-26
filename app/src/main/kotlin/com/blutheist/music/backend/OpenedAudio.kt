package com.blutheist.music.backend

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Turns an audio file another app handed over ("Open with Blutheist") into a path the library can read (port of
 * OpenedAudio.java): a content:// uri's bytes are copied into the cache, a readable file:// uri is used as it is.
 */
object OpenedAudio {
    private const val MAX_BYTES = 400L * 1024 * 1024
    private const val KEEP_MS = 3L * 24 * 3600 * 1000
    private val UNSAFE = Regex("[^A-Za-z0-9._ -]")

    private fun extensionFor(mime: String?): String {
        val m = mime?.lowercase() ?: return ""
        return when {
            "mpeg" in m || "mp3" in m -> ".mp3"
            "flac" in m -> ".flac"
            "ogg" in m || "opus" in m -> ".ogg"
            "wav" in m -> ".wav"
            "aac" in m -> ".aac"
            "mp4" in m || "m4a" in m -> ".m4a"
            "webm" in m -> ".webm"
            else -> ""
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "audio"
    }

    /** An absolute file path for the audio, or null when it can't be read. Blocking: call off the main thread. */
    fun toPath(context: Context, uri: Uri, mime: String?): String? {
        var partial: File? = null
        return try {
            val direct = if (uri.scheme == "file") uri.path?.let { File(it) }?.takeIf { it.canRead() } else null
            if (direct != null) return direct.absolutePath
            var name = displayName(context, uri).replace(UNSAFE, "_")
            if ('.' !in name) name += extensionFor(mime ?: context.contentResolver.getType(uri))
            val dir = File(context.cacheDir, "open").apply { mkdirs() }
            val now = System.currentTimeMillis()
            dir.listFiles()?.forEach { if (now - it.lastModified() > KEEP_MS) it.delete() }
            val out = File(dir, "${now.toString(36)}-$name")
            partial = out
            val input = context.contentResolver.openInputStream(uri) ?: return null
            var fits = true
            input.use { src ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (fits) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BYTES) fits = false else os.write(buf, 0, n)
                    }
                }
            }
            if (fits) out.absolutePath else { out.delete(); null }
        } catch (_: Exception) {
            partial?.delete()
            null
        }
    }
}
