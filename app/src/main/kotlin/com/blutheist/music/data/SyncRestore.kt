package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Cloud restore → live stores (src/lib/syncRestore.ts). Only the stores the restore replaced re-read their files: the
 * player (queue, position) and the other stores are left alone.
 */
class SyncRestore(private val stores: Map<String, () -> Unit>) {
    private var appliedSeq = 0
    private val _statsVersion = MutableStateFlow(0)

    /** Bumps when Replay's history was restored: anything caching a stats summary reads it again. */
    val statsVersion: StateFlow<Int> = _statsVersion

    @Synchronized
    fun apply(names: List<String>, seq: Int) {
        if (seq <= appliedSeq) return
        appliedSeq = seq
        if ("listening-history" in names) _statsVersion.update { it + 1 }
        for (name in names) runQuietly { stores[name]?.invoke() }
    }
}
