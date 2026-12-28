package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import android.content.Context
import com.blutheist.music.backend.Track
import com.blutheist.music.util.AvatarChoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Who has which picture; kept on this device (original: localStorage `blutheist.avatars`). A profile with none gets a random built-in, once. */
class AvatarStore(private val ctx: Context, private val rand: () -> Double = Math::random) {
    private val prefs get() = ctx.getSharedPreferences("blutheist", Context.MODE_PRIVATE)
    private val _choices = MutableStateFlow(load())
    val choices: StateFlow<Map<String, String>> = _choices

    private fun load(): Map<String, String> = try {
        val o = Json.parseToJsonElement(prefs.getString("blutheist.avatars", "{}") ?: "{}") as? JsonObject
        o?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { AvatarChoices.isChoice(it) }?.let { k to it } }?.toMap() ?: emptyMap()
    } catch (_: Exception) { emptyMap() }

    private fun save(m: Map<String, String>) {
        _choices.value = m
        runQuietly { prefs.edit().putString("blutheist.avatars", JsonObject(m.mapValues { JsonPrimitive(it.value) }).toString()).apply() }
    }

    /** Gives a profile a random picture if it has none. */
    fun ensure(key: String) { if (_choices.value[key] == null) save(_choices.value + (key to AvatarChoices.random(rand))) }
    fun set(key: String, choice: String) { if (AvatarChoices.isChoice(choice)) save(_choices.value + (key to choice)) }
}

/** The signed-in profile (src/lib/session.ts): mode, ids and names. The real answer comes from the auth service. */
@Serializable
data class SessionInfo(
    val mode: String? = null, // "guest" | "account"
    val userId: String? = null,
    val username: String? = null,
    /** What people see (Rooms, the avatar). The username shows only in Settings. */
    val displayName: String? = null,
    /** Offered as the display name on the sign-up screens: a guest's own, or a new Google account's. */
    val suggestedDisplayName: String? = null,
    val freshInstall: Boolean = false,
    /** Fresh Google sign-in still using the auto-generated username. */
    val needsUsername: Boolean = false,
    /** True only when this call CREATED the account (sign-up, or a first-ever Google sign-in): a guest's data migrates up into a new account, never into an existing one. */
    val isNewAccount: Boolean = false,
)

/** The name shown for this person: their display name, else (an account without one yet) their username. */
fun shownName(s: SessionInfo): String? = s.displayName?.trim()?.ifEmpty { null } ?: if (s.mode == "account") s.username?.trim()?.ifEmpty { null } else null

/**
 * The last known signed-in state is kept on the device so the first screen draws at once as the person it last knew
 * (original: localStorage `blutheist.sessionSnap`); the auth service's answer, a moment later, only corrects it.
 */
class SessionStore(private val ctx: Context) {
    private val prefs get() = ctx.getSharedPreferences("blutheist", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val snap: SessionInfo? = readSnap()
    private val _info = MutableStateFlow(snap ?: SessionInfo())
    val info: StateFlow<SessionInfo> = _info
    private val _loaded = MutableStateFlow(snap != null)
    val loaded: StateFlow<Boolean> = _loaded

    private fun readSnap(): SessionInfo? = try {
        val o = prefs.getString("blutheist.sessionSnap", null)?.let { json.decodeFromString(SessionInfo.serializer(), it) }
        if (o == null || (o.mode != "guest" && o.mode != "account") || o.freshInstall || o.needsUsername) null
        else SessionInfo(o.mode, o.userId, o.username, o.displayName)
    } catch (_: Exception) { null }

    private fun writeSnap(i: SessionInfo?) = runCatching {
        if (i != null && (i.mode == "guest" || i.mode == "account") && !i.freshInstall && !i.needsUsername) {
            prefs.edit().putString("blutheist.sessionSnap", json.encodeToString(SessionInfo.serializer(), SessionInfo(i.mode, i.userId, i.username, i.displayName))).apply()
        } else prefs.edit().remove("blutheist.sessionSnap").apply()
    }

    /** Apply the auth service's answer ([info] null = it could not say: keep whatever was last known). */
    fun update(info: SessionInfo?) {
        if (info == null) { _loaded.value = true; return }
        writeSnap(info)
        _info.value = info
        _loaded.value = true
    }
}

/** What you opened from search lately — songs, artists, albums, playlists — newest first, on this device only (src/stores/recentItems.ts). */
@Serializable
data class RecentItem(
    val kind: String, // song | artist | album | playlist
    val id: String,
    val title: String,
    val subtitle: String = "",
    val thumb: String = "",
    /** only for kind == "song" */
    val track: Track? = null,
)

@Serializable data class RecentItemsState(val items: List<RecentItem> = emptyList())

class RecentItemsStore(files: DataFiles, scope: CoroutineScope) :
    DocStore<RecentItemsState>(files, scope, "recent-items", 0, RecentItemsState.serializer(), RecentItemsState()) {
    companion object { const val KEEP = 30 }

    fun hydrate() = hydrate(RecentItemsState())

    private fun same(a: RecentItem, kind: String, id: String) = a.kind == kind && a.id == id

    fun add(item: RecentItem) = synchronized(lock) { commit(RecentItemsState((listOf(item) + flow.value.items.filter { !same(it, item.kind, item.id) }).take(KEEP))) }
    fun remove(kind: String, id: String) = synchronized(lock) { commit(RecentItemsState(flow.value.items.filter { !same(it, kind, id) })) }
    fun clear() = synchronized(lock) { commit(RecentItemsState()) }
}

/**
 * The room the listener is in, as the room service last told it (lib/rooms keeps it current): a store of its own so the
 * player, the audio engine and AutoPlay can ask "in a room?" without depending on the room logic.
 */
@Serializable
data class RoomView(
    val state: JsonObject? = null,
    /** the signed-in user's id */
    val me: String? = null,
    /** server clock − this device's clock, ms */
    val offsetMs: Double = 0.0,
    /** why the last room action failed, or why the room ended ("You were removed from the room") */
    val problem: String? = null,
)

/** Why this device stopped on its own while a room plays on: until the listener presses play, or for one song it can't play. */
sealed class LocalStop {
    object UntilPlay : LocalStop()
    data class UntilNextSong(val song: String) : LocalStop()
}

class RoomStore {
    private val _view = MutableStateFlow(RoomView())
    val view: StateFlow<RoomView> = _view
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    @Volatile private var stopping: LocalStop? = null

    fun setView(v: RoomView) { _view.value = v }
    fun setBusy(b: Boolean) { _busy.value = b }
    fun inRoom(): Boolean = _view.value.state != null

    /** A stop only this device makes: in a room it stays here, and the room plays on. */
    fun stopHere(why: LocalStop, change: () -> Unit) {
        stopping = why
        try { change() } finally { stopping = null }
    }

    fun stoppingHere(): LocalStop? = stopping
}
