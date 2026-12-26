package com.blutheist.music.backend

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalScanTest {
    private class Mem(var json: String? = null) : LibraryPersistence {
        override suspend fun read() = json
        override suspend fun write(json: String) { this.json = json }
    }

    private class Fs(val tree: Map<String, List<FsEntry>>, val mtime: Map<String, Long> = emptyMap(), val sizes: Map<String, Long> = emptyMap()) : FolderFs {
        /** 0 = normal, 1 = listing fails, 2 = listing answers empty */
        var mode = 0
        override fun isDirectory(path: String) = tree.containsKey(path)
        override fun list(dir: String) = when (mode) { 1 -> null; 2 -> emptyList(); else -> tree[dir] }
        override fun stat(path: String) = if (path.endsWith("gone.mp3")) null else FileStat(sizes[path] ?: 1000, mtime[path] ?: 5000)
    }

    private class Logic : LocalLogic {
        override fun normalize(path: String) = path.trim().trimEnd('/').ifEmpty { null }
        override fun isNonMusic(rel: String, fileName: String) = rel.lowercase().contains("recordings") || fileName.startsWith("voice")
        override fun seed(input: JsonObject) = buildJsonObject { put("fresh", buildJsonArray {}); put("subfolders", buildJsonArray {}) }
        override fun trackBase(path: String) = Triple("local:" + path.hashCode(), path.substringAfterLast('/').substringBeforeLast('.'), "Unknown artist")
    }

    private class Tags(val map: Map<String, FileTags?>) : TagReader {
        val reads = ArrayList<String>()
        override suspend fun read(path: String): FileTags? { synchronized(reads) { reads.add(path) }; return map[path] }
    }

    private fun d(n: String) = FsEntry(n, true, false)
    private fun f(n: String) = FsEntry(n, false, true)

    private val tree = mapOf(
        "/m" to listOf(f("a.mp3"), f("short.mp3"), f("w.wma"), f("alac.m4a"), f("voice memo.mp3"), f("t.txt"), f(".h.mp3"), d("Recordings"), d("sub"), f("gone.mp3")),
        "/m/Recordings" to listOf(f("r.mp3")),
        "/m/sub" to listOf(f("b.flac")),
    )
    private val tagMap = mapOf(
        "/m/a.mp3" to FileTags(title = "  Real  ", artist = "Art", album = "Alb", genre = "Pop", durationSec = 200.4, codec = "MPEG", gainDb = -3.5),
        "/m/short.mp3" to FileTags(durationSec = 12.0, codec = "mpeg"),
        "/m/alac.m4a" to FileTags(durationSec = 100.0, codec = "alac"),
        "/m/voice memo.mp3" to FileTags(durationSec = 100.0, codec = "mpeg"),
        "/m/Recordings/r.mp3" to FileTags(durationSec = 100.0, codec = "mpeg"),
        "/m/sub/b.flac" to FileTags(title = "", artist = null, albumArtist = "AA", durationSec = 59.5, codec = "flac"),
    )

    private var now = 1_000_000L

    private fun lib(store: Mem, fs: Fs, tags: Tags) = LocalLibrary(store, fs, tags = tags, logic = Logic(), clock = { now++ }, collator = Comparator { a, b -> a.compareTo(b) })

    @Test fun scanReadsTagsAndFilters() = runBlocking {
        val tags = Tags(tagMap)
        val l = lib(Mem(), Fs(tree), tags)
        l.addFolders(listOf("/m"))
        val r = l.scan(filterNonMusic = true)
        val byPath = r.tracks.associateBy { it.path }
        // kept: a.mp3, sub/b.flac; dropped: short (<30s), wma, alac (unplayable), voice memo + Recordings (non-music), txt, hidden, gone (no stat)
        assertEquals(setOf("/m/a.mp3", "/m/sub/b.flac"), byPath.keys)
        val a = byPath["/m/a.mp3"]!!
        assertEquals("Real", a.title); assertEquals("Art", a.artist); assertEquals("Alb", a.album); assertEquals("Pop", a.genre)
        assertEquals(200, a.duration); assertEquals("mpeg", a.codec); assertEquals(-3.5, a.gainDb!!, 0.0)
        val b = byPath["/m/sub/b.flac"]!!
        assertEquals("b", b.title); assertEquals("AA", b.artist); assertEquals(60, b.duration)
        assertEquals(listOf(UnplayableCount("WMA", 1), UnplayableCount("ALAC", 1)).sortedBy { it.format }, r.unplayable!!.sortedBy { it.format })
        assertTrue(r.scannedAt >= 1_000_000L)
    }

    @Test fun nonMusicKeptWhenFilterOff() = runBlocking {
        val l = lib(Mem(), Fs(tree), Tags(tagMap))
        l.addFolders(listOf("/m"))
        val paths = l.scan(false).tracks.map { it.path }.toSet()
        assertTrue("/m/voice memo.mp3" in paths && "/m/Recordings/r.mp3" in paths)
    }

    @Test fun unchangedFilesAreNotReread() = runBlocking {
        val tags = Tags(tagMap)
        val l = lib(Mem(), Fs(tree), tags)
        l.addFolders(listOf("/m"))
        l.scan(true)
        l.scan(true)
        // only the files that were dropped (never stored) are read again; the kept ones carry forward
        assertTrue(tags.reads.count { it == "/m/a.mp3" } == 1)
    }

    @Test fun unlistableFolderKeepsItsOldSongs() = runBlocking {
        val fs = Fs(tree)
        val l = lib(Mem(), fs, Tags(tagMap))
        l.addFolders(listOf("/m"))
        assertEquals(2, l.scan(true).tracks.size)
        fs.mode = 1 // the folder can't be listed (permission, remounting card): its songs stay
        assertEquals(2, l.scan(true).tracks.size)
    }

    @Test fun emptyListingNeverEmptiesTheLibrary() = runBlocking {
        val fs = Fs(tree)
        val l = lib(Mem(), fs, Tags(tagMap))
        l.addFolders(listOf("/m"))
        val ok = l.scan(true)
        fs.mode = 2 // storage answers "nothing" (still waking up)
        val after = l.scan(true)
        assertEquals(2, after.tracks.size)
        assertEquals(ok.scannedAt, after.scannedAt) // a scan that saw nothing does not count as done
    }

    @Test fun unreadableTagsFallBackToFileName() = runBlocking {
        val tags = Tags(mapOf("/m/a.mp3" to null))
        val l = lib(Mem(), Fs(mapOf("/m" to listOf(f("a.mp3")))), tags)
        l.addFolders(listOf("/m"))
        // no tags and no duration: excluded rather than guessed about
        assertEquals(0, l.scan(true).tracks.size)
    }

    @Test fun concurrentScansShare() = runBlocking {
        val tags = Tags(tagMap)
        val l = lib(Mem(), Fs(tree), tags)
        l.addFolders(listOf("/m"))
        val x = async { l.scan(true) }
        val y = async { l.scan(true) }
        assertEquals(x.await().tracks.size, y.await().tracks.size)
        assertEquals(1, tags.reads.count { it == "/m/a.mp3" })
        assertNotNull(l.read().tracks.firstOrNull())
        assertNull(l.trackById("nope"))
    }
}

