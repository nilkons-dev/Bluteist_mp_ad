package com.blutheist.music.ui.shell

/** mobile/tabMemory.ts: each bottom tab remembers the album / playlist that was open in it. Pure; golden-tested. */
enum class Tab { HOME, LOCAL, SEARCH, LIBRARY }

/** What tab memory needs from the UI store. */
interface TabHost<V, E> {
    val view: V
    val past: List<E>
    val lyricsCenter: Boolean
    /** scrollTop of the content scroller */
    fun scroll(): Int
    fun closeLyrics()
    fun navigate(view: V)
    fun restore(view: V, past: List<E>, scroll: Int)
}

class TabMemory<V, E>(
    private val host: TabHost<V, E>,
    private val root: (Tab) -> V,
    private val viewName: (V) -> String,
    private val viewParam: (V) -> String?,
    /** told whenever the highlighted tab changes */
    private val onTab: (Tab) -> Unit = {},
) {
    private class Snapshot<V, E>(val view: V, val past: List<E>, val scroll: Int)

    private val saved = HashMap<Tab, Snapshot<V, E>>()
    private var switching = false

    var tab: Tab = Tab.HOME
        private set(value) {
            field = value
            onTab(value)
        }

    private fun tabOfRoot(name: String): Tab? = Tab.values().firstOrNull { it.name.lowercase() == name }

    private fun remember(tab: Tab, view: V, past: List<E>) {
        if (viewName(view) in REMEMBERED && viewParam(view) != null) saved[tab] = Snapshot(view, past, host.scroll())
        else saved.remove(tab)
    }

    /** The bottom bar's tap. */
    fun switchTab(to: Tab) {
        val current = tab
        if (host.lyricsCenter) host.closeLyrics()
        if (to == current) {
            // A second tap: this tab's first page (nothing to do when already there).
            saved.remove(to)
            val view = host.view
            if (viewName(view) != viewName(root(to)) || viewParam(view) != null) host.navigate(root(to))
            return
        }
        remember(current, host.view, host.past)
        val back = saved[to]
        switching = true
        tab = to
        host.restore(back?.view ?: root(to), back?.past ?: emptyList(), back?.scroll ?: 0)
        switching = false
    }

    /** Back at a tab's first page: Home first. false = already there, so the app minimises. */
    fun backToHomeTab(): Boolean {
        if (tab == Tab.HOME) return false
        switchTab(Tab.HOME)
        return true
    }

    /** Follows moves that did not come through the bar (the menu opening Local music, Back, ...). */
    fun onViewChanged(prevView: V, prevPast: List<E>) {
        if (switching) return
        val view = host.view
        val landed = tabOfRoot(viewName(view))
        val current = tab
        if (landed == null || landed == current || viewParam(view) != null) return
        remember(current, prevView, prevPast)
        saved.remove(landed)
        tab = landed
    }

    private companion object {
        val REMEMBERED = setOf("album", "playlist", "ytplaylist", "folder", "spotify", "ytmusic")
    }
}
