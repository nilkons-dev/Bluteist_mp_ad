package com.blutheist.music.covers

/** lib/playlistCovers.ts: the playlist's own picture, the artist's photo, or up to four distinct song covers. */
fun playlistCovers(cover: String?, artistThumb: String?, thumbs: List<String?>): List<String> {
    if (!cover.isNullOrEmpty()) return listOf(cover)
    if (!artistThumb.isNullOrEmpty()) return listOf(artistThumb)
    val out = LinkedHashSet<String>()
    for (t in thumbs) {
        if (!t.isNullOrEmpty()) out.add(t)
        if (out.size == 4) break
    }
    return out.toList()
}
