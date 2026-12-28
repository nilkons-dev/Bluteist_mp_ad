package com.blutheist.music.ui

/** Pure parts of HomeView.tsx, QuickPicks.tsx and YouMayLike.tsx. */
object HomeMath {
    const val QUICK_PICKS = 48
    const val PER_ROW = 10

    fun greeting(hour: Int): String = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }

    /** `buildQuickPicks`: the engine's song rows, then other sections' songs, then the starter pool; unique, no episodes. */
    fun <T> quickPicks(rows: List<T>, others: List<T>, starter: List<T>, id: (T) -> String, episode: (T) -> Boolean): List<T> {
        val out = ArrayList<T>()
        val seen = HashSet<String>()
        for (list in listOf(rows, others, starter)) for (t in list) {
            val key = id(t)
            if (key.isEmpty() || episode(t) || out.size >= QUICK_PICKS || !seen.add(key)) continue
            out += t
        }
        return out
    }

    /** `YouMayLike`: ten per row, nothing Quick picks shows or an earlier row had; rows under four are dropped. */
    fun <T> mayLikeRows(rows: List<List<T>>, skip: Collection<String>, id: (T) -> String): List<Pair<Int, List<T>>> {
        val seen = HashSet(skip)
        val out = ArrayList<Pair<Int, List<T>>>()
        rows.forEachIndexed { n, row ->
            val tracks = ArrayList<T>()
            for (t in row) {
                if (!seen.add(id(t))) continue
                tracks += t
                if (tracks.size == PER_ROW) break
            }
            if (tracks.size >= 4) out += n to tracks
        }
        return out
    }
}
