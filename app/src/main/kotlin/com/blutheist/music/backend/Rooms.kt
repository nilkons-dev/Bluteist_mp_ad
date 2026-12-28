package com.blutheist.music.backend

import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.RoomStore
import com.blutheist.music.data.RoomView
import com.blutheist.music.recs.Recs
import com.blutheist.music.util.LogFailures
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A failed server call; `message` reads as the server wrote it ("No room with that code"). */
class RoomRpcException(message: String) : Exception(message)

enum class ChannelStatus { Subscribed, Failed, Closed }

/** What Rooms needs of the account/Supabase layer (stage 3e-6f implements it: PostgREST rpc + a private Realtime channel). */
interface RoomBackend {
    /** Signed-in user's id, or null. */
    val userId: String?
    /** True only for a real Blutheist account (not guest/local mode). */
    val isAccount: Boolean
    /** Calls one of the 0002-rooms.sql functions; throws [RoomRpcException] with the server's message. */
    suspend fun rpc(fn: String, args: JsonObject? = null): JsonElement
    /**
     * Joins the private channel `room:<roomId>` and calls [onState] with the payload of each "state" broadcast;
     * [onStatus] reports subscribe results. Closing the returned handle leaves the channel.
     */
    suspend fun listen(roomId: String, onState: (JsonElement) -> Unit, onStatus: (ChannelStatus) -> Unit): AutoCloseable
}

/** One change to what's playing (types.ts RoomChange). */
data class RoomChange(
    val baseSeq: Double,
    val track: JsonElement?,
    val positionMs: Double,
    val playing: Boolean,
    val queue: JsonArray,
    val lead: Boolean,
    val note: String,
)

