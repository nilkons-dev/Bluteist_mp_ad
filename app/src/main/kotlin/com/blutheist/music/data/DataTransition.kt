package com.blutheist.music.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest
import java.util.UUID

/**
 * Account ownership of the on-disk stores (electron/data-transition.ts): which account the files in `data/` belong to, and what
 * happens to them when the account changes. The account-bound stores are archived per owner (`owner-<sha256>-<name>`); a late
 * write from a document opened under the previous owner is saved for that owner, never discarded or assigned to the new one.
 * All account switches, cloud operations and writes share one queue ([serialize]).
 *
 * [syncedStores] = `SYNCED_STORES` (library, settings, recent-searches, listening-signals, listening-history,
 * artist-meta-cache); [deviceSettingsFields] = `DEVICE_SETTINGS_FIELDS` (sync-merge.ts), which stay on the device when the
 * settings of another account are loaded.
 */
class DataTransition(
    private val files: DataFiles,
    syncedStores: Collection<String> = DEFAULT_SYNCED,
    private val deviceSettingsFields: List<String> = DEFAULT_DEVICE_FIELDS,
) {
    companion object {
        val DEFAULT_SYNCED = listOf("library", "settings", "recent-searches", "listening-signals", "listening-history", "artist-meta-cache")
        val DEFAULT_DEVICE_FIELDS = listOf("downloadDir", "localMusicFolder", "audioSinkId", "lyricsOffset", "closeToTray", "discordEnabled", "discordAppId", "discordShowPaused")
    }

    // The listening journal and Home engagement are personal but device-only: they switch with the account, never sync.
    private val accountStores: Set<String> = (syncedStores + listOf("player", "artist-meta-cache", "listen-journal", "home-engagement")).toSet()
    @Volatile private var owner = "guest"
    @Volatile private var generation = UUID.randomUUID().toString()
    private val documents = HashMap<String, String>()
    private val queue = Mutex()

    /** All account switches, cloud operations and renderer writes share this queue (FIFO). */
    suspend fun <T> serialize(work: suspend () -> T): T = queue.withLock { work() }

    /** Wait for accepted work. Stop producers first. */
    suspend fun drain() { queue.withLock { } }

    private fun archive(identity: String, name: String): String {
        val hex = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return "owner-$hex-$name"
    }

    private fun str(el: JsonElement?, key: String): String? = ((el as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    fun initializeOwner() {
        val saved = str(files.read("data-owner"), "owner")
        val profile = files.read("profile")
        val profileOwner = if (str(profile, "mode") == "account") str(profile, "userId") else null
        val meta = str(files.read("sync-meta"), "lastUserId")
        owner = saved ?: profileOwner ?: meta ?: "guest"
    }

    fun documentScope(): String = synchronized(documents) {
        val token = "$generation:${UUID.randomUUID()}"
        documents[token] = owner
        token
    }

    private fun documentOwner(token: String): String = synchronized(documents) {
        val identity = documents[token]
        if (identity == null || !token.startsWith("$generation:")) throw IllegalStateException("App data was reset. Reload this document before editing.")
        identity
    }

    fun readForDocument(name: String, token: String): JsonElement? {
        val identity = documentOwner(token)
        return files.read(if (name in accountStores && identity != owner) archive(identity, name) else name)
    }

    /** A late write is saved for its original account, never discarded or assigned to the new one. Returns whether it hit the live file. */
    suspend fun writeForDocument(name: String, data: JsonElement?, token: String): Boolean {
        val identity = documentOwner(token)
        val current = name !in accountStores || identity == owner
        files.write(if (current) name else archive(identity, name), data)
        return current
    }

    fun isCurrentDocument(token: String): Boolean = try { documentOwner(token) == owner } catch (_: Exception) { false }

    fun currentOwner(): String = owner

    suspend fun changeOwner(next: String, migrateGuest: Boolean) {
        if (next == owner) return
        val previous = owner
        if (previous == "guest" && migrateGuest) {
            synchronized(documents) { for (e in documents.entries) if (e.value == previous) e.setValue(next) }
        } else {
            for (name in accountStores) {
                val local = files.read(name)
                files.write(archive(previous, name), local)
                val saved = files.read(archive(next, name))
                var value: JsonElement? = saved
                val localState = ((local as? JsonObject)?.get("state") as? JsonObject)
                val savedState = ((saved as? JsonObject)?.get("state") as? JsonObject) ?: JsonObject(emptyMap())
                if (name == "library") {
                    val downloads = localState?.get("downloads") ?: JsonObject(emptyMap())
                    value = JsonObject(mapOf("state" to JsonObject(savedState + ("downloads" to downloads)), "version" to JsonPrimitive(1)))
                }
                if (name == "settings") {
                    val device = deviceSettingsFields.mapNotNull { k -> localState?.get(k)?.let { k to it } }.toMap()
                    value = JsonObject(mapOf("state" to JsonObject(savedState + device), "version" to ((saved as? JsonObject)?.get("version") ?: JsonPrimitive(0))))
                }
                files.write(name, value)
            }
        }
        owner = next
        files.write("data-owner", JsonObject(mapOf("owner" to JsonPrimitive(owner))))
    }

    fun invalidateResetDocuments() {
        synchronized(documents) {
            generation = UUID.randomUUID().toString()
            documents.clear()
            owner = "guest"
        }
    }
}
