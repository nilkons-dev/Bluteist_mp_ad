package com.blutheist.music.data

import com.blutheist.music.audio.Transport
import com.blutheist.music.backend.Track
import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

enum class RepeatMode(val key: String) { OFF("off"), ALL("all"), ONE("one"); companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } ?: OFF } }

/** Player state — pure data; playback side effects live in the audio engine (src/stores/player.ts). */
data class PlayerState(
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val position: Double = 0.0,
    val duration: Double = 0.0,
    /** 0..1 — how much of the current track has been buffered */
    val buffered: Double = 0.0,
    val volume: Double = 0.8,
    val muted: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    /** bumped whenever the engine should hard-seek to `position` */
    val seekNonce: Int = 0,
    val error: String? = null,
    /** AutoPlay suggestions at the end of the queue — read via [autoplayTail]. */
    val autoplayCount: Int = 0,
    /** The queue ran out and AutoPlay is fetching what plays next (not persisted). */
    val awaitingAutoplay: Boolean = false,
    /** Bumped when a new listening context starts, so AutoPlay reseeds (not persisted). */
    val contextId: Int = 0,
    /** The sidebar row the queue was started from, for its "now playing" marker. */
    val playingFrom: String? = null,
    /** While shuffle is on: your songs' ids in your order, a cycle read from the song that was playing when it last changed. */
    val unshuffled: List<String>? = null,
    /** The song a running blend has crossed over to: what the screen shows until the blend completes (not persisted). */
    val blendInto: Track? = null,
) {
    fun current(): Track? = queue.getOrNull(index)
}

/** How many upcoming queue entries are AutoPlay suggestions (always the queue's tail; the stored count is clamped). */
fun autoplayTail(s: PlayerState): Int = maxOf(0, minOf(s.autoplayCount, s.queue.size - s.index - 1))

/** The song on screen: the one a blend has crossed over to, else the one playing. */
fun shownTrack(s: PlayerState): Track? = s.blendInto ?: s.queue.getOrNull(s.index)

/** A bare YouTube video id — the only kind of track YouTube Music has a radio for. */
fun isRadioSeed(id: String?): Boolean = !id.isNullOrEmpty() && id.length == 11 && id.all { it.code < 128 && (it.isLetterOrDigit() || it == '_' || it == '-') }

/** The sidebar row to mark as playing: where the queue started, while it plays. */
fun playingFromRow(s: PlayerState): String? = if (s.playing) s.playingFrom else null

/** The queue reducers run in Rust; this seam lets tests run them without the native library. */
fun interface QueueEngine {
    fun run(op: String, stateJson: String, argsJson: String): String
}

/** Facts the reducers need from the settings and the room store, read at the moment of the op. */
data class QueueContext(val autoplay: Boolean, val inRoom: Boolean)

/**
 * The player store. Queue logic (shuffle that keeps "your order", AutoPlay's tail, Play next / Add to queue, drag-reorder,
 * next / previous / blend) is `native/src/queue.rs`, checked against the original store step by step. Playback position,
 * buffering and the rest are plain fields here. Saved like the original: coalesced, position-only changes at most every 10 s.
 */
