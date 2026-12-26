package com.blutheist.music.backend

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PriorityOrderTest {
    private val engine = LyricsEngine()
    private fun line(t: Double = 1.0) = LyricLine(t, "x")
    private fun synced(source: String, word: Boolean = false) = ProviderResult(source, word, listOf(line()))
    private fun plain(source: String) = ProviderResult(source, false, emptyList(), "words")

    private fun run(starts: List<suspend () -> ProviderResult?>, lazy: List<Boolean> = starts.map { false }, word: Boolean = false, ceiling: Long = 5000) =
        runBlocking { engine.takeInPriorityOrder(starts, lazy, word, ceiling).pick }

    @Test fun higherSourceWinsEvenWhenALowerOneFinishesFirst() {
        val pick = run(listOf({ delay(150); synced("high") }, { synced("low") }))
        assertEquals("high", pick?.source)
    }

    @Test fun wordSyncedBeatsLineSyncedWhenPrioritised() {
        val pick = run(listOf({ synced("line") }, { synced("word", word = true) }), word = true)
        assertEquals("word", pick?.source)
    }

    @Test fun firstTimedAnswerWinsWhenWordSyncIsNotPrioritised() {
        val pick = run(listOf({ synced("line") }, { synced("word", word = true) }), word = false)
        assertEquals("line", pick?.source)
    }

    @Test fun lazySourceIsOnlyAskedWhenNothingAnswered() {
        var asked = false
        val pick = run(listOf({ synced("a") }, { asked = true; plain("lazy") }), lazy = listOf(false, true))
        assertEquals("a", pick?.source)
        assertEquals(false, asked)
        val only = run(listOf({ null }, { plain("lazy") }), lazy = listOf(false, true))
        assertEquals("lazy", only?.source)
    }

    @Test fun plainAnswerIsTheFallbackBehindTimedOnes() {
        val pick = run(listOf({ plain("plain") }, { synced("timed") }))
        assertEquals("timed", pick?.source)
    }

    @Test fun failingSourceIsSkipped() {
        val pick = run(listOf({ error("boom") }, { synced("ok") }))
        assertEquals("ok", pick?.source)
    }

    @Test fun ceilingStopsWaitingOnASlowSource() {
        val pick = run(listOf({ delay(60_000); synced("slow") }, { synced("fast") }), ceiling = 200)
        assertEquals("fast", pick?.source)
    }

    @Test fun nothingAnsweredIsNull() {
        assertNull(run(listOf({ null }, { null })))
    }
}
