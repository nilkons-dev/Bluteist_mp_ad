package com.blutheist.music.playback

import com.blutheist.music.data.ImportSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SongMatchesTest {
    @Test fun failuresRetryThreeTimesAndAreNotRemembered() = runBlocking {
        var calls = 0
        val waits = ArrayList<Long>()
        val matches = SongMatches(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { _, _ -> calls++; error("offline") }, { waits.add(it) })
        val songs = listOf(ImportSong("a", "b"))
        assertEquals(listOf(MatchState.Failed), matches.states(songs, "").last())
        assertEquals(listOf(700L, 1400L, 2100L), waits)
        matches.states(songs, "").last()
        assertEquals(8, calls)
    }

    @Test fun answersAreRememberedForTheSession() = runBlocking {
        var calls = 0
        val matches = SongMatches(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { _, _ -> calls++; null })
        val songs = listOf(ImportSong("a", "b"))
        matches.states(songs, "").last()
        assertEquals(listOf(MatchState.Missing), matches.states(songs, "").last())
        assertEquals(1, calls)
    }
}
