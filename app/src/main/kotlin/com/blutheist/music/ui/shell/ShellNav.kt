package com.blutheist.music.ui.shell

import com.blutheist.music.data.NavEntry
import com.blutheist.music.data.UiStore
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Tab memory joined to the UI store (installTabMemory). One per process. */
class ShellNav(private val ui: UiStore) {
    private val _tab = MutableStateFlow(Tab.HOME)
    val tab: StateFlow<Tab> get() = _tab
    val mobile = MobileUiStore()

    private val host = object : TabHost<View, NavEntry> {
        override val view get() = ui.state.value.view
        override val past get() = ui.state.value.navPast
        override val lyricsCenter get() = ui.state.value.lyricsCenter
        override fun scroll() = ui.readViewScroll()
        override fun closeLyrics() = ui.closeLyrics()
        override fun navigate(view: View) { ui.navigate(view) }
        override fun restore(view: View, past: List<NavEntry>, scroll: Int) = ui.restoreTab(view, past, scroll)
    }

    val memory = TabMemory(
        host,
        root = { tab -> View(ViewName.of(tab.name.lowercase())!!) },
        viewName = { it.name.id },
        viewParam = { it.param },
        onTab = { _tab.value = it },
    )

    private var opened = false
    /** true the first time only (the web app's mount effect) */
    fun takeFirstOpen(): Boolean = !opened.also { opened = true }

    init {
        ui.onViewChange = { prev, past -> memory.onViewChanged(prev, past) }
    }
}
