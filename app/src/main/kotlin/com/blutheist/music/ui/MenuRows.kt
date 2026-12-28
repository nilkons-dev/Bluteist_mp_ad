package com.blutheist.music.ui

/** One drawn entry of a menu list; [index] is the item's place in the list it came from. */
sealed interface MenuEntry {
    val index: Int
    data class Line(override val index: Int) : MenuEntry
    data class Caption(override val index: Int) : MenuEntry
    data class Row(override val index: Int) : MenuEntry
}

/**
 * ContextMenu.tsx `rows`: items in order with captions and the hairlines between groups — never one
 * first, never two together (a subject brings its own). Subjects are drawn by the menu, at its top.
 */
fun <T> menuEntries(
    items: List<T>,
    isSubject: (T) -> Boolean,
    separatorBefore: (T) -> Boolean,
    isHeader: (T) -> Boolean,
    afterSubject: Boolean,
): List<MenuEntry> {
    val out = ArrayList<MenuEntry>()
    var any = afterSubject
    var lastWasLine = afterSubject
    items.forEachIndexed { i, item ->
        if (isSubject(item)) return@forEachIndexed
        if (separatorBefore(item) && any && !lastWasLine) out += MenuEntry.Line(i)
        out += if (isHeader(item)) MenuEntry.Caption(i) else MenuEntry.Row(i)
        any = true
        lastWasLine = false
    }
    return out
}
