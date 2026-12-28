package com.blutheist.music.ui.search

/** views/SearchView.tsx `searchSections`, on the two things it looks at: a row's kind and a browse row's type. */
object SearchSections {
    /** Section titles in order, each with the indexes of its rows; other tabs are one untitled section. */
    fun of(kinds: List<Pair<String, String?>>, filter: String): List<Pair<String, List<Int>>> {
        if (filter != "all") return listOf("" to kinds.indices.toList())
        fun browse(type: String) = kinds.indices.filter { kinds[it].first == "browse" && kinds[it].second == type }
        return listOf(
            "Songs" to kinds.indices.filter { kinds[it].first == "track" },
            "Artists" to browse("artist"),
            "Albums" to browse("album"),
            "Playlists" to browse("playlist"),
            "More" to browse("other"),
        ).filter { it.second.isNotEmpty() }
    }
}
