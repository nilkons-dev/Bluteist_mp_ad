package com.blutheist.music.data

import com.blutheist.music.recs.Recs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A backup that can't be restored; [message] is the text shown to the listener. */
class BackupException(message: String) : Exception(message)

/**
 * Backup export / import (electron/backup.ts): one JSON document the listener saves anywhere and restores later —
 * `{ app: "bytune", version: 1, exportedAt, settings, library, player, recentSearches, listening }` (the same format as the
 * mobile and desktop apps, so a backup moves between them). The document transforms (whitelisted settings, device-local paths
 * kept, envelopes checked) are Rust (native/src/backup.rs, golden-tested); this class is the files.
 *
 * Included: settings (minus device-local ones), the library, the player queue, recent searches and every listening-history bucket.
 * Excluded on purpose: the YouTube account and Spotify sessions (secrets), the approved-folder list and the local-library index.
 * Restore replaces, never merges: a backup never doubles plays or mixes configs.
 */
class Backup(
    private val files: DataFiles,
    private val stats: Stats,
    private val transition: DataTransition,
    /** The sync engine learns a synced store changed (`sync.noteLocalWrite`). */
    private val noteLocalWrite: (String) -> Unit = {},
    /** Called after a restore: stores re-read their files (the original's renderer reloads). */
    private val onRestored: suspend () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val MAX_BACKUP_BYTES = 64L * 1024 * 1024
        const val FILE_NAME_PREFIX = "blutheist-backup-"
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class) // prettyPrintIndent
    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun iso(t: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))

    /** The suggested file name for the save picker. */
    fun suggestedName(): String = FILE_NAME_PREFIX + iso(now()).substring(0, 10) + ".json"

    /** The backup document, as the text to write to the file the listener picked. */
    fun exportText(): String {
        val t = now()
        val doc = buildJsonObject {
            put("app", "bytune")
            put("version", 1)
            put("exportedAt", iso(t))
            // Stores live on disk as `{ state, version }` envelopes; the backup carries portable shapes.
            put("settings", Recs.backupSettingsTo(files.read("settings")))
            put("library", files.read("library") ?: JsonNull)
            put("player", files.read("player") ?: JsonNull)
            put("recentSearches", Recs.backupSearchesTo(files.read("recent-searches")))
            put("listening", JsonArray(stats.exportAll()))
        }
        return pretty.encodeToString(JsonElement.serializer(), doc)
    }

    /** Restores a backup from its text; returns how many months of listening it held. Throws [BackupException] with the shown message. */
    suspend fun import(text: String, sizeBytes: Long = text.length.toLong()): Int {
        if (sizeBytes > MAX_BACKUP_BYTES) throw BackupException("That backup file is too large to import")
        val raw = try { Json.parseToJsonElement(text) } catch (_: Exception) { throw BackupException("That doesn't look like a Blutheist backup") }
        // The write section is serialized with account switches, resets and store writes (the picker and the parse stay outside,
        // so browsing for a file never holds the queue).
        return transition.serialize {
            // Re-read inside the queue, so a queued write's outcome is the base, not a snapshot from before.
            val prep = Recs.backupPrepare(raw, files.read("settings"))
            (prep["error"] as? JsonPrimitive)?.contentOrNull?.let { throw BackupException(it) }
            files.write("settings", prep["settings"])
            noteLocalWrite("settings")
            prep["library"]?.let { files.write("library", it); noteLocalWrite("library") }
            prep["player"]?.let { files.write("player", it) }
            // An absent field leaves the local store untouched.
            prep["recentSearches"]?.let { files.write("recent-searches", it); noteLocalWrite("recent-searches") }
            val months = (prep["months"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            (prep["listening"] as? JsonArray)?.let { stats.importAll(it) }
            onRestored()
            months
        }
    }
}
