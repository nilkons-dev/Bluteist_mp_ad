package com.blutheist.music.audio

import com.blutheist.music.backend.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AnalysisQueueTest {
    private fun t(id: String, d: Int = 200) = Track(id = id, title = id, artist = "a", duration = d)
    private fun result(head: Double) = TrackAnalysis(head, 0.0, -14.0, null, null, null)

    @Test fun unknownOrHugeLengthIsSkippedWithoutRunning() = runBlocking {
        val runs = AtomicInteger()
        val q = AnalysisQueue({ runs.incrementAndGet(); result(1.0) })
        assertNull(q.analyse(t("a", 0))); assertNull(q.analyse(t("a", 9))); assertNull(q.analyse(t("a", 1201)))
        assertEquals(0, runs.get())
    }

    @Test fun resultIsCachedAndPeekable() = runBlocking {
        val runs = AtomicInteger()
        val q = AnalysisQueue({ runs.incrementAndGet(); result(2.0) })
        assertNull(q.peek("a"))
        assertEquals(2.0, q.analyse(t("a"))!!.head, 0.0)
        assertEquals(2.0, q.analyse(t("a"))!!.head, 0.0)
        assertNotNull(q.peek("a")); assertEquals(1, runs.get())
    }

    @Test fun failureIsNotCached() = runBlocking {
        val runs = AtomicInteger()
        val q = AnalysisQueue({ if (runs.incrementAndGet() == 1) throw IllegalStateException("x") else result(3.0) })
        assertNull(q.analyse(t("a")))
        assertEquals(3.0, q.analyse(t("a"))!!.head, 0.0)
    }

    @Test fun concurrentCallersShareOneRun() = runBlocking {
        val runs = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val q = AnalysisQueue({ runs.incrementAndGet(); gate.await(); result(4.0) })
        val a = async { q.analyse(t("a")) }; val b = async { q.analyse(t("a")) }
        delay(50); gate.complete(Unit)
        assertEquals(4.0, a.await()!!.head, 0.0); assertEquals(4.0, b.await()!!.head, 0.0); assertEquals(1, runs.get())
    }

    @Test fun onlyNewestThreeWait() = runBlocking {
        val gate = CompletableDeferred<Unit>(); val ran = java.util.Collections.synchronizedList(ArrayList<String>())
        val q = AnalysisQueue({ ran.add(it.id); gate.await(); result(1.0) })
        val first = async { q.analyse(t("run")) }
        delay(100) // "run" is now running; the next ones wait
        val w = listOf("w1", "w2", "w3", "w4").map { id -> async { q.analyse(t(id)) } }
        delay(100); gate.complete(Unit)
        assertNull(w[0].await()) // oldest waiting dropped
        listOf(1, 2, 3).forEach { assertNotNull(w[it].await()) }
        assertNotNull(first.await())
        assertEquals(listOf("run", "w2", "w3", "w4"), ran.toList())
    }

    @Test fun nativeArrayMapsNaNToNull() {
        val a = MediaAnalyser.fromNative(doubleArrayOf(0.5, 1.0, Double.NaN, 12.0, 120.0, 3.5, Double.NaN, Double.NaN))
        assertNull(a.lufs); assertEquals(12.0, a.onset!!, 0.0); assertEquals(120.0, a.intro!!.bpm, 0.0); assertNull(a.outro)
    }

    @Test fun resamplerAveragesAndKeepsLength() {
        val out = ArrayList<Float>(); val r = BoxResampler(44100, 22050) { out.add(it) }
        for (i in 0 until 1000) r.push(if (i % 2 == 0) 1f else -1f)
        assertEquals(500, out.size); out.forEach { assertEquals(0f, it, 1e-6f) }
        val o2 = ArrayList<Float>(); val r2 = BoxResampler(48000, 22050) { o2.add(it) }
        for (i in 0 until 48000) r2.push(0.5f)
        assertEquals(22050, o2.size); o2.forEach { assertEquals(0.5f, it, 1e-5f) }
    }
}
