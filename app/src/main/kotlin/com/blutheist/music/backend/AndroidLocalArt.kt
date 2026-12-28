package com.blutheist.music.backend

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Cover thumbnails for the Local library (port of BlutheistNative.extractArt): a small JPEG per song — its own embedded
 * picture, else the media index's thumbnail, else a cover file beside it — written as `<hash>.jpg` into [dir].
 * Songs of one album in one folder share the thumbnail made for the first.
 */
class AndroidLocalArt(private val context: Context, val dir: File) {
    companion object {
        private const val ART_SIZE = 320
        private val COVER_FILES = listOf("cover", "folder", "album", "albumart", "albumartsmall", "front", "artwork")
        private val NAME = Regex("[a-f0-9]{16}\\.(jpg|png)")
        private val HASH = Regex("[a-f0-9]{16}")
    }

    private val albumArt = ConcurrentHashMap<String, ByteArray>()
    @Volatile private var ids: Map<String, LongArray>? = null

    /** `freshArt` for [LocalLibrary]: the cover on disk when it is newer than the file itself. */
    fun freshArt(hash: String, fileMtimeMs: Long): String? {
        for (ext in listOf("jpg", "png")) {
            val f = File(dir, "$hash.$ext")
            if (f.isFile && f.length() > 0 && f.lastModified() >= fileMtimeMs) return "localart://$hash.$ext"
        }
        return null
    }

    /** One extracted cover's file; the name is strictly validated so only this cache is addressable. */
    private fun artFile(name: String): File? = if (NAME.matches(name)) File(dir, name) else null

    /** The cover's bytes and type, for the localart:// protocol. */
    fun readArtFile(name: String): Pair<ByteArray, String>? {
        val f = artFile(name) ?: return null
        return try { f.readBytes() to (if (name.endsWith(".png")) "image/png" else "image/jpeg") } catch (_: Exception) { null }
    }

    /** The cover as a `file://` address the media session can load, or null when there is no such file. */
    fun artUri(name: String): String? = artFile(name)?.takeIf { it.isFile && it.length() > 0 }?.let { Uri.fromFile(it).toString() }

    @Synchronized
    private fun artIds(reset: Boolean): Map<String, LongArray> {
        ids?.let { if (!reset) return it }
        val map = ConcurrentHashMap<String, LongArray>()
        try {
            @Suppress("DEPRECATION")
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.DATA, MediaStore.Audio.Media._ID, MediaStore.Audio.Media.ALBUM_ID), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val p = c.getString(0) ?: continue
                    map[p] = longArrayOf(c.getLong(1), if (c.isNull(2)) 0L else c.getLong(2))
                }
            }
        } catch (_: Exception) {
        }
        ids = map
        return map
    }

    /** (done file names, missed hashes). [items] = (path, 16-hex hash). Feed the result to `LocalLibrary.attachArt`. */
    suspend fun extract(items: List<Pair<String, String>>, reset: Boolean = false): Pair<List<String>, List<String>> {
        if (reset) { albumArt.clear(); artIds(true) }
        dir.mkdirs()
        val index = artIds(false)
        val done = ConcurrentHashMap.newKeySet<String>()
        val missed = ConcurrentHashMap.newKeySet<String>()
        val gate = Semaphore(maxOf(2, minOf(4, Runtime.getRuntime().availableProcessors())))
        coroutineScope {
            items.map { (path, hash) ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        try {
                            if (!HASH.matches(hash)) return@withPermit
                            val target = File(dir, "$hash.jpg")
                            val src = File(path)
                            if (target.length() > 0 && target.lastModified() >= src.lastModified()) { done.add("$hash.jpg"); return@withPermit }
                            val jpg = artFor(path, index[path])
                            if (jpg == null) { missed.add(hash); return@withPermit }
                            val tmp = File(dir, "$hash.tmp")
                            tmp.writeBytes(jpg)
                            if (tmp.renameTo(target)) done.add("$hash.jpg") else tmp.delete()
                        } catch (_: Throwable) {
                            // left alone: tried again by the next pass
                        }
                    }
                }
            }.awaitAll()
        }
        return done.toList() to missed.toList()
    }

    private fun artFor(path: String, id: LongArray?): ByteArray? {
        val file = File(path)
        var albumKey: String? = null
        if (id != null && id[1] > 0 && file.parent != null) {
            albumKey = "${id[1]}|${file.parent}"
            albumArt[albumKey]?.let { return it }
        }
        var jpg: ByteArray? = null
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            jpg = smallJpeg(r.embeddedPicture)
        } catch (_: Throwable) {
        } finally {
            try { r.release() } catch (_: Throwable) { }
        }
        if (jpg == null && id != null && id[0] > 0 && Build.VERSION.SDK_INT >= 29) {
            try {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id[0])
                jpg = jpegOf(context.contentResolver.loadThumbnail(uri, Size(ART_SIZE, ART_SIZE), null))
            } catch (_: Throwable) {
            }
        }
        if (jpg == null) {
            val parent = file.parentFile
            if (parent != null) {
                outer@ for (base in COVER_FILES) for (ext in listOf(".jpg", ".jpeg", ".png")) {
                    val f = File(parent, base + ext)
                    if (f.isFile && f.length() > 0 && f.length() < 8L * 1024 * 1024) {
                        jpg = smallJpeg(try { f.readBytes() } catch (_: Exception) { null })
                        if (jpg != null) break@outer
                    }
                }
            }
        }
        if (jpg != null && albumKey != null) albumArt[albumKey] = jpg
        return jpg
    }

    /** Any picture's bytes as a small JPEG (long side at most 320 px), or null when it is not a picture. */
    private fun smallJpeg(data: ByteArray?): ByteArray? {
        if (data == null || data.isEmpty()) return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (o.outWidth / (sample * 2) >= ART_SIZE && o.outHeight / (sample * 2) >= ART_SIZE) sample *= 2
            val d = BitmapFactory.Options().apply { inSampleSize = sample }
            jpegOf(BitmapFactory.decodeByteArray(data, 0, data.size, d))
        } catch (_: Throwable) {
            null
        }
    }

    private fun jpegOf(bmp: Bitmap?): ByteArray? {
        if (bmp == null) return null
        return try {
            val w = bmp.width; val h = bmp.height
            val longSide = maxOf(w, h)
            val use = if (longSide > ART_SIZE) {
                val k = ART_SIZE.toFloat() / longSide
                Bitmap.createScaledBitmap(bmp, maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k)), true)
            } else bmp
            val out = ByteArrayOutputStream(24 * 1024)
            use.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (use !== bmp) use.recycle()
            bmp.recycle()
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }
}