class LocalOpenedFilesTest {
    private class Mem(var json: String? = null) : LibraryPersistence {
        override suspend fun read() = json
        override suspend fun write(json: String) { this.json = json }
    }
    private class Fs(val files: Set<String>) : FolderFs {
        override fun isDirectory(path: String) = false
        override fun list(dir: String): List<FsEntry>? = null
        override fun stat(path: String) = if (path in files) FileStat(10, 7000) else null
    }
    private class Logic : LocalLogic {
        override fun normalize(path: String) = path
        override fun isNonMusic(rel: String, fileName: String) = false
        override fun seed(input: JsonObject) = buildJsonObject {}
        override fun trackBase(path: String) = Triple("local:" + path, path.substringAfterLast('/').substringBeforeLast('.'), "Unknown artist")
    }
    private class Tags(val m: Map<String, FileTags?>) : TagReader { override suspend fun read(path: String) = m[path] }

    private fun lib(opened: Mem, files: Set<String>, tags: Map<String, FileTags?>, art: (String, Long) -> String? = { _, _ -> null }) =
        LocalLibrary(Mem(), Fs(files), openedStore = opened, freshArt = art, tags = Tags(tags), logic = Logic(), collator = Comparator { a, b -> a.compareTo(b) })

    @Test fun opensKnownPlayableFilesOnly() = runBlocking {
        val opened = Mem()
        val l = lib(opened, setOf("/a/x.mp3", "/a/y.wma", "/a/z.m4a", "/a/t.txt"), mapOf("/a/x.mp3" to FileTags(durationSec = 5.0, codec = "mpeg"), "/a/z.m4a" to FileTags(durationSec = 9.0, codec = "alac")))
        val r = l.openFiles(listOf("/a/x.mp3", "/a/y.wma", "/a/z.m4a", "/a/t.txt", "/a/missing.mp3", "/a/x.mp3"))
        assertEquals(listOf("/a/x.mp3"), r.tracks.map { it.path }) // short clips are fine here, the 30 s minimum is the scan's
        assertEquals(listOf("WMA", "ALAC"), r.unplayable)
        assertEquals(listOf("local:/a/x.mp3"), l.openedFiles().map { it.id })
        assertNotNull(l.trackById("local:/a/x.mp3"))
        assertEquals("/a/x.mp3", l.localStreamPath("local:/a/x.mp3"))
        assertNull(l.localStreamPath("local:nope"))
    }

    @Test fun newestFirstDedupedAndForgettable() = runBlocking {
        val files = setOf("/a/1.mp3", "/a/2.mp3")
        val l = lib(Mem(), files, mapOf("/a/1.mp3" to FileTags(durationSec = 5.0, codec = "mpeg"), "/a/2.mp3" to FileTags(durationSec = 5.0, codec = "mpeg")))
        l.openFiles(listOf("/a/1.mp3"))
        l.openFiles(listOf("/a/2.mp3", "/a/1.mp3"))
        assertEquals(listOf("local:/a/2.mp3", "local:/a/1.mp3"), l.openedFiles().map { it.id })
        assertEquals(listOf("local:/a/1.mp3"), l.forgetOpenedFile("local:/a/2.mp3").map { it.id })
    }

    @Test fun keptCoverIsUsedAndPersistedListReloads() = runBlocking {
        val opened = Mem()
        val l = lib(opened, setOf("/a/1.mp3"), mapOf("/a/1.mp3" to FileTags(durationSec = 5.0, codec = "mpeg")), art = { h, m -> if (m == 7000L) "localart://$h.jpg" else null })
        val t = l.openFiles(listOf("/a/1.mp3")).tracks.single()
        assertEquals("localart://${t.id.removePrefix("local:")}.jpg", t.art)
        val again = lib(opened, emptySet(), emptyMap())
        assertEquals(listOf(t.id), again.openedFiles().map { it.id })
    }
}
