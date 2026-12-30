package com.blutheist.music.playback

import com.blutheist.music.data.DataFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Song covers of the connected accounts' lists (`sp:<id>`, `yt:<id>`), and whose account each service's were read from. */
@Serializable
data class AccountCoverSet(
    val owners: Map<String, String> = emptyMap(),
    val covers: Map<String, List<String>> = emptyMap(),
) {
    /** The covers of [ids], one list after another in turn, so a header shows songs from all of them. */
    fun of(service: String, ids: List<String>): List<String> = interleave(ids.map { covers["$service:$it"].orEmpty() })

    companion object {
        fun interleave(lists: List<List<String>>): List<String> {
            val out = LinkedHashSet<String>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (list in lists) list.getOrNull(i)?.let { out.add(it) }
            return out.toList()
        }
    }
}

/**
 * Feeds the floating poster headers. An account only names its lists (with a collage as the picture), so a few songs of
 * each are read for their own covers, once a session, and kept for the next start.
 */
class AccountCovers(
    private val files: DataFiles,
    private val scope: CoroutineScope,
    /** (service, list id) -> the covers of its first songs */
    private val read: suspend (String, String) -> List<String>,
) {
    private companion object {
        const val STORE = "account-covers"
        const val LISTS = 12
        const val PER_LIST = 16
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(AccountCoverSet())
    val state: StateFlow<AccountCoverSet> get() = _state
    private val line = Mutex()
    private var loaded = false
    private val asked = HashSet<String>()

    /** Reads what is missing for [ids] of the account [owner]. Safe to call whenever a header is shown. */
    fun fill(service: String, owner: String, ids: List<String>) {
        if (ids.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            line.withLock {
                load()
                if (_state.value.owners[service] != owner) {
                    // another account: its lists can carry the same ids (Liked Songs)
                    asked.removeAll { it.startsWith("$service:") }
                    _state.update { s ->
                        AccountCoverSet(s.owners + (service to owner), s.covers.filterKeys { !it.startsWith("$service:") })
                    }
                }
                for (id in ids.take(LISTS)) {
                    val key = "$service:$id"
                    if (!asked.add(key)) continue
                    try {
                        val found = read(service, id).filter { it.isNotEmpty() }.distinct().take(PER_LIST)
                        _state.update { it.copy(covers = it.covers + (key to found)) }
                        save()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // the covers kept from last time stay; the next start tries again
                    }
                }
            }
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            files.read(STORE)?.let { _state.value = json.decodeFromJsonElement(AccountCoverSet.serializer(), it) }
        } catch (_: Exception) { }
    }

    private suspend fun save() {
        try {
            files.write(STORE, json.encodeToJsonElement(AccountCoverSet.serializer(), _state.value))
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
}
