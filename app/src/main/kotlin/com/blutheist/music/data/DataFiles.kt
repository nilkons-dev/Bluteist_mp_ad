package com.blutheist.music.data

import com.blutheist.music.util.LogFailures
import com.blutheist.music.util.runQuietly
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * `<filesDir>/data/<name>.json` — electron/persist.ts: one JSON document per store, written atomically (temp file + rename,
 * copy and in-place fallbacks), writes to one file serialised, a reset that refuses new writes while it drains the old ones.
 * File names and the `{ state, version }` envelope are the original's, so backups and the cloud payload stay compatible.
 */
class DataFiles(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val syncVersions = ConcurrentHashMap<String, Int>()
    @Volatile private var resetting = false
    @Volatile private var generation = 0
    private var lastSweep = 0L

    private fun safeName(name: String): String = name.replace(Regex("[^a-zA-Z0-9_-]"), "").ifEmpty { "store" }
    private fun fileOf(name: String): File { dir.mkdirs(); sweepTmp(); return File(dir, "${safeName(name)}.json") }
    private fun lockOf(f: File) = locks.getOrPut(f.path) { Mutex() }

    private fun sweepTmp() {
        val now = clock()
        if (now - lastSweep < 5 * 60 * 1000) return
        lastSweep = now
        dir.listFiles()?.forEach { if (it.name.endsWith(".tmp") && now - it.lastModified() > 60_000) runQuietly { it.delete() } }
    }

    /** The stored document, or null when absent or unreadable. */
    fun read(name: String): JsonElement? = try {
        val f = fileOf(name)
        if (f.exists()) Json.parseToJsonElement(f.readText(Charsets.UTF_8)) else null
    } catch (_: Exception) { null }

    private fun commit(file: File, json: String) {
        val tmp = File(file.parentFile, "${file.name}.${clock()}.${(Math.random() * 1e9).toLong().toString(36)}.tmp")
        try {
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                try { tmp.copyTo(file, overwrite = true) } catch (_: Exception) { file.writeText(json, Charsets.UTF_8) }
            }
        } finally { runQuietly { tmp.delete() } }
    }

    /** Atomic async write; a `null` document deletes the file. Throws while a reset is in progress. */
    suspend fun write(name: String, data: JsonElement?) {
        if (resetting) throw IllegalStateException("App data reset in progress")
        val file = fileOf(name)
        val json = data?.toString()
        val gen = generation
        val sv = syncVersions[file.path] ?: 0
        lockOf(file).withLock {
            // A newer synchronous write or a reset has overtaken this snapshot: it must not overwrite them.
            if (resetting || gen != generation || sv != (syncVersions[file.path] ?: 0)) return
            if (json == null) { runQuietly { file.delete() }; return }
            commit(file, json)
        }
    }

    /** Synchronous twin for shutdown paths; invalidates older queued snapshots of the same file. */
    fun writeSync(name: String, data: JsonElement) {
        if (resetting) throw IllegalStateException("App data reset in progress")
        val file = fileOf(name)
        syncVersions.merge(file.path, 1, Int::plus)
        commit(file, data.toString())
    }

    /**
     * Erase every app-data store. Downloaded audio is the user's own and never touched. The caller stops the producers of
     * writes first; this waits for accepted writes, deletes, then accepts writes again (post-reset defaults).
     */
    suspend fun resetAll(extraDirs: List<File> = emptyList()) {
        resetting = true
        generation++
        try {
            locks.values.toList().forEach { it.withLock { } } // drain
            val names = RESET_NAMES.toMutableSet()
            dir.listFiles()?.forEach { f -> if (f.name.startsWith("owner-") && f.name.endsWith(".json")) names.add(f.name.removeSuffix(".json")) }
            for (n in names) {
                val f = File(dir, "$n.json")
                if (f.exists() && !f.delete()) throw java.io.IOException("Couldn't delete ${f.name}")
            }
            File(dir, "stats").deleteRecursively()
            File(dir, "backups").deleteRecursively()
            extraDirs.forEach { it.deleteRecursively() }
        } finally {
            generation++
            resetting = false
        }
    }

    companion object {
        val RESET_NAMES = setOf(
            "player", "library", "settings", "recent-searches", "listening-signals", "listening-history", "artist-meta-cache",
            "account", "profile", "auth", "sync-meta", "approved-dirs", "local-library", "opened-files", "spotify", "track-matches", "ytmusic", "ytmusic-ui-cache", "account-covers", "hidden-account-lists",
            "room-stash", "data-owner", "may-like-sp-artists", "lyrics-nudges", "recent-items", "listen-journal", "home-engagement",
        )
    }
}

/**
 * Write-coalescing for high-frequency stores (src/lib/persist.ts `coalescedStorage`): an unchanged value is dropped; a store is
 * written at most every 2 s, every 10 s when only the player's `position` moved; a change after an idle stretch lands at once.
 * [flushAll] runs when the app stops. A kill loses at most the last 2 s of changes and 10 s of playing position.
 */
