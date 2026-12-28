package com.blutheist.music.ui.library

import java.text.Collator
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalListingTest {
    private val songs = listOf(
        LocalSong("1", "Zebra", "Bob", "Road", 0, null), LocalSong("2", "apple", "alice", "Road", 0, "a"),
        LocalSong("3", "Mango", "alice", "Sea", 0, "b"), LocalSong("4", "Apple Pie", "Bob", "Road", 0, "c"),
        LocalSong("5", "kite", "Cara", "", 0, null), LocalSong("6", "Road Home", "alice", "Road", 0, null),
    )

    @Test
    fun matchesTheOriginal() {
        val order = Collator.getInstance(Locale.US)
        val lines = javaClass.getResource("/locallist_golden.tsv")!!.readText().lines().filter { it.isNotEmpty() }
        for (line in lines) {
            val f = line.split('\t')
            val got = when (f[0]) {
                "list" -> LocalListing.list(songs, f[1], f[2], f[3], LocalSort.valueOf(f[4].uppercase()), order).joinToString(",") { it.id }
                "albums" -> LocalListing.albums(songs, order).joinToString(";") { "${it.name}/${it.artist}/${it.count}/${it.art ?: "-"}" }
                "artists" -> LocalListing.artists(songs, order).joinToString(";") { "${it.name}/${it.count}/${it.art ?: "-"}" }
                else -> LocalListing.leftOut(
                    f[1].split(',').filter { it.isNotEmpty() }.map { it.substringBefore(':') to it.substringAfter(':').toInt() },
                ) ?: "-"
            }
            assertEquals(line, f.last(), got)
        }
    }
}
