package com.blutheist.music.backend

import com.blutheist.music.util.runQuietly
import android.util.Log
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DataTransition
import com.blutheist.music.data.Stats
import com.blutheist.music.recs.Recs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** The `user_data` table, as Sync needs it (the Supabase client implements this over PostgREST). */
interface CloudRows {
    /** `select store_name,payload[,updated_at] from user_data where user_id = …`; throws when the server didn't answer. */
    suspend fun select(userId: String, withDates: Boolean): JsonElement
    /** `upsert … on conflict (user_id, store_name)`; throws with the server's message on failure. */
    suspend fun upsert(userId: String, storeName: String, payload: JsonElement, updatedAtIso: String)
}

enum class SyncState { Idle, Syncing, Pending, Error }

data class SyncStatus(
    val mode: String?,
    val lastSyncAt: Long?,
    val restoreSeq: Int,
    val restoredStores: List<String>,
    val state: SyncState,
    val lastError: String?,
    val pending: Int,
)

data class SyncResult(val pushed: List<String>, val pulled: List<String>, val merged: List<String>)

/**
 * Cloud backup (electron/sync.ts) — replicates the synced stores to the account's cloud space. The local copy is always the
 * working source of truth: writes push out (debounced), sign-in merges/pulls in. A failed cloud request is never read as "empty
 * account"; local data is kept, the failure is surfaced in [status], and pushes retry. Any pull that overwrites local data first
 * writes a backup of the losing version, so sync can never silently destroy data. Device-owned data (download registry,
 * machine paths, songs from this phone) is stripped before upload and put back on pull. The merge rules, validation and
 * strip/put-back transforms are Rust (native/src/cloud.rs, golden-tested against the original); this class is the flow.
 *
 * Account switching: sync-meta records the last account that synced here. Signing in as a DIFFERENT account wipes the local
 * account-owned stores first (they're safe in the previous account's cloud space).
 */