class CoalescedWriter(
    private val files: DataFiles,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + LogFailures),
    private val clock: () -> Long = System::currentTimeMillis,
    private val writeMs: Long = 2_000,
    private val positionMs: Long = 10_000,
) {
    private class Timer(val at: Long, val job: Job)

    private val lock = Any()
    private val pending = HashMap<String, () -> JsonElement>()
    private val timers = HashMap<String, Timer>()
    private val lastWrite = HashMap<String, Long>()
    private val written = HashMap<String, JsonElement>()

    /** Same document, ignoring the top-level `except` field of its `state`. */
    private fun same(a: JsonElement, b: JsonElement, except: String?): Boolean {
        if (a == b) return true
        if (except == null) return false
        val sa = ((a as? kotlinx.serialization.json.JsonObject)?.get("state") as? kotlinx.serialization.json.JsonObject) ?: return false
        val sb = ((b as? kotlinx.serialization.json.JsonObject)?.get("state") as? kotlinx.serialization.json.JsonObject) ?: return false
        if (a["version"] != b["version"]) return false
        return (sa.keys + sb.keys).all { it == except || sa[it] == sb[it] }
    }

    /** What the file held at boot counts as just written: hydrating is no change. */
    fun seed(name: String, value: JsonElement?) {
        if (value == null) return
        synchronized(lock) { written[name] = value; lastWrite[name] = clock() }
    }

    fun set(name: String, value: JsonElement, slowKey: String? = null) {
        val flushNow: JsonElement?
        synchronized(lock) {
            val prev = written[name]
            val latest = pending[name]?.invoke() ?: prev
            if (latest != null && same(value, latest, null)) return
            pending[name] = { value }
            val slow = prev != null && slowKey != null && same(value, prev, slowKey)
            val now = clock()
            val due = (lastWrite[name] ?: 0L) + (if (slow) positionMs else writeMs)
            if (due <= now) { flushNow = takeLocked(name) }
            else {
                flushNow = null
                val t = timers[name]
                if (t == null || t.at > due) {
                    t?.job?.cancel()
                    timers[name] = Timer(due, scope.launch { delay(due - now); flush(name) })
                }
            }
        }
        if (flushNow != null) scope.launch { runQuietly { files.write(name, flushNow); StoreWrites.note(name) } }
    }

    private fun takeLocked(name: String): JsonElement? {
        timers.remove(name)?.job?.cancel()
        val build = pending.remove(name) ?: return null
        val v = build() // lazily built: a burst of changes serialises once, at write time
        lastWrite[name] = clock()
        written[name] = v
        return v
    }

    /**
     * Like [set] for a store that changes many times a second (download progress): nothing is serialised per change, [build]
     * runs only when the write falls due. A later [touch] replaces the pending builder.
     */
    fun touch(name: String, build: () -> JsonElement) {
        val flushNow: JsonElement?
        synchronized(lock) {
            pending[name] = build
            val now = clock()
            val due = (lastWrite[name] ?: 0L) + writeMs
            if (due <= now) { flushNow = takeLocked(name) }
            else {
                flushNow = null
                val t = timers[name]
                if (t == null || t.at > due) {
                    t?.job?.cancel()
                    timers[name] = Timer(due, scope.launch { delay(due - now); flush(name) })
                }
            }
        }
        if (flushNow != null) scope.launch { runQuietly { files.write(name, flushNow); StoreWrites.note(name) } }
    }

    private suspend fun flush(name: String) {
        val v = synchronized(lock) { takeLocked(name) } ?: return
        runQuietly { files.write(name, v); StoreWrites.note(name) }
    }

    /** Drops every accepted-but-unwritten change (a data reset: stale in-memory state must not be written back over the clean slate). */
    fun discardAll() = synchronized(lock) {
        timers.values.forEach { it.job.cancel() }
        timers.clear(); pending.clear(); written.clear(); lastWrite.clear()
    }

    /** Synchronous, for onStop / process shutdown: everything accepted is on disk when this returns. */
    fun flushAll() {
        val all = synchronized(lock) { pending.keys.toList().mapNotNull { n -> takeLocked(n)?.let { n to it } } }
        for ((n, v) in all) runQuietly { files.writeSync(n, v); StoreWrites.note(n) }
    }

    /** A removal must not be resurrected by a pending write. */
    suspend fun remove(name: String) {
        synchronized(lock) { pending.remove(name); written.remove(name); timers.remove(name)?.job?.cancel() }
        files.write(name, null)
    }
}

/**
 * Tells the sync engine that the app itself changed a store (the original's `data:write` → `sync.noteLocalWrite`). Writes made by
 * sync, backup restore or the owner switch do not pass through here, so they never count as local edits.
 */
object StoreWrites {
    @Volatile var listener: ((String) -> Unit)? = null
    fun note(name: String) { try { listener?.invoke(name) } catch (_: Throwable) { } }
}
