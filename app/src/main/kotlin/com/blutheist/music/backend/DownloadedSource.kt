package com.blutheist.music.backend

import java.io.File

/**
 * Which downloaded file may be played in place of a stream (main.ts `setDownloadedFileLookup`: an approved place and a
 * playable format): the app's own folders, or the shared media store the download was exported to.
 */
object DownloadedSource {
    fun accept(path: String, ownRoots: List<String>): Boolean {
        if (path.startsWith("content://")) return path.startsWith("content://media/")
        if (!path.startsWith("/") || !AudioTypes.isPlayable(path)) return false
        return try {
            val file = File(path).canonicalPath
            ownRoots.any { file.startsWith(File(it).canonicalPath + File.separator) }
        } catch (_: Exception) { false }
    }
}
