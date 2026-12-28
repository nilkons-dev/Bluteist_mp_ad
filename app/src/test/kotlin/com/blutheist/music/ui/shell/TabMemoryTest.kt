package com.blutheist.music.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class TabMemoryTest {
    private data class V(val name: String, val param: String? = null) {
        override fun toString() = if (param == null) name else "$name:$param"
    }
    private data class E(val view: V, val scroll: Int)

    /** UiStore's history rules, without its Android-side types. */
    private class Host : TabHost<V, E> {
        override var view = V("home")
        override var past = emptyList<E>()
        override var lyricsCenter = false
        var pending: Int? = null
        var at = 0
        var changed: (V, List<E>) -> Unit = { _, _ -> }
        private fun moved(prev: V, prevPast: List<E>) { if (prev !== view) changed(prev, prevPast) }
        override fun scroll() = at
        override fun closeLyrics() { lyricsCenter = false }
        override fun navigate(view: V) {
            if (this.view == view) { lyricsCenter = false; return }
            val p = this.view; val h = past
            past = past.takeLast(40) + E(p, at); this.view = view; lyricsCenter = false; pending = 0
            moved(p, h)
        }
        fun back() {
            val e = past.last(); val p = view; val h = past
            view = e.view; past = past.dropLast(1); pending = e.scroll; lyricsCenter = false
            moved(p, h)
        }
        override fun restore(view: V, past: List<E>, scroll: Int) {
            this.view = view; this.past = past; pending = scroll; lyricsCenter = false
        }
    }

    @Test fun matchesTheOriginal() {
        val host = Host()
        val memory = TabMemory<V, E>(host, { V(it.name.lowercase()) }, { it.name }, { it.param })
        host.changed = memory::onViewChanged
        val lines = javaClass.getResource("/tabmemory_golden.tsv")!!.readText().trimEnd('\n').split('\n')
        lines.forEachIndexed { i, line ->
            val want = line.split('\t')
            val op = want[0].split(' ')
            when (op[0]) {
                "t" -> memory.switchTab(Tab.valueOf(op[1].uppercase()))
                "n" -> host.navigate(V(op[1], op.getOrNull(2)))
                "b" -> if (host.past.isNotEmpty()) host.back() else memory.backToHomeTab()
                "s" -> host.at = op[1].toInt()
                "l" -> host.lyricsCenter = true
            }
            val got = listOf(
                want[0], memory.tab.name.lowercase(), host.view.toString(), host.past.joinToString(",") { "${it.view}@${it.scroll}" },
                host.pending?.toString() ?: "-", if (host.lyricsCenter) "1" else "0",
            )
            assertEquals("row $i", want, got)
        }
    }

    @Test fun backClosesTheTopLayerFirst() {
        fun step(dialog: Boolean = false, drawer: Boolean = false, history: Boolean = false) =
            backStep(false, dialog, false, false, false, drawer, false, false, false, false, history)
        assertEquals(BackStep.DIALOG, step(dialog = true, drawer = true, history = true))
        assertEquals(BackStep.DRAWER, step(drawer = true, history = true))
        assertEquals(BackStep.HISTORY, step(history = true))
        assertEquals(BackStep.TAB_ROOT, step())
    }
}