class PlayerStore(
    private val files: DataFiles,
    private val writer: CoalescedWriter,
    private val context: () -> QueueContext,
    private val engine: QueueEngine = QueueEngine { op, st, ar -> NativeBridge.queueOp(op, st, ar) },
    private val seed: () -> Long = { (Math.random() * 4294967296.0).toLong() },
) : Transport {
    companion object {
        const val NAME = "player"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true; explicitNulls = false; isLenient = true }

        fun trackToJson(t: Track): JsonElement = json.encodeToJsonElement(Track.serializer(), t)

        fun toEngine(s: PlayerState): JsonObject = buildJsonObject {
            put("queue", JsonArray(s.queue.map { trackToJson(it) }))
            put("index", s.index); put("playing", s.playing); put("position", s.position); put("duration", s.duration)
            put("volume", s.volume); put("muted", s.muted); put("shuffle", s.shuffle); put("repeat", s.repeat.key)
            put("seekNonce", s.seekNonce); put("error", s.error?.let { JsonPrimitive(it) } ?: JsonNull)
            put("autoplayCount", s.autoplayCount); put("awaitingAutoplay", s.awaitingAutoplay); put("contextId", s.contextId)
            put("playingFrom", s.playingFrom?.let { JsonPrimitive(it) } ?: JsonNull)
            put("unshuffled", s.unshuffled?.let { u -> JsonArray(u.map { JsonPrimitive(it) }) } ?: JsonNull)
            put("blendInto", s.blendInto?.let { trackToJson(it) } ?: JsonNull)
        }

        fun fromEngine(o: JsonObject, base: PlayerState): PlayerState {
            fun num(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
            fun flag(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull
            return base.copy(
                queue = (o["queue"] as? JsonArray)?.mapNotNull { TrackJson.decode(it) } ?: base.queue,
                index = num("index")?.toInt() ?: base.index,
                playing = flag("playing") ?: base.playing,
                position = num("position") ?: base.position,
                duration = num("duration") ?: base.duration,
                volume = num("volume") ?: base.volume,
                muted = flag("muted") ?: base.muted,
                shuffle = flag("shuffle") ?: base.shuffle,
                repeat = RepeatMode.of((o["repeat"] as? JsonPrimitive)?.contentOrNull),
                seekNonce = num("seekNonce")?.toInt() ?: base.seekNonce,
                error = (o["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                autoplayCount = num("autoplayCount")?.toInt() ?: base.autoplayCount,
                awaitingAutoplay = flag("awaitingAutoplay") ?: base.awaitingAutoplay,
                contextId = num("contextId")?.toInt() ?: base.contextId,
                playingFrom = (o["playingFrom"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                unshuffled = (o["unshuffled"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull ?: "" },
                blendInto = TrackJson.decode(o["blendInto"]),
            )
        }

        /** The saved fields only (the original's `partialize`). */
        fun encode(s: PlayerState): JsonElement = buildJsonObject {
            put("state", buildJsonObject {
                put("queue", JsonArray(s.queue.map { trackToJson(it) }))
                put("index", s.index); put("position", s.position); put("volume", s.volume); put("muted", s.muted)
                put("shuffle", s.shuffle); put("repeat", s.repeat.key); put("autoplayCount", s.autoplayCount)
                s.unshuffled?.let { u -> put("unshuffled", JsonArray(u.map { JsonPrimitive(it) })) } ?: put("unshuffled", JsonNull)
                s.playingFrom?.let { put("playingFrom", it) } ?: put("playingFrom", JsonNull)
            })
            put("version", 0)
        }
    }

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state
    private val lock = Any()

    /** Read the saved player (queue, position, volume …) before the UI starts. */
    fun hydrate() {
        val stored = files.read(NAME)
        writer.seed(NAME, stored)
        val st = ((stored as? JsonObject)?.get("state") as? JsonObject) ?: return
        var s = PlayerState()
        s = fromEngine(st, s).copy(playing = false, duration = 0.0, awaitingAutoplay = false, contextId = 0, seekNonce = 0, error = null, blendInto = null)
        // Saved by a build whose shuffle picked songs at random: shuffle the upcoming songs once.
        if (s.shuffle && s.unshuffled == null) s = apply("hydrate", s, JsonObject(emptyMap())).first
        _state.value = s
    }

    private fun persist() = writer.touch(NAME) { encode(_state.value) }

    private fun apply(op: String, s: PlayerState, args: JsonObject): Pair<PlayerState, JsonElement> {
        val out = json.parseToJsonElement(engine.run(op, toEngine(s).toString(), args.toString())) as JsonObject
        return fromEngine(out["state"] as JsonObject, s) to (out["result"] ?: JsonNull)
    }

    private fun run(op: String, build: (kotlinx.serialization.json.JsonObjectBuilder.() -> Unit)? = null): JsonElement = synchronized(lock) {
        val ctx = context()
        val args = buildJsonObject {
            put("seed", seed()); put("autoplay", ctx.autoplay); put("inRoom", ctx.inRoom)
            build?.invoke(this)
        }
        val (next, result) = apply(op, _state.value, args)
        _state.value = next
        persist()
        result
    }

    fun current(): Track? = _state.value.current()

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, from: String? = null) {
        if (tracks.isEmpty()) return
        run("playQueue") { put("tracks", JsonArray(tracks.map { trackToJson(it) })); put("startIndex", startIndex); from?.let { put("from", it) } }
    }

    fun playTrack(track: Track) { run("playTrack") { put("track", trackToJson(track)) } }
    /** Play an entry already in the queue without rebuilding it. */
    fun jumpTo(i: Int) { run("jumpTo") { put("i", i) } }

    /** Returns how many songs were added (0 when they were all already waiting). */
    fun addToQueue(tracks: List<Track>, playNext: Boolean = false): Int {
        val r = run("addToQueue") { put("tracks", JsonArray(tracks.map { trackToJson(it) })); put("playNext", playNext) }
        return (r as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0
    }

    /** Drag-reorder among the upcoming songs, each kept on its own side (yours / AutoPlay's). */
    fun moveUpcoming(from: Int, to: Int) { run("moveUpcoming") { put("from", from); put("to", to) } }
    fun removeAt(i: Int) { run("removeAt") { put("i", i) } }
    fun clearUpcoming() { run("clearUpcoming") }
    /** Append AutoPlay suggestions; starts the first one if the queue had run out. */
    fun appendAutoplay(tracks: List<Track>) { run("appendAutoplay") { put("tracks", JsonArray(tracks.map { trackToJson(it) })) } }
    fun dropAutoplay() { run("dropAutoplay") }
    /** AutoPlay found nothing to continue with: stop where the queue ended. */
    fun stopAwaiting() { run("stopAwaiting") }
    fun next(manual: Boolean = false) { run("next") { put("manual", manual) } }
    /** The notification / lock-screen / headset Next button: a manual skip (media session `nexttrack` → `next(true)`). */
    override fun next() = next(true)

    /** The engine's blend into upNext() finished: move on as next(false) does. False, changing nothing, when upNext() is no longer [id]. */
    fun finishBlend(id: String, position: Double): Boolean =
        (run("finishBlend") { put("id", id); put("position", position) } as? JsonPrimitive)?.booleanOrNull ?: false

    override fun previous() { run("prev") }
    fun prev() = previous()
    fun toggle() { run("toggle") }
    fun setPlaying(playing: Boolean) { run("setPlaying") { put("playing", playing) } }
    fun seek(sec: Double) { run("seek") { put("sec", sec) } }
    fun setVolume(v: Double) { run("setVolume") { put("v", v) } }
    fun toggleMute() { run("toggleMute") }
    fun toggleShuffle() { run("toggleShuffle") }
    fun cycleRepeat() { run("cycleRepeat") }

    /** The song a blend may lead into: where next(false) would land (null under repeat-one, at the end, on a one-song queue). */
    fun upNext(): Track? = TrackJson.decode(run("upNext").takeIf { it !is JsonNull })

    // ---- internal setters used by the audio engine ----

    private fun patch(f: (PlayerState) -> PlayerState) = synchronized(lock) {
        val next = f(_state.value)
        if (next == _state.value) return@synchronized
        _state.value = next
        persist()
    }

    fun setTime(position: Double, duration: Double? = null) = patch { s ->
        val d = if (duration != null && duration.isFinite() && duration > 0) duration else s.duration
        s.copy(position = position, duration = d)
    }

    fun setBuffered(ratio: Double) = patch { s -> if (abs(s.buffered - ratio) > 0.005) s.copy(buffered = ratio) else s }
    fun setBuffering(buffering: Boolean) = patch { it.copy(buffering = buffering) }
    fun setError(error: String?) = patch { it.copy(error = error) }
    fun setBlendInto(t: Track?) = patch { it.copy(blendInto = t) }

    /** The engine moved to the song at [index] by itself (a blend whose song is not where next() would land): playing, at [position]. */
    /** The native player moved to the next queued song by itself: playing it from its start. */
    fun advanceTo(index: Int) = patch { it.copy(index = index, position = 0.0, playing = true, error = null, blendInto = null, awaitingAutoplay = false) }

    fun adoptIndex(index: Int, position: Double) = patch { it.copy(index = index, position = position, playing = true, error = null, blendInto = null) }

    /** Nothing is loaded: the progress bar is empty and no error stands (the controller cleared the deck). */
    fun resetPlayback() = patch { it.copy(position = 0.0, duration = 0.0, buffered = 0.0, buffering = false, error = null) }

    /** A song is being loaded: buffering, with its listed length until the player knows the real one. */
    fun beginLoad(duration: Double) = patch { it.copy(buffering = true, error = null, duration = duration) }

    /** A song could not start for lack of a connection: stop quietly (the offline bar says why). */
    fun stopForOffline() = patch { it.copy(buffering = false, playing = false, error = null) }

    /** Playback gave up: stopped, with the error the player bar shows. */
    fun stopWithError(message: String) = patch { it.copy(playing = false, error = message) }
}
