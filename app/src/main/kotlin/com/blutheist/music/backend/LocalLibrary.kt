package com.blutheist.music.backend

import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.util.LogFailures
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/* Port of the store/folder half of electron/local-library.ts. The pure logic (ids, titles, non-music filter, path
 * normalisation, index seeding) lives in Rust (`native/src/local.rs`, golden-tested against the original TS);
 * this file is the state: folder entries, the persisted library, serialized mutations.
 * The tag-reading scan, covers and "opened files" are step 3e-4b. */

/** One song of the Local library (field names match the original store, so backups/sync stay compatible). */
@Serializable
data class LocalTrack(
    /** stable id — "local:" + hash of the lower-cased absolute path */
    val id: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String? = null,
    /** seconds, 0 = unknown */
    val duration: Int = 0,
    val size: Long = 0,
    val mtime: Long = 0,
    /** localart://<hash>.<jpg|png> for the extracted cover */
    val art: String? = null,
    /** the fast cover pass looked and found none: not asked again until the file changes */
    val noArt: Boolean? = null,
    /** the file's own codec (set by a scan; also marks an entry as read with these fields) */
    val codec: String? = null,
    /** ReplayGain track gain from the tags, dB */
    val gainDb: Double? = null,
)

/** lib/localTrack.ts `localToTrack` (the screens sort by [LocalTrack.mtime], read from the library itself). */
fun LocalTrack.toTrack(): Track = Track(id = id, title = title, artist = artist, album = album, duration = duration, thumb = art ?: "")

@Serializable
data class LocalFolderEntry(
    /** normalized absolute path — the reference only */
    val path: String,
    /** the folder's own name at import time */
    val name: String,
    /** Blutheist-only display name set by a rename; the disk folder is untouched */
    val displayName: String? = null,
    /** 0 for entries carried over from the pre-1.1 single-folder format */
    val addedAt: Long = 0,
)

@Serializable
data class UnplayableCount(val format: String, val count: Int)

@Serializable
data class LocalLibraryData(
    val folders: List<LocalFolderEntry> = emptyList(),
    val scannedAt: Long = 0,
    val tracks: List<LocalTrack> = emptyList(),
    /** files the last scan left out because their format can't play here, per format */
    val unplayable: List<UnplayableCount>? = null,
)

data class AddFoldersResult(val lib: LocalLibraryData, val added: List<LocalFolderEntry>, val skipped: List<String>)
data class FolderStatus(val path: String, val exists: Boolean)

/** Where the library JSON lives (the original `local-library` store). */
interface LibraryPersistence {
    suspend fun read(): String?
    suspend fun write(json: String)
}

data class FileStat(val size: Long, val mtimeMs: Long)

/** What a file's own tags say (the platform tag reader fills this). Any field may be missing. */
data class FileTags(
    val title: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val durationSec: Double? = null,
    /** lowercase codec name; "alac" is what the app must recognise */
    val codec: String? = null,
    val gainDb: Double? = null,
)

interface TagReader {
    /** null when the file can't be read (the file name then stands) */
    suspend fun read(path: String): FileTags?
}

data class FsEntry(val name: String, val isDirectory: Boolean, val isFile: Boolean)

/** Directory access, so the folder logic is testable without a device. */
interface FolderFs {
    fun isDirectory(path: String): Boolean
    /** null when the folder can't be listed */
    fun list(dir: String): List<FsEntry>?
    /** null when the file is gone */
    fun stat(path: String): FileStat?
}

/** The Rust-backed pure logic, injectable for tests. */
interface LocalLogic {
    fun normalize(path: String): String?
    fun isNonMusic(rel: String, fileName: String): Boolean
    /** id / title / artist a file's name alone gives */
    fun trackBase(path: String): Triple<String, String, String>
    /** raw `seed` output: {fresh:[LocalTrack], subfolders:[...]} */
    fun seed(input: JsonObject): JsonObject
}

