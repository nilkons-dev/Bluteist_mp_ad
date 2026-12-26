package com.blutheist.music.backend

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.text.Collator
import java.util.Locale

data class BrowseDir(val name: String, val path: String, val audio: Int)
data class DirListing(val path: String, val parent: String?, val dirs: List<BrowseDir>, val audioCount: Int, val readable: Boolean)
data class StorageRoot(val label: String, val path: String)

/**
 * The data behind the in-app folder browser (main.ts `android:listDir` / `android:storageRoots`): shared storage, SD / USB
 * volumes and the app's own folders, nothing else. Blocking file calls: run on an IO thread.
 */
class FolderBrowse(
    private val storageRoot: String?,
    private val dataDir: String,
    private val externalFilesDir: String?,
    private val volumes: String = "/storage",
) {
    private val audioExt = Regex("\\.(mp3|m4a|aac|flac|ogg|oga|opus|wav|webm|wma|alac|aiff?)$", RegexOption.IGNORE_CASE)

    private fun resolve(p: String): String = File(p).absoluteFile.toPath().normalize().toString()

    fun insideBrowsable(p: String): Boolean {
        val r = resolve(p)
        return listOfNotNull(storageRoot, volumes, dataDir, externalFilesDir).any { r == it || r.startsWith(it + File.separator) }
    }

    // Links are neither files nor folders here, as with Node's directory entries.
    private fun isDir(f: File) = Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS)
    private fun isAudio(f: File) = audioExt.containsMatchIn(f.name) && Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)

    fun list(dir: String? = null): DirListing {
        val resolved = resolve(dir?.takeIf { it.isNotEmpty() } ?: storageRoot ?: volumes)
        require(insideBrowsable(resolved)) { "That folder can't be browsed" }
        val entries = File(resolved).listFiles()
        val visible = entries.orEmpty().filter { !it.name.startsWith(".") }
        val dirs = visible
            // "Android" holds other apps' private data and is empty or denied to us.
            .filter { isDir(it) && !(resolved == storageRoot && it.name == "Android") }
            .map { child -> BrowseDir(child.name, child.path, child.listFiles().orEmpty().count { !it.name.startsWith(".") && isAudio(it) }) }
            .sortedWith { a, b -> naturalCompare(a.name, b.name) }
        val parent = File(resolved).parent?.takeIf { insideBrowsable(it) }
        return DirListing(resolved, parent, dirs, visible.count(::isAudio), entries != null)
    }

    /** Internal storage plus any SD card / USB volume mounted under /storage. */
    fun roots(): List<StorageRoot> {
        val out = ArrayList<StorageRoot>()
        storageRoot?.let { out.add(StorageRoot("Internal storage", it)) }
        for (e in File(volumes).listFiles().orEmpty()) {
            if (e.name == "emulated" || e.name == "self") continue
            if ((e.isDirectory || Files.isSymbolicLink(e.toPath())) && e.canRead()) out.add(StorageRoot("SD card / USB (${e.name})", e.path))
        }
        return out
    }

    companion object {
        private val part = Regex("[0-9]+|[^0-9]+")
        /** `localeCompare(…, { sensitivity: "base", numeric: true })`: case and accents ignored, digit runs by value. */
        fun naturalCompare(a: String, b: String, locale: Locale = Locale.getDefault()): Int {
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            val x = part.findAll(a).map { it.value }.toList()
            val y = part.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(x.size, y.size)) {
                val c = if (x[i][0] in '0'..'9' && y[i][0] in '0'..'9') x[i].toBigInteger().compareTo(y[i].toBigInteger())
                else collator.compare(x[i], y[i])
                if (c != 0) return c
            }
            return x.size - y.size
        }
    }
}
