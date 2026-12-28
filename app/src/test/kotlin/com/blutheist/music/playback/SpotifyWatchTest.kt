package com.blutheist.music.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyWatchTest {
    @Test fun gapAndConnection() {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        var t = 100_000L; var on = false; var reads = 0
        val w = SpotifyWatch(scope, { t }, { on }, {}, { reads++ }, { awaitCancellation() })
        w.start(); assertEquals(1, reads)
        t += 20_000; w.whenConnected(); assertEquals(1, reads)
        on = true; w.whenConnected(); assertEquals(2, reads)
        t += 14_999; w.whenConnected(); assertEquals(2, reads)
        w.onOnline(); assertEquals(3, reads)
        scope.cancel()
    }

    @Test fun backsOffSixTimes() {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val waits = ArrayList<Long>(); var reads = 0
        val w = SpotifyWatch(scope, { 0L }, { false }, {}, { reads++; error("down") }, { if (it == SpotifyWatch.EVERY_MS) awaitCancellation() else waits.add(it) })
        w.start()
        assertEquals(7, reads)
        assertEquals(listOf(1600L, 3200L, 6400L, 12800L, 15000L, 15000L), waits)
        scope.cancel()
    }
}
