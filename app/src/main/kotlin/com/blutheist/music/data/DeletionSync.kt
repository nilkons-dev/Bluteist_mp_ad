package com.blutheist.music.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.TreeMap

/**
 * Membership versions (src/lib/deletion-sync.ts, same file format so backups and the cloud payload stay compatible).
 * Only explicit adds advance `adds`; renaming/pinning/moving uses `edits`; a delete wins an equal-time add; tombstones are
 * count-bounded and compaction raises `floor`. See the original header for the full reasoning.
 */
const val TOMBSTONE_LIMIT = 512

enum class DeletionGroup(val key: String) {
    LIKED("liked"), PLAYLISTS("playlists"), TRACKS("tracks"), FOLDERS("folders"),
    FOLLOWED_ARTISTS("followedArtists"), HISTORY("history"), SEARCHES("searches");

    companion object {
        fun of(key: String): DeletionGroup? = entries.firstOrNull { it.key == key }
    }
}

enum class ChangeKind { ADD, DELETE, EDIT, CLEAR }

data class DeletionChange(val kind: ChangeKind, val group: DeletionGroup, val id: String? = null, val parent: String? = null)

/** Sorted maps (JS code-unit order), so the JSON is the same whichever device wrote it. */
data class DeletionSync(
    val clock: Long = 0,
    val floor: Long = 0,
    val adds: Map<String, Long> = emptyMap(),
    val deletes: Map<String, Long> = emptyMap(),
    val edits: Map<String, Long> = emptyMap(),
    val clears: Map<String, Long> = emptyMap(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("schema", 1)
        put("clock", clock)
        put("floor", floor)
        for ((k, m) in listOf("adds" to adds, "deletes" to deletes, "edits" to edits, "clears" to clears)) {
            put(k, buildJsonObject { m.toSortedMap().forEach { (key, v) -> put(key, v) } })
        }
    }
}

object DeletionSyncs {
    private const val MAX_SAFE = 9007199254740991L

    private fun time(v: JsonElement?): Long {
        val d = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return 0
        if (d != Math.floor(d) || d < 0 || d >= MAX_SAFE - 1) return 0
        return d.toLong()
    }

    fun deletionKey(group: DeletionGroup, id: String, parent: String? = null): String {
        val parts = if (group == DeletionGroup.TRACKS) listOf(group.key, parent ?: "", id)
        else listOf(group.key, if (group == DeletionGroup.SEARCHES) searchKey(id) else id)
        return buildJsonArray { parts.forEach { add(it) } }.toString()
    }

    fun searchKey(q: String): String = q.trim().lowercase()

