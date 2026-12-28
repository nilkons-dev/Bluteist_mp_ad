package com.blutheist.music.backend

import com.blutheist.music.data.DataFiles
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Songs downloaded to this device, by YouTube id → file, so playback uses the file instead of streaming the song again
 * (electron/downloaded-files.ts). Rebuilt from the library store whenever it is saved, and told about a download the moment
 * it finishes (the store's own save can trail by a couple of seconds).
 */
class DownloadedFiles(
    private val files: DataFiles,
    /** Whether the saved address is still there: a path, or a media-store `content://` URI. */
    private val exists: (String) -> Boolean = { File(it).isFile },
) {
    private val lock = Any()
    private var byId: MutableMap<String, String>? = null

    private fun fromLibrary(data: JsonElement?): MutableMap<String, String> {
        val out = HashMap<String, String>()
        val downloads = (((data as? JsonObject)?.get("state") as? JsonObject)?.get("downloads")) as? JsonObject ?: return out
        for ((id, d) in downloads) {
            val o = d as? JsonObject ?: continue
            val status = (o["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val path = (o["path"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (status == "done" && !path.isNullOrEmpty()) out[id] = path
        }
        return out
    }

    private fun index(): MutableMap<String, String> = byId ?: fromLibrary(files.read("library")?.takeIf { it !is JsonNull }).also { byId = it }

    /** The library store as it was just saved; null forgets everything (a data reset). */
    fun noteLibrary(data: JsonElement?) = synchronized(lock) { byId = if (data == null || data is JsonNull) null else fromLibrary(data) }

    /** The library store as it is in memory: the finished downloads' files (what [noteLibrary] reads out of the saved JSON). */
    fun noteLibraryDownloads(done: Map<String, String>) = synchronized(lock) { byId = HashMap(done) }

    fun noteDownloaded(id: String, file: String) = synchronized(lock) { index()[id] = file; Unit }

    /** The finished download's file for this id, while it's still on disk. */
    fun path(id: String): String? {
        val file = synchronized(lock) { index()[id] } ?: return null
        return try { if (exists(file)) file else null } catch (_: Exception) { null }
    }
}
