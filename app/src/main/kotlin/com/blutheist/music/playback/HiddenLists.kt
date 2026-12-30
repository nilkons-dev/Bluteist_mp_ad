package com.blutheist.music.playback

import com.blutheist.music.data.DataFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Connected accounts' lists (`sp:<id>`, `yt:<id>`) taken off Your Library. They stay in the menu and on the account. */
class HiddenLists(private val files: DataFiles, private val scope: CoroutineScope) {
    private companion object { const val STORE = "hidden-account-lists" }
    private val line = Mutex()
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Set<String>> get() = _state

    private fun read(): Set<String> = try {
        (files.read(STORE) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    } catch (_: Exception) { emptySet() }

    fun hide(key: String) = change { it + key }
    fun show(key: String) = change { it - key }
    /** A disconnected account's choices are forgotten. */
    fun clear(service: String) = change { set -> set.filterNot { it.startsWith("$service:") }.toSet() }
    /** After a data reset: what is really stored. */
    fun reload() { _state.value = read() }

    private fun change(f: (Set<String>) -> Set<String>) {
        _state.update(f)
        scope.launch(Dispatchers.IO) {
            // the newest set wins, whichever write runs last
            line.withLock { try { files.write(STORE, JsonArray(_state.value.map { JsonPrimitive(it) })) } catch (_: Exception) { } }
        }
    }
}