object NativeLocalLogic : LocalLogic {
    private val json = Json { ignoreUnknownKeys = true }
    override fun normalize(path: String): String? = json.parseToJsonElement(NativeBridge.localOp(1, "", path)).let { if (it is JsonPrimitive && it.isString) it.content else null }
    override fun isNonMusic(rel: String, fileName: String): Boolean = NativeBridge.localOp(3, rel, fileName) == "true"
    override fun trackBase(path: String): Triple<String, String, String> =
        json.parseToJsonElement(NativeBridge.localOp(2, "", path)).jsonObject.let { Triple(it["id"]!!.jsonPrimitive.content, it["title"]!!.jsonPrimitive.content, it["artist"]!!.jsonPrimitive.content) }
    override fun seed(input: JsonObject): JsonObject = json.parseToJsonElement(NativeBridge.localOp(0, input.toString(), "")).jsonObject
}

@OptIn(ExperimentalSerializationApi::class)
class LocalLibrary(
    private val store: LibraryPersistence,
    private val fs: FolderFs,
    private val openedStore: LibraryPersistence = object : LibraryPersistence { var v: String? = null; override suspend fun read() = v; override suspend fun write(json: String) { v = json } },
    /** the cover already on disk for this file (hash, file mtime ms) when it is newer than the file, as a localart:// URL */
    private val freshArt: (hash: String, fileMtimeMs: Long) -> String? = { _, _ -> null },
    private val tags: TagReader = object : TagReader { override suspend fun read(path: String): FileTags? = null },
    /** Writes an opened file's cover to the art cache and returns its localart:// URL (`extractArt` in `readTrackFile`). */
    private val extractCover: suspend (path: String, hash: String) -> String? = { _, _ -> null },
    private val logic: LocalLogic = NativeLocalLogic,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + LogFailures),
    private val clock: () -> Long = System::currentTimeMillis,
    private val collator: Comparator<String> = Collator.getInstance(Locale.getDefault()).let { c -> Comparator { a, b -> c.compare(a, b) } },
) {
    companion object {
        const val MAX_FOLDERS = 200
        const val MAX_SEEDED = 30000
        const val MAX_WALK_DEPTH = 8
        const val MIN_DURATION_SEC = 30
        const val MAX_OPENED = 200
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
        fun folderKey(p: String) = p.lowercase()
        private fun baseName(p: String) = p.trimEnd('/').substringAfterLast('/')
    }

    private val mutex = Mutex()
    private var cache: LocalLibraryData? = null
    private var generation = 0

    /** The persisted library, folder entries normalised and de-duplicated (legacy bare-string folders accepted). */
    suspend fun read(): LocalLibraryData = cache ?: load().also { cache = it }

    private suspend fun load(): LocalLibraryData {
        val raw = try { store.read() } catch (_: Exception) { null } ?: return LocalLibraryData()
        val obj = try { json.parseToJsonElement(raw) as? JsonObject } catch (_: Exception) { null } ?: return LocalLibraryData()
        val tracksEl = obj["tracks"] as? JsonArray ?: return LocalLibraryData()
        val tracks = try { json.decodeFromJsonElement(ListSerializer(LocalTrack.serializer()), tracksEl) } catch (_: Exception) { return LocalLibraryData() }
        val byKey = LinkedHashMap<String, LocalFolderEntry>()
        for (f in (obj["folders"] as? JsonArray) ?: JsonArray(emptyList())) {
            val e = toFolderEntry(f) ?: continue
            byKey.putIfAbsent(folderKey(e.path), e)
        }
        val unplayable = (obj["unplayable"] as? JsonArray)?.let { a -> try { json.decodeFromJsonElement(ListSerializer(UnplayableCount.serializer()), a) } catch (_: Exception) { null } }
        return LocalLibraryData(byKey.values.toList(), (obj["scannedAt"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0, tracks, unplayable)
    }

    /** Accept both the current entry shape and the legacy bare-string folders. */
    private fun toFolderEntry(raw: JsonElement): LocalFolderEntry? {
        if (raw is JsonPrimitive && raw.isString) {
            val norm = logic.normalize(raw.content) ?: return null
            return LocalFolderEntry(norm, baseName(norm).ifEmpty { norm }, null, 0)
        }
        if (raw is JsonObject) {
            val norm = logic.normalize((raw["path"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "") ?: return null
            val name = (raw["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { JsText.trim(it).isNotEmpty() } ?: baseName(norm).ifEmpty { norm }
            val addedAt = (raw["addedAt"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.toLong() ?: 0
            val display = (raw["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { JsText.trim(it).isNotEmpty() }
            return LocalFolderEntry(norm, name, display, addedAt)
        }
        return null
    }

    /** Serialize the whole read-modify-save so mutations land in call order and never overwrite a newer snapshot. */
    private suspend fun <T> mutate(gen: Int = generation, work: suspend () -> T): T {
        return mutex.withLock {
            checkGeneration(gen)
            work()
        }
    }

    private fun checkGeneration(gen: Int) { if (gen != generation) throw IllegalStateException("Local library operation cancelled by reset") }

    private suspend fun save(lib: LocalLibraryData) {
        store.write(json.encodeToString(LocalLibraryData.serializer(), lib))
        cache = lib
    }

    /** Cancel queued mutations' effect and drop the cache (call before the app data wipe). */
    fun reset() { generation += 1; cache = null; openedCache = null }

    private fun newFolderEntry(norm: String) = LocalFolderEntry(norm, baseName(norm).ifEmpty { norm }, null, clock())

    // ---- folders ----

    /** Whether any music file sits anywhere under [dir] (depth-limited like the scan). [rel] is [dir]'s path under the import root. */
    private fun containsAudio(dir: String, rel: String, depth: Int): Boolean {
        if (depth > MAX_WALK_DEPTH) return false
        val entries = fs.list(dir) ?: return false
        for (e in entries) {
            if (e.name.startsWith(".")) continue
            val abs = "${dir.trimEnd('/')}/${e.name}"
            val r = if (rel.isEmpty()) e.name else "$rel/${e.name}"
            if (e.isDirectory) {
                if (containsAudio(abs, r, depth + 1)) return true
            } else if (e.isFile && AudioTypes.isPlayable(e.name)) {
                // a folder of recordings/voice notes is not a music collection: mirror the scan's path filter
                if (!logic.isNonMusic(r, e.name)) return true
            }
        }
        return false
    }

    /** Immediate subfolders of [root] that contain music anywhere inside. */
    private fun musicSubfolders(root: String): List<String> {
        val entries = fs.list(root) ?: return emptyList()
        val out = ArrayList<String>()
        for (e in entries) {
            if (e.name.startsWith(".") || !e.isDirectory) continue
            val abs = "${root.trimEnd('/')}/${e.name}"
            if (containsAudio(abs, "", 0)) out.add(abs)
        }
        return out.sortedWith(collator)
    }

    /**
     * Import folders. A picked parent expands into itself plus its immediate music-bearing subfolders; selecting the
     * same folder twice is a no-op; a parent and its child may both be imported (the scan de-duplicates the files).
     */
    suspend fun addFolders(paths: List<String>): AddFoldersResult = mutate {
        val folders = read().folders.toMutableList()
        val existing = folders.map { folderKey(it.path) }.toMutableSet()
        val added = ArrayList<LocalFolderEntry>()
        val skipped = ArrayList<String>()
        fun store(norm: String) {
            val key = folderKey(norm)
            if (key in existing || folders.size >= MAX_FOLDERS) { skipped.add(norm); return }
            val entry = newFolderEntry(norm)
            folders.add(entry); existing.add(key); added.add(entry)
        }
        for (raw in paths.take(MAX_FOLDERS)) {
            val norm = logic.normalize(raw)
            if (norm == null || !fs.isDirectory(norm)) { if (norm != null) skipped.add(norm); continue }
            val before = added.size
            store(norm)
            if (added.size > before || folderKey(norm) in existing) {
                for (sub in musicSubfolders(norm)) store(sub)
            }
        }
        val lib = read().copy(folders = folders)
        if (added.isNotEmpty()) save(lib)
        AddFoldersResult(lib, added, skipped)
    }

    /** Blutheist-only display name for an imported folder; blank clears it. Never touches the filesystem. */
    suspend fun renameFolder(path: String, displayName: String?): LocalLibraryData = mutate {
        val lib = read()
        val norm = logic.normalize(path)
        val idx = if (norm == null) -1 else lib.folders.indexOfFirst { folderKey(it.path) == folderKey(norm) }
        if (idx < 0) return@mutate lib
        val name = JsText.trim(displayName ?: "").take(80)
        val folders = lib.folders.toMutableList()
        folders[idx] = folders[idx].copy(displayName = name.ifEmpty { null })
        lib.copy(folders = folders).also { save(it) }
    }

    /** Drop a folder: the entry goes and its tracks with it, unless another remaining root still covers them. */
    suspend fun removeFolder(path: String): LocalLibraryData = mutate {
        val lib = read()
        val norm = logic.normalize(path) ?: return@mutate lib
        val key = folderKey(norm)
        if (lib.folders.none { folderKey(it.path) == key }) return@mutate lib
        val folders = lib.folders.filter { folderKey(it.path) != key }
        val tracks = lib.tracks.filter { t -> folders.any { f -> LocalPaths.isUnderPath(t.path, f.path) } }
        lib.copy(folders = folders, tracks = tracks).also { save(it) }
    }

    /** Whether each imported folder's directory exists — moved/unmounted roots are marked, not crashed on. */
    suspend fun folderStatuses(): List<FolderStatus> = read().folders.map { FolderStatus(it.path, fs.isDirectory(it.path)) }

    /** Legacy replace-all shape. Entries are reused so a re-set never wipes display names. */
    suspend fun setFolders(paths: List<String>): LocalLibraryData = mutate {
        val lib = read()
        val byKey = lib.folders.associateBy { folderKey(it.path) }
        val next = ArrayList<LocalFolderEntry>()
        for (f in paths) {
            val norm = logic.normalize(f)
            if (norm == null || !fs.isDirectory(norm)) continue
            val key = folderKey(norm)
            if (next.any { folderKey(it.path) == key }) continue
            next.add(byKey[key] ?: newFolderEntry(norm))
        }
        val tracks = lib.tracks.filter { t -> next.any { LocalPaths.isUnderPath(t.path, it.path) } }
        lib.copy(folders = next, tracks = tracks).also { save(it) }
    }

    // ---- seeding from the media index ----

    /** One song as Android's media index lists it. */
    data class IndexedFile(val path: String, val title: String?, val artist: String?, val album: String?, val durationMs: Long, val size: Long, val modifiedSec: Long)

    /**
     * The library from Android's media index with no file opened: every song the index knows appears at once with the
     * title/artist/album/length it holds. A song already in the library is left exactly as it is; a song of this seed
     * has no `codec` yet, which is how the scan knows to read it properly. Returns (added, total).
     */
    suspend fun seedFromIndex(files: List<IndexedFile>, rawRoots: List<String>, filterNonMusic: Boolean): Pair<Int, Int> = mutate {
        val lib = read()
        val have = lib.tracks.map { it.path }
        val knownFolders = lib.folders.map { folderKey(it.path) }.toMutableSet()
        val roots = ArrayList<String>()
        for (raw in rawRoots.take(MAX_FOLDERS)) {
            val norm = logic.normalize(raw)
            if (norm != null && fs.isDirectory(norm) && norm !in roots) roots.add(norm)
        }
        val rows = buildJsonArray {
            for (f in files.take(MAX_SEEDED)) add(buildJsonArray {
                add(JsonPrimitive(f.path)); add(JsonPrimitive(f.title ?: "")); add(JsonPrimitive(f.artist ?: "")); add(JsonPrimitive(f.album ?: ""))
                add(JsonPrimitive(f.durationMs)); add(JsonPrimitive(f.size)); add(JsonPrimitive(f.modifiedSec))
            })
        }
        val out = logic.seed(buildJsonObject {
            put("files", rows)
            put("roots", buildJsonArray { roots.forEach { add(JsonPrimitive(it)) } })
            put("have", buildJsonArray { have.forEach { add(JsonPrimitive(it)) } })
            put("filterNonMusic", filterNonMusic)
        })
        val fresh = json.decodeFromJsonElement(ListSerializer(LocalTrack.serializer()), out["fresh"]!!.jsonArray)
        val subfolders = out["subfolders"]!!.jsonArray.map { it.jsonPrimitive.content }.sortedWith(collator)
        val folders = lib.folders.toMutableList()
        var foldersAdded = 0
        for (dir in roots + subfolders) {
            val key = folderKey(dir)
            if (key in knownFolders || folders.size >= MAX_FOLDERS) continue
            knownFolders.add(key)
            folders.add(newFolderEntry(dir))
            foldersAdded++
        }
        if (fresh.isEmpty() && foldersAdded == 0) return@mutate 0 to lib.tracks.size
        val tracks = lib.tracks + fresh
        save(LocalLibraryData(folders, lib.scannedAt, tracks, lib.unplayable ?: emptyList()))
        fresh.size to tracks.size
    }

    // ---- scan ----

    private class ScanRun(val filterNonMusic: Boolean, val done: Deferred<LocalLibraryData>)
    private val scanLock = Any()
    private var scanRunning: ScanRun? = null

    /**
     * One scan at a time. A request that arrives while a scan runs joins it; one with different settings waits for it
     * and then runs once more. The scan itself lives in [scope], so a caller going away doesn't kill it.
     */
    suspend fun scan(filterNonMusic: Boolean, onProgress: ((done: Int, total: Int) -> Unit)? = null): LocalLibraryData {
        while (true) {
            var mine: ScanRun? = null
            var cur: ScanRun? = null
            synchronized(scanLock) {
                cur = scanRunning
                if (cur == null) {
                    mine = ScanRun(filterNonMusic, scope.async(start = CoroutineStart.LAZY) { scanNow(filterNonMusic, onProgress) })
                    scanRunning = mine
                }
            }
            val m = mine
            if (m != null) {
                m.done.start()
                try { return m.done.await() } finally { synchronized(scanLock) { if (scanRunning === m) scanRunning = null } }
            }
            val c = cur!!
            if (c.filterNonMusic == filterNonMusic) return c.done.await()
            try { c.done.await() } catch (_: Throwable) { currentCoroutineContext().ensureActive() }
        }
    }

    private class Found(val abs: String, val rel: String)

    private suspend fun scanNow(filterNonMusic: Boolean, onProgress: ((Int, Int) -> Unit)?): LocalLibraryData {
        val gen = generation
        val existing = read()
        val folders = existing.folders
        val files = ArrayList<Found>()
        val seen = HashSet<String>()
        /** Folders that could not be listed (permission, a card being remounted): their old songs are kept. */
        val failedDirs = ArrayList<String>()

        fun walk(dir: String, rel: String, depth: Int) {
            if (depth > MAX_WALK_DEPTH) return
            val entries = fs.list(dir)
            if (entries == null) { failedDirs.add(dir); return }
            for (e in entries) {
                if (e.name.startsWith(".")) continue
                val abs = "${dir.trimEnd('/')}/${e.name}"
                val r = if (rel.isEmpty()) e.name else "$rel/${e.name}"
                if (e.isDirectory) walk(abs, r, depth + 1)
                else if (e.isFile && AudioTypes.isKnown(e.name)) {
                    // one physical file reachable through two imported roots is indexed once
                    if (seen.add(abs.lowercase())) files.add(Found(abs, r))
                }
            }
        }
        suspend fun listFolders() {
            for (folder in folders) {
                withContext(Dispatchers.IO) { try { walk(folder.path, "", 0) } catch (_: Exception) { failedDirs.add(folder.path) } }
                checkGeneration(gen)
            }
        }
        listFolders()
        // Nothing at all although folders are imported: storage still waking up lists as empty rather than failing.
        // Look again a couple of times before believing it, so a first visit never shows an empty phone.
        var again = 1
        while (again <= 2 && folders.isNotEmpty() && files.isEmpty()) {
            delay(900L * again)
            checkGeneration(gen)
            failedDirs.clear(); seen.clear()
            listFolders()
            again++
        }

        val prevByPath = existing.tracks.associateBy { it.path }
        val unplayable = LinkedHashMap<String, Int>()
        val leaveOut = { format: String -> synchronized(unplayable) { unplayable[format] = (unplayable[format] ?: 0) + 1 }; Unit }
        // Results sit at their file's place, so the list keeps the folder order however the parsing interleaves.
        val results = arrayOfNulls<LocalTrack>(files.size)
        val visited = ConcurrentHashMap.newKeySet<String>()

        suspend fun readOne(f: Found): LocalTrack? {
            val prev = prevByPath[f.abs]
            val stat = withContext(Dispatchers.IO) { fs.stat(f.abs) } ?: return null
            // Unchanged since the last scan — carry the previous record forward, unless it predates the format fields.
            if (prev != null && prev.mtime == stat.mtimeMs && prev.codec != null) {
                val format = AudioTypes.unplayableFormat(prev.path, prev.codec)
                if (format != null) { leaveOut(format); return null }
                return prev
            }
            // WMA and AIFF show by their extension; ALAC needs its tags read (it shares .m4a with AAC).
            AudioTypes.unplayableFormat(f.abs)?.let { leaveOut(it); return null }
            val track = readTrackFile(f.abs, stat, { checkGeneration(gen) }, prev?.duration ?: 0)
            AudioTypes.unplayableFormat(f.abs, track.codec)?.let { leaveOut(it); return null }
            // sub-30s clips are ineligible, and a track whose duration couldn't be read at all is excluded
            if (track.duration < MIN_DURATION_SEC) return null
            if (filterNonMusic && logic.isNonMusic(f.rel.replace('\\', '/'), f.abs.substringAfterLast('/'))) return null
            return track
        }

        // The library is saved while the scan runs (first songs after ~2.5 s, then every ~6 s), so a big collection shows
        // up as it is read and a scan cut short is picked up again by the next one, which reuses what was read.
        var lastPartial = clock()
        val partialBusy = AtomicBoolean(false)
        var savedOnce = false
        val partialJobs = ArrayList<Job>()
        suspend fun savePartial() {
            if (partialBusy.get() || clock() - lastPartial < (if (savedOnce) 6000 else 2500)) return
            if (!partialBusy.compareAndSet(false, true)) return
            lastPartial = clock()
            try {
                val mine = synchronized(results) { results.filterNotNull() }
                val rest = existing.tracks.filter { it.path !in visited }
                val snapshot = mine + rest
                if (snapshot.isEmpty()) return
                savedOnce = true
                mutate(gen) {
                    save(LocalLibraryData(read().folders, existing.scannedAt, withLiveArt(snapshot), existing.unplayable ?: emptyList()))
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
                // the final save below is the one that counts
            } finally {
                partialBusy.set(false)
            }
        }

        val next = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        coroutineScope {
            repeat(minOf(3, files.size)) {
                launch(Dispatchers.Default) {
                    while (true) {
                        val i = next.getAndIncrement()
                        if (i >= files.size) return@launch
                        checkGeneration(gen)
                        val f = files[i]
                        val t = readOne(f)
                        synchronized(results) { results[i] = t }
                        visited.add(f.abs)
                        val n = doneCount.incrementAndGet()
                        if (onProgress != null && n % 10 == 0) onProgress(n, files.size)
                        if (n % 25 == 0) yield()
                        synchronized(partialJobs) { partialJobs.add(scope.launch { savePartial() }) }
                    }
                }
            }
        }
        // a partial save that is still in flight must land before the final one, never after it
        synchronized(partialJobs) { partialJobs.toList() }.joinAll()

        val tracks = ArrayList<LocalTrack>(results.filterNotNull())
        checkGeneration(gen)
        // A folder that could not be listed this time is not an empty folder: its songs from the last scan stay.
        if (failedDirs.isNotEmpty()) {
            val have = tracks.map { it.path }.toHashSet()
            for (prev in existing.tracks) {
                if (prev.path in have) continue
                if (failedDirs.any { d -> prev.path == d || prev.path.startsWith(if (d.endsWith("/")) d else "$d/") }) { tracks.add(prev); have.add(prev.path) }
            }
        }
        // Nothing found although songs were found before: the listing failed (no permission yet, storage not ready), not
        // the music. A library is never emptied by a scan that could not see the storage.
        var listingFailed = false
        if (files.isEmpty() && existing.tracks.isNotEmpty() && tracks.isEmpty()) {
            tracks.addAll(existing.tracks)
            listingFailed = true
        }
        val lib = LocalLibraryData(
            folders,
            // a scan that saw nothing does not count as done: the next visit scans again at once
            if (listingFailed) existing.scannedAt else clock(),
            tracks,
            unplayable.map { UnplayableCount(it.key, it.value) },
        )
        // The scan is long-lived; a rename/add/remove that ran meanwhile must survive: the folder list is re-read at
        // commit time — the scan contributes its tracks, never a stale folder snapshot.
        mutate(gen) { save(lib.copy(tracks = withLiveArt(lib.tracks), folders = read().folders)) }
        checkGeneration(gen)
        onProgress?.invoke(files.size, files.size)
        return lib
    }

    /** Covers recorded by the fast cover pass while the scan ran are carried over rather than lost. */
    private suspend fun withLiveArt(tracks: List<LocalTrack>): List<LocalTrack> {
        val live = HashMap<String, LocalTrack>()
        for (t in read().tracks) if (t.art != null || t.noArt == true) live[t.path] = t
        if (live.isEmpty()) return tracks
        return tracks.map { t ->
            if (t.art != null) t
            else {
                val l = live[t.path]
                when {
                    l == null -> t
                    l.art != null -> t.copy(art = l.art)
                    kotlin.math.abs(l.mtime - t.mtime) < 2000 -> t.copy(noArt = true)
                    else -> t
                }
            }
        }
    }

    /** One file's track record: its tags and format when they read, else what its file name says. */
    internal suspend fun readTrackFile(abs: String, stat: FileStat, stillCurrent: () -> Unit, hintDuration: Int): LocalTrack {
        val (id, nameTitle, nameArtist) = logic.trackBase(abs)
        val track = LocalTrack(
            id = id, path = abs, title = nameTitle, artist = nameArtist, album = "Unknown album",
            // the length the media index gave, kept when the tags cannot say
            duration = if (hintDuration > 0) hintDuration else 0,
            size = stat.size, mtime = stat.mtimeMs,
        )
        // A cover already on disk that is newer than the file (the fast cover pass wrote a thumbnail) is kept.
        val keptArt = freshArt(id.removePrefix("local:"), stat.mtimeMs)
        val t = try { withContext(Dispatchers.IO) { tags.read(abs) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        stillCurrent()
        if (t == null) return track // untagged or unreadable — the file name stands
        // Tag text is untrusted (crafted frames can be multi-MB): bound every string that lands in the store.
        fun bounded(v: String?): String? = v?.take(200)
        fun trimmed(v: String?): String? = bounded(v?.let { JsText.trim(it) })
        val dur = t.durationSec?.takeIf { it.isFinite() }?.let { Math.floor(it + 0.5).toInt() } ?: 0
        return track.copy(
            title = trimmed(t.title)?.ifEmpty { null } ?: track.title,
            artist = trimmed(t.artist)?.ifEmpty { null } ?: trimmed(t.albumArtist)?.ifEmpty { null } ?: track.artist,
            album = trimmed(t.album)?.ifEmpty { null } ?: track.album,
            genre = bounded(t.genre),
            duration = if (dur != 0) dur else track.duration,
            codec = bounded(t.codec)?.lowercase(),
            gainDb = t.gainDb?.takeIf { it.isFinite() },
            art = keptArt,
        )
    }

    // ---- lookups / art bookkeeping ----

    /** A library song or a file opened with Blutheist (`localTrackById`). */
    suspend fun trackById(id: String): LocalTrack? = read().tracks.firstOrNull { it.id == id } ?: openedFiles().firstOrNull { it.id == id }

    // ---- files opened with Blutheist ("Open with", a share) ----
    // They live apart from the imported folders, so a rescan never drops them and the 30-second minimum doesn't apply;
    // the list holds only files the user handed over, which is what makes them playable by id.

    private var openedCache: List<LocalTrack>? = null

    suspend fun openedFiles(): List<LocalTrack> = openedCache ?: loadOpened().also { openedCache = it }

    private suspend fun loadOpened(): List<LocalTrack> {
        val raw = try { openedStore.read() } catch (_: Exception) { null } ?: return emptyList()
        val arr = try { json.parseToJsonElement(raw) as? JsonArray } catch (_: Exception) { null } ?: return emptyList()
        return arr.mapNotNull { el -> try { json.decodeFromJsonElement(LocalTrack.serializer(), el) } catch (_: Exception) { null } }
    }

    private suspend fun saveOpened(list: List<LocalTrack>) {
        openedStore.write(json.encodeToString(ListSerializer(LocalTrack.serializer()), list))
        openedCache = list
    }

    data class OpenResult(val tracks: List<LocalTrack>, val unplayable: List<String>)

    /** Read these files and add them to the opened list. Folders, other files and what can't play are skipped;
     *  `unplayable` names the formats of audio files left out ("WMA", "ALAC"). */
    suspend fun openFiles(paths: List<String>): OpenResult {
        val tracks = ArrayList<LocalTrack>()
        val unplayable = ArrayList<String>()
        for (abs in paths) {
            val stat = withContext(Dispatchers.IO) { fs.stat(abs) } ?: continue
            if (!AudioTypes.isKnown(abs)) continue
            val byExtension = AudioTypes.unplayableFormat(abs)
            if (byExtension != null) { unplayable.add(byExtension); continue }
            val track = readTrackFile(abs, stat, { }, 0)
            val byCodec = AudioTypes.unplayableFormat(abs, track.codec)
            if (byCodec != null) unplayable.add(byCodec)
            else if (tracks.none { it.id == track.id }) {
                // Scanned songs get covers from the art pass; an opened file is not one of its targets.
                val art = track.art ?: try { extractCover(abs, track.id.removePrefix("local:")) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                tracks.add(track.copy(art = art))
            }
        }
        if (tracks.isNotEmpty()) {
            mutate {
                val ids = tracks.map { it.id }.toSet()
                saveOpened((tracks + openedFiles().filter { it.id !in ids }).take(MAX_OPENED))
            }
        }
        return OpenResult(tracks, unplayable)
    }

    /** Take a file off the opened list (the file itself stays where it is). */
    suspend fun forgetOpenedFile(id: String): List<LocalTrack> = mutate {
        saveOpened(openedFiles().filter { it.id != id })
        openedFiles()
    }

    /** The song's file path when it is a known track and its file is still reachable. */
    suspend fun localStreamPath(id: String): String? = trackById(id)?.path?.takeIf { fs.stat(it) != null }

    /** A file deleted from the phone leaves the list at once. */
    suspend fun removeTrack(path: String): LocalLibraryData = mutate {
        val lib = read()
        save(lib.copy(tracks = lib.tracks.filter { it.path != path }))
        read()
    }

    /** Songs that still lack a cover, as (path, name) pairs for the fast cover pass; songs already tried are skipped. */
    suspend fun artTargets(): List<Pair<String, String>> =
        read().tracks.filter { it.art == null && it.noArt != true }.map { it.path to it.id.removePrefix("local:") }

    /** Records the covers the fast pass wrote (by file name) and the songs it found none for. Returns how many rows changed. */
    suspend fun attachArt(names: List<String>, missedHashes: List<String>): Int {
        val nameRe = Regex("([a-f0-9]{16})\\.(jpg|png)")
        val hashRe = Regex("[a-f0-9]{16}")
        val arts = HashMap<String, String>()
        for (n in names.take(5000)) nameRe.matchEntire(n)?.let { arts[it.groupValues[1]] = "localart://${it.groupValues[1]}.${it.groupValues[2]}" }
        val missed = missedHashes.take(5000).filter { hashRe.matches(it) }.toSet()
        if (arts.isEmpty() && missed.isEmpty()) return 0
        return mutate {
            val lib = read()
            var changed = 0
            val tracks = lib.tracks.map { t ->
                val h = t.id.removePrefix("local:")
                val art = arts[h]
                when {
                    art != null && t.art != art -> { changed++; t.copy(art = art, noArt = null) }
                    t.art == null && h in missed && t.noArt != true -> { changed++; t.copy(noArt = true) }
                    else -> t
                }
            }
            if (changed > 0) save(lib.copy(tracks = tracks))
            changed
        }
    }
}
