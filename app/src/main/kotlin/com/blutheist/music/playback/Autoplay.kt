package com.blutheist.music.playback

import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.PickOptions
import com.blutheist.music.backend.RadioCandidate
import com.blutheist.music.backend.Track
import com.blutheist.music.backend.TrackMatch
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.PlayerState
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.RepeatMode
import com.blutheist.music.data.RoomStore
import com.blutheist.music.data.SettingsStore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.data.autoplayTail
import com.blutheist.music.data.isRadioSeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the queue panel shows above the suggestions. */
data class AutoplayInfo(val seedTitle: String? = null, val loading: Boolean = false)

/** The radio the AutoPlay tail is made from (a thin seam over [MusicService] so the logic is testable). */
interface RadioSource {
    /** One radio page: `{tracks, next, seed}` as [MusicService.getRadio] returns it; null when the request failed. */
    suspend fun radio(id: String, next: String?): JsonObject?
    /** The Home feed's shelves, or null. */
    suspend fun home(): JsonArray?
}

class MusicRadioSource(private val music: MusicService) : RadioSource {
    override suspend fun radio(id: String, next: String?): JsonObject? = try { music.getRadio(id, next) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    override suspend fun home(): JsonArray? = try { music.getHome() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}

/**
 * Endless AutoPlay (src/lib/autoplay.ts) — keeps YouTube Music's own song radio queued as a tail of suggestions after the
 * listener's songs. Refills run ahead of time, so the next song is always already in the queue: no silent gap, and crossfade,
 * Automix and prefetch treat suggestions like any other track. Driven by store subscriptions rather than store actions: the
 * system media session sets repeat, several views set shuffle, and a blend writes the index — all directly.
 * Runs on the main-confined [scope].
 */
class Autoplay(
    private val scope: CoroutineScope,
    private val player: PlayerStore,
    private val settings: SettingsStore,
    private val library: LibraryStore,
    private val ui: UiStore,
    private val room: RoomStore,
    private val source: RadioSource,
    /** "AutoPlay was offered once" (the original's localStorage `bytune.autoplayOffered`). */
    private val offered: () -> Boolean,
    private val markOffered: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _info = MutableStateFlow(AutoplayInfo())
    val info: StateFlow<AutoplayInfo> = _info

    /** Bumped when a new context starts or AutoPlay is switched off: in-flight answers are dropped. */
    private var generation = 0
    private var inflight: Job? = null
    private var seed: Track? = null
    private var token: String? = null
    private var failedAt = 0L
    private var started = false
    /** contextId last seen — compared, not diffed against `prev`, because the engine's own listener updates the store from inside the same change. */
    private var lastContext = -1
    /** "Don't play this" picks for this session — by id and by recording, so another upload of the same song can't take its place. */
    private val blocked = HashSet<String>()
    private val blockedKeys = HashSet<String>()
    /** Every song that started playing this session, so the radio never repeats one. */
    private val playedIds = HashSet<String>()
    private val playedKeys = HashSet<String>()

    private fun addKeys(tracks: List<Track>, ids: MutableSet<String>, keys: MutableSet<String>) {
        for (t in tracks) {
            ids.add(t.id)
            val key = TrackMatch.recordingKey(t.title, t.artist)
            if (key.isNotEmpty()) keys.add(key)
        }
    }

    /** True while AutoPlay should keep the queue topped up. */
    private fun wantsMore(): Boolean {
        val p = player.state.value
        if (!settings.state.value.autoplay || room.inRoom() || p.repeat != RepeatMode.OFF) return false
        // The radio continues from the newest queued song; local files have none.
        val newest = p.queue.lastOrNull()
        if (!isRadioSeed(newest?.id) || newest?.episode == true) return false // podcasts have no radio
        if (p.awaitingAutoplay) return true
        if (!p.playing || now() - failedAt < RETRY_AFTER_MS) return false
        val tail = autoplayTail(p)
        val ownLeft = p.queue.size - tail - p.index - 1
        return ownLeft <= 1 && tail < LOW_WATER
    }

    private fun candidates(page: JsonObject?): List<RadioCandidate> =
        (page?.get("tracks") as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val track = try { JSON.decodeFromJsonElement(Track.serializer(), o) } catch (_: Exception) { return@mapNotNull null }
            RadioCandidate(track, (o["videoType"] as? JsonPrimitive)?.contentOrNull)
        }

    private fun seedArtistOf(page: JsonObject?, fallbackArtist: String): String {
        val seedObj = page?.get("seed") as? JsonObject
        val id = (seedObj?.get("artistId") as? JsonPrimitive)?.contentOrNull
        if (!id.isNullOrEmpty()) return id
        return TrackMatch.artistKey((seedObj?.get("artist") as? JsonPrimitive)?.contentOrNull ?: fallbackArtist)
    }

    private fun nextToken(page: JsonObject?): String? = (page?.get("next") as? JsonPrimitive)?.contentOrNull

    /** The next batch: the current radio first, then one other seed, then the Home feed. */
    private suspend fun fetchBatch(gen: Int): List<Track> {
        val p = player.state.value
        // Nothing already played this session, nothing already in the queue.
        val excludeIds = HashSet<String>(playedIds).also { it.addAll(blocked) }
        val excludeKeys = HashSet<String>(playedKeys).also { it.addAll(blockedKeys) }
        addKeys(p.queue, excludeIds, excludeKeys)
        if (settings.state.value.dontRepeatSuggestions) for (t in library.state.value.history) excludeIds.add(t.id)
        val limit = MAX_TAIL - autoplayTail(p)
        fun pick(tracks: List<RadioCandidate>, seedArtist: String? = null): List<Track> =
            TrackMatch.pickSuggestions(tracks, PickOptions(excludeIds, excludeKeys, seedArtist, limit))

        // 1. Continue the current radio, or start one from the newest queued song.
        val newest = p.queue.last()
        var s = seed
        if (s == null || token == null) { s = newest; seed = newest; token = null }
        _info.value = _info.value.copy(seedTitle = s.title)
        for (page in 0 until MAX_PAGES) {
            val res = source.radio(s.id, token)
            if (gen != generation) return emptyList()
            token = nextToken(res)
            if (res == null) break
            val picked = pick(candidates(res), seedArtistOf(res, s.artist))
            if (picked.isNotEmpty()) return picked
            if (token == null) break
        }

        // 2. One other seed: the song playing now.
        val cur = p.queue.getOrNull(p.index)
        if (cur != null && cur.id != s.id && isRadioSeed(cur.id)) {
            seed = cur
            _info.value = _info.value.copy(seedTitle = cur.title)
            val res = source.radio(cur.id, null)
            if (gen != generation) return emptyList()
            token = nextToken(res)
            val picked = if (res != null) pick(candidates(res), seedArtistOf(res, cur.artist)) else emptyList()
            if (picked.isNotEmpty()) return picked
        }

        // 3. Last resort, as AutoPlay worked before: something new from the Home feed.
        _info.value = _info.value.copy(seedTitle = null)
        val shelves = source.home()
        if (gen != generation) return emptyList()
        val pool = ArrayList<RadioCandidate>()
        for (shelf in shelves.orEmpty()) {
            val items = ((shelf as? JsonObject)?.get("items") as? JsonArray) ?: continue
            for (item in items) {
                val o = item as? JsonObject ?: continue
                if ((o["kind"] as? JsonPrimitive)?.contentOrNull != "track") continue
                val t = o["track"] as? JsonObject ?: continue
                val track = try { JSON.decodeFromJsonElement(Track.serializer(), t) } catch (_: Exception) { continue }
                pool.add(RadioCandidate(track, null))
            }
        }
        return pick(pool).take(10)
    }

    private fun refill() {
        if (inflight != null) return
        val gen = generation
        val job = scope.launch {
            _info.value = _info.value.copy(loading = true)
            try {
                val batch = fetchBatch(gen)
                if (gen != generation) return@launch
                if (batch.isNotEmpty()) {
                    failedAt = 0
                    player.appendAutoplay(batch)
                    return@launch
                }
                failedAt = now()
                giveUp()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gen == generation) { failedAt = now(); giveUp() }
            } finally {
                inflight = null
                _info.value = _info.value.copy(loading = false)
                // An answer dropped as stale left the new context without a refill.
                if (gen != generation && wantsMore()) refill()
            }
        }
        // On the immediate dispatcher a refill that needs no suspension has already finished: never keep a finished job as "in flight".
        if (job.isActive) inflight = job
    }

    /** Nothing to continue with: if the queue had already run out, stop there. */
    private fun giveUp() {
        _info.value = _info.value.copy(seedTitle = null)
        if (!player.state.value.awaitingAutoplay) return
        player.stopAwaiting()
        ui.toast("AutoPlay couldn't find more songs right now", ToastKind.INFO)
    }

    /** Start over: a new context, or AutoPlay switched off. */
    private fun reset() {
        generation += 1
        seed = null
        token = null
        failedAt = 0
        _info.value = _info.value.copy(seedTitle = null)
    }

    /** "Don't play this": remove a queued suggestion and keep it out for the session. */
    fun dontPlay(index: Int) {
        val track = player.state.value.queue.getOrNull(index) ?: return
        blocked.add(track.id)
        val key = TrackMatch.recordingKey(track.title, track.artist)
        if (key.isNotEmpty()) blockedKeys.add(key)
        player.removeAt(index)
    }

    /**
     * AutoPlay used to ship switched off, so existing installs carry "off" without having chosen it. The first time their queue
     * runs out, offer it once.
     */
    private fun maybeOffer() {
        if (settings.state.value.autoplay || offered() || room.inRoom()) return
        // Never take over a dialog the listener has open; ask at a later end instead.
        if (ui.state.value.dialog != null) return
        markOffered()
        ui.openDialog(DialogRequest(
            title = "Keep the music going?",
            body = "When your songs run out, AutoPlay keeps playing music like what you just heard. You can turn it off anytime in Settings.",
            confirmLabel = "Turn on AutoPlay",
            cancelLabel = "Not now",
            onConfirm = {
                settings.setAutoplay(true)
                // Pick up where the queue ended.
                player.next(false)
            },
        ))
    }

    private fun onPlayer(s: PlayerState, prev: PlayerState) {
        val cur = s.queue.getOrNull(s.index)
        if (cur != null && cur.id != prev.queue.getOrNull(prev.index)?.id) addKeys(listOf(cur), playedIds, playedKeys)
        if (s.contextId != lastContext) {
            lastContext = s.contextId
            reset()
        }
        if (s.repeat != prev.repeat && s.repeat != RepeatMode.OFF) {
            // Repeat loops the listener's songs; suggestions would loop with them.
            reset()
            val waiting = s.awaitingAutoplay
            player.dropAutoplay()
            // Repeat-all switched on while the queue had run out: loop it now.
            if (waiting && s.repeat == RepeatMode.ALL) player.next(false)
            return
        }
        // The queue ran out with AutoPlay off: a YouTube song played to the end and stopped (next() resets the position; a pause would keep it).
        if (prev.playing && !s.playing && s.error == null && s.position == 0.0 && prev.duration > 0 &&
            // Played to (nearly) the end — Skip Silence stops a few seconds early.
            prev.position >= prev.duration - 15 && s.queue.isNotEmpty() && s.index == s.queue.size - 1 && isRadioSeed(s.queue[s.index].id)
        ) maybeOffer()
        if (wantsMore()) refill()
    }

    /** Subscribes to the stores. Call once after they were read. */
    fun start() {
        if (started) return
        started = true
        // A saved queue may carry suggestions from before AutoPlay was switched off (or repeat on), for example from another device.
        if (!settings.state.value.autoplay || player.state.value.repeat != RepeatMode.OFF) player.dropAutoplay()
        scope.launch {
            var prev = player.state.value
            player.state.drop(1).collect { s -> val p = prev; prev = s; onPlayer(s, p) }
        }
        scope.launch {
            settings.state.map { it.autoplay }.distinctUntilChanged().drop(1).collect { on ->
                // Stores hydrate before this subscribes, so any change here is a choice (or a synced one): no offer to people who picked either way.
                markOffered()
                reset()
                if (!on) player.dropAutoplay() else if (wantsMore()) refill()
            }
        }
    }

    companion object {
        /** Refill when fewer suggestions than this are queued… */
        const val LOW_WATER = 5
        /** …up to this many. */
        const val MAX_TAIL = 25
        /** Radio pages to try per refill when filtering leaves nothing new. */
        const val MAX_PAGES = 3
        /** After a refill came back empty, wait before asking again (unless the queue ran out). */
        const val RETRY_AFTER_MS = 60_000L
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
