package com.blutheist.music.backend

import android.Manifest
import android.content.Context
import android.net.Uri
import android.content.ContentUris
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import com.blutheist.music.nativebridge.NativeBridge
import java.io.File

/** Android implementations of the Local-library seams: java.io folders, the platform tag reader, the MediaStore index. */

class AndroidFolderFs : FolderFs {
    override fun isDirectory(path: String) = try { File(path).isDirectory } catch (_: Exception) { false }

    override fun list(dir: String): List<FsEntry>? = try {
        File(dir).listFiles()?.map { FsEntry(it.name, it.isDirectory, it.isFile) }
    } catch (_: Exception) { null }

    override fun stat(path: String): FileStat? = try {
        File(path).takeIf { it.isFile }?.let { FileStat(it.length(), it.lastModified()) }
    } catch (_: Exception) { null }
}

/**
 * Tags from the platform's own readers (MediaMetadataRetriever; MediaExtractor for the codec, which is what tells ALAC
 * from AAC inside .m4a); ReplayGain from the Rust parser (golden-tested against the original music-metadata).
 */
class AndroidTagReader : TagReader {
    override suspend fun read(path: String): FileTags? {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(path)
            fun key(k: Int): String? = mmr.extractMetadata(k)
            val genre = key(MediaMetadataRetriever.METADATA_KEY_GENRE)
            return FileTags(
                title = key(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = key(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                albumArtist = key(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                album = key(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                genre = genre,
                durationSec = key(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull()?.div(1000.0),
                codec = codecOf(path),
                gainDb = NativeBridge.gainFromFile(path).takeIf { it.isFinite() },
            )
        } catch (_: Exception) {
            return null // untagged or unreadable — the file name stands
        } finally {
            try { mmr.release() } catch (_: Exception) { }
        }
    }

    private fun codecOf(path: String): String? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(path)
            (0 until ex.trackCount).firstNotNullOfOrNull { i ->
                ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.takeIf { it.startsWith("audio/") }
            }?.removePrefix("audio/")?.lowercase()
        } catch (_: Exception) {
            null
        } finally {
            try { ex.release() } catch (_: Exception) { }
        }
    }
}

/** Android's media index: every song and music folder on the phone (internal storage and SD card) without walking directories. */
class MediaStoreIndex(private val context: Context) {
    fun hasPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    private val notMusic = "${MediaStore.Audio.Media.IS_RINGTONE}=0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION}=0 AND ${MediaStore.Audio.Media.IS_ALARM}=0"

    /** Null without permission; an empty list when the index can't be read (the caller then scans the folders). */
    @Suppress("DEPRECATION")
    fun audioFiles(): List<LocalLibrary.IndexedFile>? {
        if (!hasPermission()) return null
        val cols = arrayOf(
            MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val out = ArrayList<LocalLibrary.IndexedFile>()
        try {
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, notMusic, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val p = c.getString(0)
                    if (p.isNullOrEmpty()) continue
                    out.add(
                        LocalLibrary.IndexedFile(
                            p, if (c.isNull(1)) "" else c.getString(1), if (c.isNull(2)) "" else c.getString(2), if (c.isNull(3)) "" else c.getString(3),
                            if (c.isNull(4)) 0 else c.getLong(4), if (c.isNull(5)) 0 else c.getLong(5), if (c.isNull(6)) 0 else c.getLong(6),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            // no media index: the caller falls back to scanning the folders
        }
        return out
    }

    /** The index's own address of the file at [path], for deleting it; null when the index doesn't list it. */
    @Suppress("DEPRECATION")
    fun uriFor(path: String): Uri? = try {
        val all = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(all, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA}=?", arrayOf(path), null)?.use { c ->
            if (c.moveToFirst()) ContentUris.withAppendedId(all, c.getLong(0)) else null
        }
    } catch (_: Exception) {
        null
    }

    /** Every folder that holds music with its song count (path -> count). */
    @Suppress("DEPRECATION")
    fun audioFolders(): Pair<Boolean, Map<String, Int>> {
        if (!hasPermission()) return false to emptyMap()
        val counts = LinkedHashMap<String, Int>()
        try {
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media.DATA), notMusic, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val p = c.getString(0) ?: continue
                    val dir = File(p).parentFile?.absolutePath ?: continue
                    counts[dir] = (counts[dir] ?: 0) + 1
                }
            }
        } catch (_: Exception) {
            // no media index: the page falls back to the standard Music and Download folders
        }
        return true to counts
    }
}
