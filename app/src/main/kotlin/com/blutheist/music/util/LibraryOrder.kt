package com.blutheist.music.util

/** Port of lib/libraryOrder.ts: the listener's own order of the Library's entries. */
object LibraryOrder {
    /** [saved] order first; an entry it does not know goes right after the one that precedes it in [defaults]. */
    fun arrange(defaults: List<String>, saved: List<String>): List<String> {
        val present = defaults.toHashSet()
        val placed = HashSet<String>()
        val out = ArrayList<String>()
        for (key in saved) if (key in present && placed.add(key)) out.add(key)
        var before: String? = null
        for (key in defaults) {
            if (placed.add(key)) out.add(if (before == null) 0 else out.indexOf(before) + 1, key)
            before = key
        }
        return out
    }

    /** [keys] with the one at [from] moved to [to] (both are indexes inside the list, as a drag gives them). */
    fun moveKey(keys: List<String>, from: Int, to: Int): List<String> {
        val out = keys.toMutableList()
        if (from !in out.indices) return out
        val key = out.removeAt(from)
        out.add(to.coerceIn(0, out.size), key)
        return out
    }
}
