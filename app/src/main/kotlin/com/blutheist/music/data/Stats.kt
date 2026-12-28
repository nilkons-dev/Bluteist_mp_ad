package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import com.blutheist.music.backend.Track
import com.blutheist.music.recs.Recs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.TimeZone

/**
 * Listening statistics (electron/stats.ts), saved as the synced `listening-history` store:
 * `{ state: { buckets: [MonthBucket] }, version: 1 }`. The arithmetic (month buckets, the one-play rule's threshold, retention caps,
 * period summaries) is Rust (native/src/stats.rs, golden-tested against the original); this class owns the in-memory month map, the
 * one-play rule's running state, the 5 s flush timer and the files.
 *
 * `lastMonth` and the 36-month cut-off step whole calendar months (the original's `setMonth` overflowed on the 29th–31st).
 */
class Stats(
    private val files: DataFiles,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /** Minutes east of UTC at the given instant. */
    private val tzMin: (Long) -> Double = { TimeZone.getDefault().getOffset(it) / 60_000.0 },
    /** Where the pre-store monthly files (`<YYYY-MM>.json`) may still lie; consumed after a successful import. */
    private val legacyDirs: List<File> = emptyList(),
) {
    companion object {
        const val HISTORY_STORE = "listening-history"
        const val SYNC_BUDGET_BYTES = 6L * 1024 * 1024
        const val FLUSH_EVERY_MS = 5000L
        val PERIODS = listOf("month", "lastMonth", "year", "all")
    }

    private val lock = Any()
    private val open = LinkedHashMap<String, JsonObject>()
    private var ready = false
    private var loaded = false
    private var dirty = false
    private var flushJob: Job? = null
    /** One-play rule state per track: reset on track start, so replays count and loops don't inflate. */
    private val ruleMs = HashMap<String, Double>()
    private val ruleCounted = HashSet<String>()
    @Volatile private var notifyWrite: (() -> Unit)? = null

    /** Wire the sync engine so Replay changes schedule a cloud push (it flows through no other write path). */
    fun onStoreWrite(fn: () -> Unit) { notifyWrite = fn }
    private fun storeWritten() { try { notifyWrite?.invoke() } catch (_: Throwable) { /* a broken listener must never break recording */ } }

    /** A new listen of this track began — re-arm the one-play rule. */
    fun noteTrackStart(trackId: String) = synchronized(lock) {
        if (trackId.isEmpty()) return@synchronized
        ruleMs.remove(trackId); ruleCounted.remove(trackId)
    }

    private fun loadAll() {
        if (loaded) return
        loaded = true
        val raw = files.read(HISTORY_STORE) as? JsonObject
        val buckets = ((raw?.get("state") as? JsonObject)?.get("buckets") as? JsonArray) ?: return
        for (b in buckets) Recs.statsCoerce(b)?.let { open[it["month"].str()] = it }
    }

    private fun JsonElement?.str(): String = (this as? JsonPrimitive)?.content ?: ""

    private fun sortedBuckets(): List<JsonObject> = open.values.sortedBy { it["month"].str() }

    private fun envelope(): JsonObject = buildJsonObject {
        put("state", buildJsonObject { put("buckets", JsonArray(sortedBuckets())) })
        put("version", 1)
    }

    fun init() = synchronized(lock) {
        if (ready) return@synchronized
        ready = true
        loadAll()
        migrateLegacy()
    }

    /**
     * One-time import of loose monthly files into the synced store. The directory is consumed only after the store is written
     * (synchronously), so a "Reset app data" can never be undone by an old copy and a reload can never lose the recovered months.
     * Live months always win.
     */
    private fun migrateLegacy() {
        for (dir in legacyDirs) {
            val list = dir.listFiles { f -> Regex("""\d{4}-\d{2}\.json""").matches(f.name) } ?: continue
            var imported = 0
            for (f in list) {
                try {
                    val clean = Recs.statsCoerce(Json.parseToJsonElement(f.readText())) ?: continue
                    val month = clean["month"].str()
                    if (open.containsKey(month)) continue
                    open[month] = Recs.statsPrune(clean)
                    imported++
                } catch (_: Throwable) { /* unreadable file — skip it */ }
            }
            if (imported == 0) continue
            dirty = true
            try {
                files.writeSync(HISTORY_STORE, envelope())
                dirty = false
                storeWritten()
            } catch (_: Throwable) { continue }
            runQuietly { dir.deleteRecursively() }
        }
    }

    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch { delay(FLUSH_EVERY_MS); flush() }
    }

    private suspend fun flush() {
        val doc: JsonObject
        synchronized(lock) {
            flushJob = null
            if (!ready || !dirty) return
            pruneOld()
            dirty = false
            doc = envelope()
        }
        try { files.write(HISTORY_STORE, doc); storeWritten() } catch (_: Throwable) { /* best effort, like the original */ }
    }

    /** Drop months past the retention horizon; the next flush writes the result. */
    private fun pruneOld() {
        val t = now()
        val dead = Recs.statsExpired(open.keys.toList(), t, tzMin(t))
        if (dead.isNotEmpty()) { dead.forEach { open.remove(it) }; dirty = true }
    }

    /** Discard cached history before the store is deleted; never flush it back. */
    fun resetStats() = synchronized(lock) {
        flushJob?.cancel(); flushJob = null
        dirty = false; open.clear(); loaded = false
        ruleMs.clear(); ruleCounted.clear()
    }

    /**
     * Drop the cache and re-read the file — whenever something outside replaces it (cloud restore, account switch), so the next
     * flush can never write a stale copy over restored data. The rule state belongs to the listen in progress and stays.
     */
    fun reloadStore() = synchronized(lock) {
        flushJob?.cancel(); flushJob = null
        dirty = false; open.clear(); loaded = false
        loadAll()
    }

    /** Fold one span of listening into the buckets. */
    fun recordListening(track: Track, listenedMs: Long, at: Long = now()) = synchronized(lock) {
        if (!ready || track.id.isEmpty() || listenedMs <= 0) return@synchronized
        loadAll()
        val tz = tzMin(at)
        val month = Recs.statsMonthKey(at, tz)
        val id = track.id
        val counted = ruleCounted.contains(id)
        val r = Recs.statsRecord(buildJsonObject {
            put("bucket", open[month] ?: kotlinx.serialization.json.JsonNull)
            put("track", trackJson(track))
            put("listenedMs", listenedMs); put("atMs", at); put("tz", tz)
            put("ruleMs", ruleMs[id] ?: 0.0); put("ruleCounted", counted)
        }) ?: return@synchronized
        open[month] = r["bucket"] as JsonObject
        if (!counted) ruleMs[id] = (r["ruleMs"] as JsonPrimitive).content.toDouble()
        if ((r["counted"] as JsonPrimitive).content == "true") ruleCounted.add(id)
        dirty = true
        scheduleFlush()
    }

    private fun trackJson(t: Track): JsonObject = buildJsonObject {
        put("id", t.id); put("title", t.title); put("artist", t.artist); put("thumb", t.thumb); put("duration", t.duration)
        t.album?.let { put("album", it) }
        t.artistImage?.let { put("artistImage", it) }
    }

    /** `summary(period)`; an unknown period reads as "month", like the IPC handler. */
    fun summary(period: String): JsonObject = synchronized(lock) {
        if (!ready) init()
        val p = if (period in PERIODS) period else "month"
        val t = now()
        Recs.statsSummary(sortedBuckets(), p, t, tzMin(t))
    }

    /** Synchronous persist for shutdown paths. */
    fun flushSync() = synchronized(lock) {
        if (!ready || !dirty) return@synchronized
        dirty = false
        try { files.writeSync(HISTORY_STORE, envelope()); storeWritten() } catch (_: Throwable) { /* best effort */ }
    }

    /** Every monthly bucket, for backup export and cloud push. */
    fun exportAll(): List<JsonObject> = synchronized(lock) { if (!ready) init(); sortedBuckets() }

    /** Replace all monthly buckets (backup import / cloud restore — the caller validates). */
    fun importAll(buckets: List<JsonElement>) {
        val doc: JsonObject
        synchronized(lock) {
            if (!ready) init()
            open.clear(); dirty = false; ruleMs.clear(); ruleCounted.clear()
            for (b in buckets) {
                val clean = Recs.statsCoerce(b) ?: continue
                open[clean["month"].str()] = Recs.statsPrune(clean)
            }
            pruneOld()
            dirty = true
            doc = envelope()
        }
        scope.launch { try { files.write(HISTORY_STORE, doc); storeWritten() } catch (_: Throwable) { } }
    }

    /** Bound the cloud copy: oldest months go first until the envelope fits (local retention is untouched). */
    fun fitForSync(payload: JsonElement): JsonElement = Recs.statsFitForSync(payload, SYNC_BUDGET_BYTES)
}
