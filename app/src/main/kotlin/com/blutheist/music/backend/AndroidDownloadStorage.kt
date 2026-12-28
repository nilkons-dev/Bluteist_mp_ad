package com.blutheist.music.backend

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Downloads on Android: files live in the app's own Music folder (no storage permission needed).
 * "Export compatible" copies the finished file into the shared Music/Blutheist folder through MediaStore (API 29+);
 * below that the file simply stays in the app folder (publish returns null).
 * The desktop "choose a folder" override is ignored here: arbitrary paths need MANAGE_EXTERNAL_STORAGE, which was removed on purpose.
 */
class AndroidDownloadStorage(private val context: Context) : DownloadStorage {
    override suspend fun directory(exportCompat: Boolean, override: String?): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "music")
        return File(base, "Blutheist")
    }

    override suspend fun publish(file: File, mime: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Blutheist")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("no output stream")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                uri.toString()
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }
}