class Sync(
    private val files: DataFiles,
    private val transition: DataTransition,
    private val stats: Stats,
    private val scope: CoroutineScope,
    /** `<filesDir>/data/backups` */
    private val backupsDir: File,
    private val cloud: () -> CloudRows?,
    /** A LIVE verified session's user id (supabase.authenticatedUserId); never the stale profile fallback. */
    private val authenticatedUserId: () -> String?,
    /** `sessionInfo().mode` ("account" / "guest" / null). */
    private val sessionMode: () -> String?,
    /** `sessionInfo().userId` (may fall back to the stored profile): only decides whether a flush should try to sync. */
    private val sessionUserId: () -> String? = authenticatedUserId,
    /** Makes pending in-memory store changes reach disk before sync reads the files (CoalescedWriter.flushAll). */
    private val beforeRead: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val pushDebounceMs: Long = PUSH_DEBOUNCE_MS,
    private val retryMs: Long = RETRY_MS,
) {
    companion object {
        const val PUSH_DEBOUNCE_MS = 10_000L
        const val RETRY_MS = 30_000L
        val SYNCED_STORES = DataTransition.DEFAULT_SYNCED
        private const val TAG = "Sync"
        private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC)

        /** `new Date(s).getTime()` for the stamps the server writes. */
        fun parseMillis(s: String): Long {
            val raw = s.trim().replace(' ', 'T')
            val cut = raw.indexOf('T')
            val t = if (cut < 0) raw else raw.substring(0, cut + 1) + raw.substring(cut + 1)
                .replace(Regex("([+-]\\d{2})$"), "$1:00").replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
            return try { OffsetDateTime.parse(t).toInstant().toEpochMilli() }
            catch (_: Exception) {
                try { Instant.parse(t).toEpochMilli() }
                catch (_: Exception) {
                    try { java.time.LocalDateTime.parse(t).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
                    catch (_: Exception) { java.time.LocalDate.parse(t.take(10)).atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
                }
            }
        }
    }

    private class StoreMeta(var syncedAt: Long = 0, var changedAt: Long = 0)
    private class SyncMeta(val stores: MutableMap<String, StoreMeta> = LinkedHashMap(), var lastUserId: String? = null)

    private val lock = Any()
    private val timers = HashMap<String, Job>()
    private var retryJob: Job? = null
    @Volatile private var lastSyncAt: Long? = null
    @Volatile private var lastError: String? = null
    @Volatile private var syncing = false
    @Volatile private var restoreSeq = 0
    @Volatile private var restoredStores: List<String> = emptyList()
    /** In-memory mirror of sync-meta — updated on every local write. */
    private var meta = SyncMeta()
    private var notifyRestored: ((List<String>, Int) -> Unit)? = null

    /** The UI re-reads these stores (original: the window is told which stores were replaced, and a sequence number). */
    fun bindRestoredNotifier(fn: (List<String>, Int) -> Unit) { notifyRestored = fn }

    private fun noteRestored(stores: List<String>) {
        if (stores.isEmpty()) return
        restoredStores = stores
        restoreSeq += 1
        try { notifyRestored?.invoke(stores, restoreSeq) } catch (_: Throwable) { /* UI gone */ }
    }

    private fun readData(name: String): JsonElement? = files.read(name)?.takeIf { it !is JsonNull }

    /* ---------------- meta ---------------- */

    private fun metaJson(m: SyncMeta): JsonObject = buildJsonObject {
        put("stores", buildJsonObject {
            for ((k, v) in m.stores) put(k, buildJsonObject { put("syncedAt", v.syncedAt); put("changedAt", v.changedAt) })
        })
        m.lastUserId?.let { put("lastUserId", it) }
    }

    private fun metaFrom(json: JsonElement?): SyncMeta {
        val out = SyncMeta()
        val obj = json as? JsonObject ?: return out
        fun num(e: JsonElement?): Long = ((e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.toDoubleOrNull() ?: 0.0).let { if (it.isNaN()) 0L else it.toLong() }
        val stores = obj["stores"] as? JsonObject
        if (stores != null) {
            for ((k, v) in stores) {
                val m = v as? JsonObject ?: continue
                out.stores[k] = StoreMeta(num(m["syncedAt"]), num(m["changedAt"]))
            }
        } else {
            // Legacy shape: { [storeName]: number } — migrate it.
            for ((k, v) in obj) {
                if (k == "lastUserId") continue
                val p = v as? JsonPrimitive ?: continue
                if (!p.isString && p !is JsonNull) p.doubleOrNull?.let { out.stores[k] = StoreMeta(it.toLong(), 0) }
            }
        }
        out.lastUserId = ((obj["lastUserId"] as? JsonPrimitive)?.takeIf { it.isString })?.content
        return out
    }

    private fun loadMeta(): SyncMeta = metaFrom(readData("sync-meta"))

    /**
     * A store going from clean to dirty reaches disk immediately: `changedAt > syncedAt` is what tells the next boot "this store
     * has local edits the cloud has not seen", and a lost save is how a stale cloud copy could overwrite newer local data.
     */
    private fun saveMeta() = files.writeSync("sync-meta", metaJson(meta))

    private fun storeMeta(name: String): StoreMeta = meta.stores[name]?.let { StoreMeta(it.syncedAt, it.changedAt) } ?: StoreMeta()

    /** Called inside the transition queue after outgoing work has completed (account switch / sign-out). */
    fun resetSyncState(userId: String? = null) {
        synchronized(lock) {
            timers.values.forEach { it.cancel() }; timers.clear()
            retryJob?.cancel(); retryJob = null
            meta = SyncMeta(lastUserId = userId)
            lastSyncAt = null; lastError = null; restoredStores = emptyList()
            saveMeta()
        }
    }

    /** Synchronous meta flush for app quit: every local edit this session is recorded as unsynced before the process exits. */
    fun flushMetaSync() {
        try { synchronized(lock) { files.writeSync("sync-meta", metaJson(meta)) } }
        catch (e: Exception) { Log.w(TAG, "sync-meta flush failed: ${e.message}") }
    }

    fun isSyncedStore(name: String) = name in SYNCED_STORES

    fun status(): SyncStatus {
        val st = when {
            syncing -> SyncState.Syncing
            lastError != null -> SyncState.Error
            synchronized(lock) { timers.size } > 0 -> SyncState.Pending
            else -> SyncState.Idle
        }
        return SyncStatus(sessionMode(), lastSyncAt, restoreSeq, restoredStores, st, lastError, synchronized(lock) { timers.size })
    }

    /** Called on every store write (DataFiles / Stats / Backup). */
    fun noteLocalWrite(name: String) {
        if (!isSyncedStore(name)) return
        if (sessionMode() != "account") return
        synchronized(lock) {
            val m = storeMeta(name)
            meta.stores[name] = StoreMeta(m.syncedAt, now())
            if (m.changedAt <= m.syncedAt) saveMeta() // clean → dirty: the edge the next boot must see
        }
        schedulePush(name)
    }

    private fun schedulePush(name: String, delayMs: Long = pushDebounceMs) {
        synchronized(lock) {
            timers[name]?.cancel()
            timers[name] = scope.launch {
                delay(delayMs)
                synchronized(lock) { timers.remove(name) }
                try { transition.serialize { pushStore(name) } } catch (e: Exception) { onSyncFailure(e, name) }
            }
        }
    }

    /** A failed push never drops the change — surface it and retry later. */
    private fun onSyncFailure(err: Throwable, name: String? = null) {
        lastError = err.message ?: err.toString()
        Log.w(TAG, "sync${if (name != null) " $name" else ""} failed (will retry): $lastError")
        synchronized(lock) {
            if (retryJob == null) retryJob = scope.launch { delay(retryMs); synchronized(lock) { retryJob = null }; flushPending() }
        }
    }

    /** A failure outside the push path (a sign-in or sign-out backup): the account card reports an error instead of "Synced". */
    fun noteSyncFailure(err: Throwable) { lastError = err.message ?: err.toString() }

    /* ---------------- what leaves, what comes back ---------------- */

    private fun statePresent(data: JsonElement): Boolean {
        val s = (data as? JsonObject)?.get("state") ?: return false
        return s !is JsonNull && !(s is JsonPrimitive && !s.isString && s.content == "false") && !(s is JsonPrimitive && s.isString && s.content.isEmpty())
    }

    /** Device-owned fields never leave the machine. */
    private fun stripForUpload(name: String, data: JsonElement): JsonElement {
        if (data !is JsonObject || !statePresent(data)) return data
        return when (name) {
            "library" -> Recs.cloudStripLibrary(data)
            "settings" -> Recs.cloudStripDevice(data)
            "listening-history" -> stats.fitForSync(data)
            else -> data
        }
    }

    private fun withoutKey(envelope: JsonElement, key: String): JsonElement {
        val e = envelope as? JsonObject ?: return envelope
        val st = e["state"] as? JsonObject ?: return envelope
        if (key !in st) return envelope
        return JsonObject(e + ("state" to JsonObject(st.filterKeys { it != key })))
    }

    private fun mergeStore(name: String, local: JsonElement, remote: JsonElement): JsonObject? = when (name) {
        "library" -> Recs.cloudMergeLibrary(local, remote, Recs.cloudDeviceState(name, readData(name)))
        "listening-signals" -> Recs.cloudMergeListening(local, remote)
        "listening-history" -> Recs.cloudMergeHistory(local, remote)
        "artist-meta-cache" -> Recs.cloudMergeArtistMeta(local, remote)
        "recent-searches" -> Recs.cloudMergeSearches(local, remote)
        "settings" -> Recs.cloudMergeSettings(local, remote, Recs.cloudDeviceState(name, readData(name)))
        else -> null
    }

    /** Replay holds its last seconds in memory: a replaced file must drop that cache or its next flush writes the stale copy back. */
    private suspend fun writeLocalStore(name: String, data: JsonElement?) {
        files.write(name, data)
        if (name == "listening-history") stats.reloadStore()
    }

    private fun backupStore(name: String, data: JsonElement?) {
        try {
            backupsDir.mkdirs()
            val stamp = ISO.format(Instant.ofEpochMilli(now())).replace(Regex("[:.]"), "-")
            File(backupsDir, "$name-$stamp.json").writeText((data ?: JsonNull).toString(), Charsets.UTF_8)
            // Bound the snapshot directory: keep the newest few per store.
            val siblings = backupsDir.list()?.filter { it.startsWith("$name-") && it.endsWith(".json") }?.sorted() ?: emptyList()
            for (stale in siblings.take(maxOf(0, siblings.size - 5))) runQuietly { File(backupsDir, stale).delete() }
        } catch (e: Exception) { Log.w(TAG, "pre-merge backup failed: ${e.message}") }
    }

    private suspend fun pushStore(name: String, rows: CloudRows? = null, userId: String? = null) {
        val c = rows ?: cloud()
        // Cloud writes must act as a live, verified identity — never the stale profile fallback.
        val uid = userId ?: authenticatedUserId()
        if (c == null || uid == null) return
        beforeRead()
        val data = readData(name) ?: return
        c.upsert(uid, name, stripForUpload(name, data), ISO.format(Instant.ofEpochMilli(now())))
        synchronized(lock) {
            meta.stores[name] = StoreMeta(now(), now())
            saveMeta()
        }
        lastSyncAt = now()
        lastError = null
    }

    /**
     * Full two-way merge, run after sign-in / at boot. Per store: only local → push up; only cloud → pull down; both → record-level
     * merge. Every overwrite of local data is backed up first.
     */
    suspend fun syncNow(): SyncResult = transition.serialize { syncNowExclusive() }

    suspend fun syncNowExclusive(): SyncResult {
        val c = cloud()
        val userId = authenticatedUserId()
        if (c == null || userId == null || syncing) return SyncResult(emptyList(), emptyList(), emptyList())
        syncing = true
        val restored = LinkedHashSet<String>()
        try {
            beforeRead()
            val rows = try { c.select(userId, true) } catch (e: Exception) { throw IllegalStateException("Cloud backup could not be read.") }
            val validated = Recs.cloudValidateRows(rows, true)
            synchronized(lock) {
                // Merge, never clobber: the in-memory mirror is authoritative for this session.
                meta = metaFrom(Recs.cloudMergeSyncMeta(metaJson(loadMeta()), metaJson(meta)))
            }
            if (meta.lastUserId != null && meta.lastUserId != userId) {
                // Account switch — wipe local account-owned stores so A's data can never leak into B. All of it is backed up under A.
                for (name in SYNCED_STORES) {
                    val local = readData(name)
                    if (local != null) { backupStore(name, local); writeLocalStore(name, null) }
                    restored.add(name)
                    synchronized(lock) { meta.stores.remove(name) }
                }
            }
            synchronized(lock) { meta.lastUserId = userId; saveMeta() }

            class Cloud(val payload: JsonElement, val updatedAt: Long, val sanitized: Boolean)
            val cloudRows = LinkedHashMap<String, Cloud>()
            for (row in validated) {
                val o = row as JsonObject
                val name = (o["store_name"] as JsonPrimitive).content
                cloudRows[name] = Cloud(o["payload"]!!, parseMillis((o["updated_at"] as JsonPrimitive).content), (o["sanitized"] as? JsonPrimitive)?.content == "true")
            }

            val pushed = ArrayList<String>(); val pulled = ArrayList<String>(); val merged = ArrayList<String>()
            for (name in SYNCED_STORES) {
                // Replay holds its last few seconds in memory: write them out before reading, so the merge includes them.
                if (name == "listening-history") stats.flushSync()
                val local = readData(name)
                val m = storeMeta(name)
                val remote = cloudRows[name]
                val cloudHealed = remote?.sanitized == true
                // Never synced but has local data counts as locally changed: the guest → account migration case.
                val localChanged = local != null && (m.changedAt > m.syncedAt || m.syncedAt == 0L)
                val remoteChanged = remote != null && remote.updatedAt > m.syncedAt

                if (local == null && remote != null) {
                    // Nothing local — restore from the cloud.
                    writeLocalStore(name, remote.payload)
                    restored.add(name)
                    synchronized(lock) { meta.stores[name] = StoreMeta(remote.updatedAt, remote.updatedAt) }
                    pulled.add(name)
                    // Validation dropped something: push the healed version back so the account stops carrying the damage.
                    if (cloudHealed) pushStore(name, c, userId)
                    continue
                }
                if (local == null || remote == null) {
                    if (local != null) { pushStore(name, c, userId); pushed.add(name) }
                    continue
                }
                if (remoteChanged && localChanged) {
                    // Both sides moved — merge records, back up both inputs first.
                    backupStore(name, local)
                    backupStore(name, remote.payload)
                    // A fresh install's first sync: its AutoPlay value is only the new default (on), so the account's own choice wins.
                    val firstSettings = name == "settings" && m.syncedAt == 0L && local is JsonObject
                    val localForMerge = if (firstSettings) withoutKey(local, "autoplay") else local
                    val mergedEnvelope = mergeStore(name, localForMerge, remote.payload)
                    val next: JsonElement = mergedEnvelope ?: if (remote.updatedAt > m.syncedAt) remote.payload else local
                    writeLocalStore(name, next)
                    restored.add(name)
                    pushStore(name, c, userId)
                    synchronized(lock) { meta.stores[name] = StoreMeta(now(), now()) }
                    merged.add(name)
                    continue
                }
                if (remoteChanged) {
                    // Cloud is newer: keep a local backup, take the cloud copy, re-attach device fields.
                    backupStore(name, local)
                    val payload = Recs.cloudWithDeviceState(name, remote.payload, Recs.cloudDeviceState(name, readData(name)))
                    writeLocalStore(name, payload)
                    restored.add(name)
                    synchronized(lock) { meta.stores[name] = StoreMeta(remote.updatedAt, remote.updatedAt) }
                    pulled.add(name)
                    if (cloudHealed) pushStore(name, c, userId)
                    continue
                }
                if (localChanged) {
                    backupStore(name, remote.payload)
                    pushStore(name, c, userId)
                    pushed.add(name)
                }
            }
            lastSyncAt = now()
            lastError = null
            return SyncResult(pushed, pulled, merged)
        } finally {
            syncing = false
            // A later write/upload failure must not hide earlier committed restores.
            noteRestored(restored.toList())
        }
    }

    /** Manual "Back up now" — push every synced store immediately. */
    suspend fun backupNow() = transition.serialize {
        val c = cloud()
        val userId = authenticatedUserId()
        if (c == null || userId == null) throw IllegalStateException("Sign in first.")
        for (name in SYNCED_STORES) pushStore(name, c, userId)
        lastSyncAt = now()
        lastError = null
    }

    /** Manual "Restore from cloud" — cloud always wins (except device-owned fields); every replaced local store is backed up first. */
    suspend fun restoreNow(): List<String> = transition.serialize {
        val c = cloud()
        val userId = authenticatedUserId()
        if (c == null || userId == null) throw IllegalStateException("Sign in first.")
        val rows = try { c.select(userId, false) } catch (e: Exception) { throw IllegalStateException("Cloud backup could not be read.") }
        val validated = Recs.cloudValidateRows(rows, false)
        val pulled = ArrayList<String>()
        try {
            beforeRead()
            for (row in validated) {
                val o = row as JsonObject
                val name = (o["store_name"] as JsonPrimitive).content
                if (!isSyncedStore(name)) continue
                backupStore(name, readData(name))
                val payload = Recs.cloudWithDeviceState(name, o["payload"]!!, Recs.cloudDeviceState(name, readData(name)))
                writeLocalStore(name, payload)
                pulled.add(name)
                synchronized(lock) { meta.stores[name] = StoreMeta(now(), now()) }
                // Heal the cloud copy too: a restore that had to drop records leaves the sanitized version behind for every future sync.
                if ((o["sanitized"] as? JsonPrimitive)?.content == "true") pushStore(name, c, userId)
            }
            synchronized(lock) { saveMeta() }
            lastSyncAt = now()
            pulled
        } finally {
            noteRestored(pulled)
        }
    }

    /** Flush pending pushes right away (sign-out, quit, retry timer). */
    suspend fun flushPending() {
        synchronized(lock) {
            retryJob?.cancel(); retryJob = null
            timers.values.forEach { it.cancel() }; timers.clear()
        }
        try { if (sessionUserId() != null) syncNow() } catch (e: Exception) { onSyncFailure(e) }
    }
}
