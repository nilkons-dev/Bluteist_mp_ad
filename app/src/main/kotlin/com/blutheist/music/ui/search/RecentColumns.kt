package com.blutheist.music.ui.search

/** `.platform-android .ro-rows` / `.rs-rows` (mobile.css): which entries stack in each swipeable column. */
object RecentColumns {
    /** One or two share a single row; from the third the first four fill 1 2 / 3 4, older ones go two per column. */
    fun of(count: Int): List<List<Int>> {
        if (count <= 2) return (0 until count).map { listOf(it) }
        val head = listOf(listOf(0, 2), listOf(1, 3).filter { it < count })
        return head + (4 until count step 2).map { i -> listOf(i, i + 1).filter { it < count } }
    }
}