    private fun validKey(key: String): Boolean = try {
        val parts = kotlinx.serialization.json.Json.parseToJsonElement(key) as? JsonArray
        if (parts == null) false else {
            val g = (parts.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { DeletionGroup.of(it) }
            g != null && parts.size == (if (g == DeletionGroup.TRACKS) 3 else 2) &&
                parts.drop(1).all { (it as? JsonPrimitive)?.let { p -> p.isString && p.content.isNotEmpty() } == true }
        }
    } catch (_: Exception) { false }

    private fun times(v: JsonElement?, clears: Boolean = false): Map<String, Long> {
        val out = TreeMap<String, Long>()
        for ((k, x) in (v as? JsonObject) ?: return out) {
            val ok = if (clears) k == "history" || k == "searches" else validKey(k)
            val t = time(x)
            if (ok && t > 0) out[k] = t
        }
        return out
    }

    fun read(value: JsonElement?): DeletionSync {
        val raw = value as? JsonObject ?: return DeletionSync()
        if (time(raw["schema"]) != 1L) return DeletionSync()
        val adds = times(raw["adds"]); val deletes = times(raw["deletes"]); val edits = times(raw["edits"]); val clears = times(raw["clears"], true)
        var clock = maxOf(time(raw["clock"]), time(raw["floor"]))
        for (m in listOf(adds, deletes, edits, clears)) for (t in m.values) clock = maxOf(clock, t)
        return DeletionSync(clock, time(raw["floor"]), adds, deletes, edits, clears)
    }

    private fun maxTimes(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
        val out = TreeMap<String, Long>()
        for (k in a.keys + b.keys) out[k] = maxOf(a[k] ?: 0, b[k] ?: 0)
        return out
    }

    /** Do not compact until records have been filtered using ALL input markers. */
    fun join(a: DeletionSync, b: DeletionSync) = DeletionSync(
        maxOf(a.clock, b.clock), maxOf(a.floor, b.floor),
        maxTimes(a.adds, b.adds), maxTimes(a.deletes, b.deletes), maxTimes(a.edits, b.edits), maxTimes(a.clears, b.clears),
    )

    /** What the library holds right now, as deletion keys. */
    interface Live {
        val liked: List<String>
        val playlists: List<Pair<String, List<String>>> // id to track ids
        val folders: List<String>
        val followedArtists: List<String>
        val history: List<String>
        val searches: List<String>
    }

    private fun liveKeys(s: Live): Set<String> {
        val keys = HashSet<String>()
        s.liked.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.LIKED, it)) }
        for ((pid, tracks) in s.playlists) {
            if (pid.isEmpty()) continue
            keys.add(deletionKey(DeletionGroup.PLAYLISTS, pid))
            tracks.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.TRACKS, it, pid)) }
        }
        s.folders.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.FOLDERS, it)) }
        s.followedArtists.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.FOLLOWED_ARTISTS, it)) }
        s.history.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.HISTORY, it)) }
        s.searches.map { searchKey(it) }.filter { it.isNotEmpty() }.forEach { keys.add(deletionKey(DeletionGroup.SEARCHES, it)) }
        return keys
    }

    fun compact(meta: DeletionSync, state: Live): DeletionSync {
        val live = liveKeys(state)
        val tombstones = meta.deletes.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        var floor = meta.floor
        for (e in tombstones.drop(TOMBSTONE_LIMIT)) floor = maxOf(floor, e.value)
        fun keepLive(m: Map<String, Long>): Map<String, Long> = TreeMap<String, Long>().also { o -> m.forEach { (k, v) -> if (k in live) o[k] = v } }
        val deletes = TreeMap<String, Long>().also { o -> tombstones.forEach { if (it.value > floor) o[it.key] = it.value } }
        return meta.copy(floor = floor, adds = keepLive(meta.adds), edits = keepLive(meta.edits), deletes = deletes)
    }

    /** Called ONLY for user mutations, never for an unchanged hydration/merge. [next] is the state after the change. */
    fun record(prev: DeletionSync, next: Live, changes: List<DeletionChange>, now: Long = System.currentTimeMillis()): DeletionSync {
        val at = maxOf(now, prev.clock + 1)
        val adds = TreeMap(prev.adds); val deletes = TreeMap(prev.deletes); val edits = TreeMap(prev.edits); val clears = TreeMap(prev.clears)
        for (c in changes) {
            if (c.kind == ChangeKind.CLEAR) {
                if (c.group == DeletionGroup.HISTORY || c.group == DeletionGroup.SEARCHES) clears[c.group.key] = at
                continue
            }
            val id = c.id?.takeIf { it.isNotEmpty() } ?: continue
            val key = deletionKey(c.group, id, c.parent)
            when (c.kind) { ChangeKind.ADD -> adds[key] = at; ChangeKind.DELETE -> deletes[key] = at; else -> edits[key] = at }
        }
        return compact(DeletionSync(at, prev.floor, adds, deletes, edits, clears), next)
    }

    fun membershipSurvives(meta: DeletionSync, joined: DeletionSync, group: DeletionGroup, id: String, parent: String? = null): Boolean {
        val key = deletionKey(group, id, parent)
        val added = meta.adds[key] ?: 0
        return (meta.floor >= joined.floor || added > joined.floor) && added > (joined.deletes[key] ?: -1) && added > (joined.clears[group.key] ?: -1)
    }

    /** Stable JSON tie-breaker: independent of key insertion order. */
    fun canonical(v: JsonElement?): String = when (v) {
        null -> "null"
        is JsonArray -> v.joinToString(",", "[", "]") { canonical(it) }
        is JsonObject -> v.keys.sorted().joinToString(",", "{", "}") { k -> "${JsonPrimitive(k)}:${canonical(v[k])}" }
        else -> v.toString()
    }

    /** Timestamp order, stable id ties; latest metadata edit wins, then stable JSON. */
    fun <T> mergeRecords(
        a: List<T>, b: List<T>, am: DeletionSync, bm: DeletionSync, joined: DeletionSync, group: DeletionGroup,
        idOf: (T) -> String, json: (T) -> JsonElement, parent: String? = null, cap: Int? = null,
    ): List<T> {
        class Rec<T>(val item: T, val added: Long, val edited: Long)
        val records = LinkedHashMap<String, Rec<T>>()
        for ((input, meta) in listOf(a to am, b to bm)) {
            for (item in input) {
                val id = idOf(item)
                if (id.isEmpty() || !membershipSurvives(meta, joined, group, id, parent)) continue
                val key = deletionKey(group, id, parent)
                val added = meta.adds[key] ?: 0
                val edited = maxOf(added, meta.edits[key] ?: 0)
                val old = records[id]
                val winner = old == null || edited > old.edited || (edited == old.edited && canonical(json(item)) < canonical(json(old.item)))
                records[id] = Rec(if (winner) item else old!!.item, maxOf(added, old?.added ?: 0), if (winner) edited else old!!.edited)
            }
        }
        val sorted = records.entries.sortedWith(compareByDescending<Map.Entry<String, Rec<T>>> { it.value.added }.thenBy { it.key }).map { it.value.item }
        return if (cap != null) sorted.take(cap) else sorted
    }
}