/**
 * Rooms (listen together), the network side: a port of electron/rooms.ts. The pure parts (state/track checks, clock offset,
 * queue fitting) run in Rust (native/src/rooms.rs, golden-tested). All state is touched on one thread, as in the original.
 *
 * While in a room: clock measured on entering and on [resync]; a ping every 30 s; a dropped channel re-subscribes with backoff
 * (1 s doubling to 30 s) and reads the room again. Nothing runs outside a room.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Rooms(
    private val backend: RoomBackend,
    private val files: DataFiles,
    private val store: RoomStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val pingMs: Long = PING_MS,
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val ctx = dispatcher
    private val scope = CoroutineScope(dispatcher + kotlinx.coroutines.SupervisorJob() + LogFailures)

    private var state: JsonObject? = null
    private var problem: String? = null
    private var channel: AutoCloseable? = null
    private var samples = ArrayList<JsonObject>()
    private var offsetMs = 0.0
    private var pingJob: Job? = null
    private var retryJob: Job? = null
    private var retryMs = 1000L
    private var lastHeard = 0L
    private var publish: (RoomView) -> Unit = { store.setView(it) }

    /** Where the room's changes go besides [RoomStore] (the UI observes the store; this is for extra listeners). */
    fun onRoomChange(send: (RoomView) -> Unit) { publish = { store.setView(it); send(it) } }

    fun roomView(): RoomView = RoomView(state = state, me = backend.userId, offsetMs = offsetMs, problem = problem)

    private fun outOfRoom(otherwise: String): String =
        if (now() - lastHeard > AWAY_MS) "You were away too long and left the room." else otherwise

    private fun requireAccount() {
        if (!backend.isAccount) throw IllegalStateException("Rooms need a Blutheist account: sign in first.")
    }

    private suspend fun rpc(fn: String, args: JsonObject? = null): JsonElement {
        requireAccount()
        try {
            return backend.rpc(fn, args)
        } catch (e: RoomRpcException) {
            val m = e.message ?: ""
            // The migration isn't on the server yet: PostgREST can't find the function.
            if (Regex("schema cache|could not find the function|does not exist", RegexOption.IGNORE_CASE).containsMatchIn(m)) {
                throw IllegalStateException("Rooms aren't set up on Blutheist's server yet.")
            }
            throw IllegalStateException(m)
        }
    }

    private fun addSample(sentAt: Long, receivedAt: Long, serverMs: JsonElement?) {
        val p = serverMs as? JsonPrimitive ?: return
        if (p is JsonNull) return
        val ms = p.content.trim().toDoubleOrNull() ?: return // JS Number("…") would be NaN: not a usable reading
        if (!ms.isFinite()) return
        samples.add(buildJsonObject { put("sentAt", sentAt); put("receivedAt", receivedAt); put("serverMs", ms) })
        while (samples.size > 12) samples.removeAt(0)
        (Recs.roomClockOffset(JsonArray(samples)))?.let { offsetMs = it }
    }

    /** Five readings of the server's clock, one after another; the quickest round trip wins. */
    private suspend fun measureClock() {
        samples = ArrayList()
        repeat(5) {
            val sentAt = now()
            val serverMs = rpc("room_clock")
            addSample(sentAt, now(), serverMs)
        }
    }

    /** Takes a state the server sent (an answer or a broadcast) if it's this room's and not older. */
    private fun take(raw: JsonElement, timing: Pair<Long, Long>? = null) {
        val next = Recs.roomState(raw) ?: return
        if (timing != null) addSample(timing.first, timing.second, (raw as? JsonObject)?.get("serverMs"))
        val cur = state
        if (cur != null && next["id"] == cur["id"] && seqOf(next) < seqOf(cur)) return // overtaken on the way
        val me = backend.userId
        val members = next["members"] as? JsonArray ?: JsonArray(emptyList())
        if (members.none { (it as? JsonObject)?.get("userId")?.let { u -> (u as? JsonPrimitive)?.content } == me }) {
            end(outOfRoom("You were removed from the room."))
            return
        }
        state = next
        lastHeard = now()
        problem = null
        publish(roomView())
    }

    private fun seqOf(s: JsonObject): Double = (s["seq"] as? JsonPrimitive)?.doubleOrNull ?: 0.0

    private suspend fun listen(roomId: String) {
        requireAccount()
        stopListening()
        var handle: AutoCloseable? = null
        var closed = false
        val ch = backend.listen(
            roomId,
            onState = { payload -> scope.launch { if (!closed) take(payload) } },
            onStatus = { st ->
                scope.launch {
                    if (closed || channel !== handle) return@launch // an old channel closing
                    when (st) {
                        ChannelStatus.Subscribed -> { retryMs = 1000; ping() } // catch up on anything sent while connecting
                        ChannelStatus.Failed, ChannelStatus.Closed -> reconnect()
                    }
                }
            },
        )
        handle = AutoCloseable { closed = true; ch.close() }
        channel = handle
    }

    private fun reconnect() {
        if (state == null || retryJob != null) return
        val wait = retryMs
        retryMs = minOf(retryMs * 2, 30_000)
        retryJob = scope.launch {
            delay(wait)
            retryJob = null
            val s = state ?: return@launch
            try { listen(s["id"]!!.jsonPrimitive().content) } catch (_: Exception) { reconnect() }
        }
    }

    private suspend fun stopListening() {
        val ch = channel
        channel = null
        if (ch != null) runQuietly { ch.close() }
    }

    private suspend fun ping() {
        val s = state ?: return
        val sentAt = now()
        try {
            take(rpc("room_ping", buildJsonObject { put("p_room", s["id"]!!) }), sentAt to now())
        } catch (e: Exception) {
            if (Regex("not in this room", RegexOption.IGNORE_CASE).containsMatchIn(e.message ?: "")) {
                end(outOfRoom("The room has ended, or you were removed."))
            }
        }
    }

    /** Stops everything of this room here; [why] is shown when the room ended without the listener leaving. */
    private fun end(why: String? = null) {
        pingJob?.cancel(); retryJob?.cancel()
        pingJob = null; retryJob = null
        val ch = channel
        channel = null
        if (ch != null) scope.launch { runQuietly { ch.close() } }
        state = null
        problem = why
        publish(roomView())
    }

    private fun readStash(): JsonObject? = files.read(STASH) as? JsonObject

    private suspend fun enter(raw: JsonElement): RoomView {
        end()
        problem = null
        val next = Recs.roomState(raw) ?: throw IllegalStateException("The server's answer didn't read as a room.")
        state = next
        lastHeard = now()
        runQuietly {
            files.write(STASH, JsonObject((readStash() ?: JsonObject(emptyMap())) + ("roomId" to next["id"]!!)))
        }
        runQuietly { measureClock() }
        try { listen(next["id"]!!.jsonPrimitive().content) } catch (e: Exception) { android.util.Log.w("Rooms", "room channel: ${e.message}") }
        pingJob = scope.launch { while (true) { delay(pingMs); ping() } }
        publish(roomView())
        return roomView()
    }

    suspend fun createRoom(): RoomView = withContext(ctx) { enter(rpc("room_create")) }

    suspend fun joinRoom(code: String): RoomView = withContext(ctx) {
        enter(rpc("room_join", buildJsonObject { put("p_code", code) }))
    }

    /** Leaves the room (the server hands host over or closes it). */
    suspend fun leaveRoom(): RoomView = withContext(ctx) {
        val id = state?.get("id")
        end()
        if (id != null) {
            try { rpc("room_leave", buildJsonObject { put("p_room", id) }) }
            catch (e: Exception) { android.util.Log.w("Rooms", "room leave: ${e.message}") }
        }
        roomView()
    }

    /** A change to what's playing. A stale one comes back as the room's current state, which the UI applies. */
    suspend fun updateRoom(change: RoomChange): RoomView = withContext(ctx) {
        val s = state ?: throw IllegalStateException("You're not in a room.")
        val room = s["id"]!!
        val track: JsonElement = change.track?.let { Recs.roomTrack(it) } ?: JsonNull
        suspend fun send(queue: JsonArray): JsonElement = rpc("room_update", buildJsonObject {
            put("p_room", room)
            put("p_seq", change.baseSeq.toLong()) // an integer on the wire: bigint rejects "1.0"
            put("p_track", track)
            put("p_position_ms", maxOf(0L, Math.floor(change.positionMs + 0.5).toLong())) // Math.round
            put("p_playing", change.playing)
            put("p_queue", queue)
            put("p_lead", change.lead)
            put("p_note", change.note.take(100))
        })
        val queue = Recs.roomFitQueue(change.queue)
        var sentAt = now()
        val raw = try {
            send(queue)
        } catch (e: Exception) {
            // A server still on 0002 takes 25 songs: the change goes through with those.
            if (queue.size <= OLD_MAX_QUEUE || !Regex("Not a queue").containsMatchIn(e.message ?: "")) throw e
            sentAt = now()
            send(JsonArray(queue.take(OLD_MAX_QUEUE)))
        }
        take(raw, sentAt to now())
        roomView()
    }

    private suspend fun host(fn: String, extra: JsonObject.() -> Map<String, JsonElement>): RoomView = withContext(ctx) {
        val s = state ?: throw IllegalStateException("You're not in a room.")
        val args = JsonObject(mapOf("p_room" to s["id"]!!) + JsonObject(emptyMap()).extra())
        take(rpc(fn, args))
        roomView()
    }

    suspend fun setHostOnly(on: Boolean): RoomView = host("room_set_host_only") { mapOf("p_on" to JsonPrimitive(on)) }
    suspend fun makeHost(userId: String): RoomView = host("room_make_host") { mapOf("p_user" to JsonPrimitive(userId)) }
    suspend fun removeMember(userId: String): RoomView = host("room_remove") { mapOf("p_user" to JsonPrimitive(userId)) }

    /** Back from sleep (or the app returning): the clock may have jumped, and updates were missed. */
    fun resync() {
        scope.launch {
            if (state == null) return@launch
            runQuietly { measureClock() }
            ping()
        }
    }

    /* ---------------- the listener's own queue, set aside ---------------- */

    suspend fun stash(snapshot: JsonElement) = withContext(ctx) {
        val s = state
        files.write(STASH, buildJsonObject { put("snapshot", snapshot); if (s != null) put("roomId", s["id"]!!) })
    }

    /** The queue set aside, once (null when there's none). */
    suspend fun unstash(): JsonElement? = withContext(ctx) {
        val kept = readStash()
        runQuietly { files.write(STASH, null) }
        kept?.get("snapshot")?.takeUnless { it is JsonNull }
    }

    /** At start: a room Blutheist quit or crashed in is left (best effort); the UI restores the queue. */
    suspend fun recover() = withContext(ctx) {
        val kept = readStash()
        val id = (kept?.get("roomId") as? JsonPrimitive)?.takeIf { it.isString } ?: return@withContext
        if (state != null) return@withContext
        if (backend.isAccount) runQuietly { rpc("room_leave", buildJsonObject { put("p_room", id) }) }
        runCatching { files.write(STASH, buildJsonObject { put("snapshot", kept["snapshot"] ?: JsonNull) }) }
    }

    /** Stops timers and the channel (process shutdown). */
    fun close() { end(); scope.coroutineContext[Job]?.cancel() }

    private fun JsonElement.jsonPrimitive(): JsonPrimitive = this as JsonPrimitive

    companion object {
        const val STASH = "room-stash"
        const val PING_MS = 30_000L
        const val OLD_MAX_QUEUE = 25
        const val AWAY_MS = 2 * 60_000L
    }
}
