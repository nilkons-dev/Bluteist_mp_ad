package com.blutheist.music.backend

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryTest {
    private class Mem(var json: String? = null) : LibraryPersistence {
        var writes = 0
        override suspend fun read() = json
        override suspend fun write(json: String) { this.json = json; writes++ }
    }

    /** tree: directory path -> entries */
    private class Fs(val tree: Map<String, List<FsEntry>>) : FolderFs {
        override fun isDirectory(path: String) = tree.containsKey(path)
        override fun list(dir: String) = tree[dir]
        override fun stat(path: String): FileStat? = null
    }
    private fun d(n: String) = FsEntry(n, true, false)
    private fun f(n: String) = FsEntry(n, false, true)

    private class Logic(var seedOut: JsonObject = buildJsonObject { put("fresh", buildJsonArray {}); put("subfolders", buildJsonArray {}) }) : LocalLogic {
        override fun normalize(path: String): String? {
            val t = path.trim()
            if (t.isEmpty()) return null
            return if (t == "/") t else t.trimEnd('/')
        }
        override fun isNonMusic(rel: String, fileName: String) = rel.lowercase().contains("recordings")
        override fun seed(input: JsonObject) = seedOut
        override fun trackBase(path: String) = Triple("local:" + path.lowercase().hashCode(), path.substringAfterLast('/').substringBeforeLast('.'), "Unknown artist")
    }

    private val tree = mapOf(
        "/m" to listOf(d("rock"), d("Recordings"), d("empty"), d(".hid"), f("a.mp3")),
        "/m/rock" to listOf(f("x.flac"), d("sub")),
        "/m/rock/sub" to listOf(f("y.mp3")),
        "/m/Recordings" to listOf(f("r.mp3")),
        "/m/empty" to listOf(f("notes.txt")),
        "/m/.hid" to listOf(f("h.mp3")),
        "/other" to listOf(f("o.mp3")),
    )

    private fun lib(store: Mem = Mem(), logic: Logic = Logic()) = LocalLibrary(store, Fs(tree), logic = logic, clock = { 42 }, collator = Comparator { a, b -> a.compareTo(b) })

    @Test fun addExpandsToMusicSubfolders() = runBlocking {
        val l = lib()
        val r = l.addFolders(listOf("/m/"))
        // the original judges a subfolder by paths relative to itself, so "Recordings" is not filtered by its own name
        assertEquals(listOf("/m", "/m/Recordings", "/m/rock"), r.added.map { it.path })
        assertEquals(listOf("m", "Recordings", "rock"), r.added.map { it.name })
        assertEquals(42L, r.added[0].addedAt)
        // same folder twice is a no-op (skipped), and re-expanding adds nothing new
        val again = l.addFolders(listOf("/m"))
        assertEquals(emptyList<String>(), again.added.map { it.path })
        assertEquals(listOf("/m", "/m/Recordings", "/m/rock"), again.skipped)
    }

    @Test fun addIgnoresMissingAndBlank() = runBlocking {
        val r = lib().addFolders(listOf("/nope", "  ", "/other"))
        assertEquals(listOf("/other"), r.added.map { it.path })
        assertEquals(listOf("/nope"), r.skipped)
    }

    @Test fun renameAndRemove() = runBlocking {
        val store = Mem()
        val l = lib(store)
        l.addFolders(listOf("/m"))
        var cur = l.renameFolder("/m", "  My Music  ")
        assertEquals("My Music", cur.folders.first { it.path == "/m" }.displayName)
        cur = l.renameFolder("/m", "   ")
        assertNull(cur.folders.first { it.path == "/m" }.displayName)
        assertTrue(store.writes >= 3)
        val removed = l.removeFolder("/m")
        assertEquals(listOf("/m/Recordings", "/m/rock"), removed.folders.map { it.path })
    }

    @Test fun removeKeepsTracksCoveredByAnotherRoot() = runBlocking {
        val tr = { p: String -> buildJsonObject { put("id", "local:" + p.hashCode()); put("path", p); put("title", "t"); put("artist", "a"); put("album", "b"); put("duration", 100); put("size", 1); put("mtime", 2) } }
        val logic = Logic(buildJsonObject {
            put("fresh", buildJsonArray { add(tr("/m/a.mp3")); add(tr("/m/rock/x.flac")) })
            put("subfolders", buildJsonArray { add(JsonPrimitive("/m/rock")) })
        })
        val l = lib(logic = logic)
        val (added, total) = l.seedFromIndex(listOf(LocalLibrary.IndexedFile("/m/a.mp3", "", "", "", 100000, 1, 2)), listOf("/m"), true)
        assertEquals(2 to 2, added to total)
        assertEquals(listOf("/m", "/m/rock"), l.read().folders.map { it.path })
        val after = l.removeFolder("/m/rock")
        assertEquals(2, after.tracks.size) // /m still covers both
        val after2 = l.removeFolder("/m")
        assertEquals(0, after2.tracks.size)
        assertEquals(0, after2.folders.size)
    }

    @Test fun seedWithNothingNewDoesNotWrite() = runBlocking {
        val store = Mem()
        val l = lib(store)
        val (added, total) = l.seedFromIndex(emptyList(), listOf("/nope"), true)
        assertEquals(0 to 0, added to total)
        assertEquals(0, store.writes)
    }

    @Test fun legacyStringFoldersAndRoundTrip() = runBlocking {
        val store = Mem("""{"folders":["/m/","/M",{"path":"/other","name":"","displayName":" X ","addedAt":5}],"scannedAt":7,"tracks":[{"id":"local:abc","path":"/m/a.mp3","title":"t","artist":"a","album":"b","duration":99,"size":3,"mtime":4,"unknownField":1}]}""")
        val l = lib(store)
        val d = l.read()
        assertEquals(listOf("/m", "/other"), d.folders.map { it.path }) // "/M" is the same folder (case-insensitive key)
        assertEquals("other", d.folders[1].name)
        assertEquals(" X ", d.folders[1].displayName)
        assertEquals(7L, d.scannedAt)
        assertNotNull(l.trackById("local:abc"))
        assertNull(l.trackById("local:zzz"))
        assertEquals(listOf("/m/a.mp3" to "abc"), l.artTargets())
    }

    @Test fun corruptStoreReadsAsEmpty() = runBlocking {
        assertEquals(0, lib(Mem("not json")).read().tracks.size)
        assertEquals(0, lib(Mem("""{"tracks":5}""")).read().tracks.size)
    }

    @Test fun attachArtRecordsCoversAndMisses() = runBlocking {
        val h1 = "0123456789abcdef"; val h2 = "fedcba9876543210"
        val store = Mem("""{"folders":[],"tracks":[
            {"id":"local:$h1","path":"/a","title":"t","artist":"a","album":"b"},
            {"id":"local:$h2","path":"/b","title":"t","artist":"a","album":"b"}]}""")
        val l = lib(store)
        assertEquals(2, l.attachArt(listOf("$h1.jpg", "bad.jpg", "$h1.gif"), listOf(h2, "xyz")))
        val t = l.read().tracks
        assertEquals("localart://$h1.jpg", t[0].art)
        assertEquals(true, t[1].noArt)
        assertEquals(emptyList<Pair<String, String>>(), l.artTargets())
        assertEquals(0, l.attachArt(emptyList(), emptyList()))
    }

    @Test fun statusesAndSetFolders() = runBlocking {
        val l = lib()
        l.addFolders(listOf("/m", "/other"))
        l.renameFolder("/other", "Named")
        val set = l.setFolders(listOf("/other", "/gone", "/other/"))
        assertEquals(listOf("/other"), set.folders.map { it.path })
        assertEquals("Named", set.folders[0].displayName) // entry reused
        assertTrue(l.folderStatuses().all { it.exists })
        assertFalse(l.folderStatuses().isEmpty())
    }
}
