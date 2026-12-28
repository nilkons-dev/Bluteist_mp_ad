package com.blutheist.music.ui.library

/* The pure parts of views/LocalMusicView.tsx: search, filters, sort, the Albums and Artists tabs and the left-out line. */

data class LocalSong(val id: String, val title: String, val artist: String, val album: String, val mtime: Long, val art: String?)

data class LocalAlbum(val name: String, val artist: String, val count: Int, val art: String?)

data class LocalArtist(val name: String, val count: Int, val art: String?)

enum class LocalSort { TITLE, ARTIST }

object LocalListing {
    /** The `key` under which a download counts as already on the phone. */
    fun songKey(title: String, artist: String): String = "$title|$artist".lowercase()

    fun list(
        songs: List<LocalSong>, query: String, album: String?, artist: String?, sort: LocalSort,
        order: Comparator<in String>,
    ): List<LocalSong> {
        val needle = query.trim().lowercase()
        var out = songs
        if (needle.isNotEmpty()) out = out.filter {
            needle in it.title.lowercase() || needle in it.artist.lowercase() || needle in it.album.lowercase()
        }
        if (!album.isNullOrEmpty()) out = out.filter { it.album == album }
        if (!artist.isNullOrEmpty()) out = out.filter { it.artist == artist }
        return out.sortedWith { a, b ->
            if (sort == LocalSort.TITLE) order.compare(a.title, b.title)
            else order.compare(a.artist, b.artist).let { if (it != 0) it else order.compare(a.title, b.title) }
        }
    }

    fun albums(songs: List<LocalSong>, order: Comparator<in String>): List<LocalAlbum> {
        val map = LinkedHashMap<String, LocalAlbum>()
        for (t in songs) {
            val key = "${t.album}|${t.artist}"
            val cur = map[key] ?: LocalAlbum(t.album, t.artist, 0, t.art)
            map[key] = cur.copy(count = cur.count + 1, art = if (cur.art.isNullOrEmpty()) t.art else cur.art)
        }
        return map.values.sortedWith { a, b -> order.compare(a.name, b.name) }
    }

    fun artists(songs: List<LocalSong>, order: Comparator<in String>): List<LocalArtist> {
        val map = LinkedHashMap<String, LocalArtist>()
        for (t in songs) {
            val cur = map[t.artist] ?: LocalArtist(t.artist, 0, t.art)
            map[t.artist] = cur.copy(count = cur.count + 1, art = if (cur.art.isNullOrEmpty()) t.art else cur.art)
        }
        return map.values.sortedWith { a, b -> order.compare(a.name, b.name) }
    }

    /** "3 files left out: Blutheist can't play WMA or ALAC files." */
    fun leftOut(formats: List<Pair<String, Int>>): String? {
        val n = formats.sumOf { it.second }
        if (n == 0) return null
        val names = formats.map { it.first }
        val list = if (names.size > 1) "${names.dropLast(1).joinToString(", ")} or ${names.last()}" else names[0]
        return "$n file${if (n == 1) "" else "s"} left out: Blutheist can't play $list files."
    }
}
