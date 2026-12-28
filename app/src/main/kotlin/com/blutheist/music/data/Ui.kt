package com.blutheist.music.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Transient UI state: navigation, panels, toasts, context menu, dialogs (src/stores/ui.ts). Every field and action of the
 * original store, with the same rules (history capped, scroll remembered per entry, a lyrics overlay never keeps covering a
 * view the listener navigated to). Compose reads [state]; actions are the original's store actions.
 */
enum class ViewName(val id: String) {
    HOME("home"), EXPLORE("explore"), SEARCH("search"), LIBRARY("library"), PLAYLISTS("playlists"), PLAYLIST("playlist"),
    /** a folder of the listener's playlists (param: its id) */
    FOLDER("folder"),
    YTPLAYLIST("ytplaylist"), ALBUM("album"), ARTIST("artist"), DOWNLOADS("downloads"), LOCAL("local"), REPLAY("replay"),
    PODCAST("podcast"), PODCASTS("podcasts"), MOOD("mood"), SETTINGS("settings"),
    /** a playlist being imported */
    IMPORT("import"),
    /** the connected Spotify account's playlists; with a param, one of them (its id, or "liked") */
    SPOTIFY("spotify");

    companion object { fun of(id: String): ViewName? = values().firstOrNull { it.id == id } }
}

data class View(val name: ViewName, val param: String? = null)

/** One history slot: the view plus the content scroll it was left at. */
data class NavEntry(val view: View, val scroll: Int)

/** What a menu acts on (a song, a playlist, an album, an artist): drawn at its top, lit by its cover. */
data class MenuSubject(val title: String, val subtitle: String? = null, val thumb: String? = null, val round: Boolean = false)

data class MenuItem(
    val label: String? = null,
    /** a second line under the label; the row then shows its icon in a tile (the Create menu) */
    val note: String? = null,
    /** icon name (the UI maps it to a drawable) */
    val icon: String? = null,
    val iconClassName: String? = null,
    val danger: Boolean = false,
    val disabled: Boolean = false,
    /** one of a set of choices: true on the chosen one, false on the rest, null when not a choice */
    val checked: Boolean? = null,
    /** `checked` is this row's own on/off (a checkbox: several can be on) */
    val toggle: Boolean = false,
    val separatorBefore: Boolean = false,
    /** section label: a non-interactive caption */
    val header: Boolean = false,
    val subject: MenuSubject? = null,
    val children: List<MenuItem>? = null,
    val action: (() -> Unit)? = null,
)

data class ContextMenuState(
    val x: Float, val y: Float, val items: List<MenuItem>,
    /** treat y as the BOTTOM edge: the menu opens upward */
    val above: Boolean = false,
    /** treat x as the RIGHT edge */
    val alignRight: Boolean = false,
    val owner: String? = null,
)

enum class ToastKind { INFO, SUCCESS, ERROR, WARNING }

data class Toast(val id: Int, val message: String, val kind: ToastKind, /** ms before auto-dismiss (the Toasts layer owns the timer) */ val duration: Int)

/** A modal request: replaces prompt()/confirm() with the Blutheist dialog. */
data class DialogRequest(
    val title: String,
    val body: String? = null,
    /** when set, the dialog shows a text input pre-filled with this value */
    val initialValue: String? = null,
    val placeholder: String? = null,
    val confirmLabel: String? = null,
    val cancelLabel: String? = null,
    val danger: Boolean = false,
    /** only tells the user something: one button, no Cancel */
    val notice: Boolean = false,
    val multiline: Boolean = false,
    val onConfirm: (String) -> Unit,
)

enum class RightPanel { DETAILS, QUEUE, ROOM }
enum class Floating { EQ, ABOUT, AVATAR }

data class UiState(
    val view: View = View(ViewName.HOME),
    val navPast: List<NavEntry> = emptyList(),
    val navFuture: List<NavEntry> = emptyList(),
    /** Scroll offset to restore on the next back/forward render; consumed by the screen. */
    val pendingScroll: Int? = null,
    val searchQuery: String = "",
    val searchFilter: String = "all",
    val rightPanel: RightPanel = RightPanel.DETAILS,
    /** Synced lyrics rendered in the centre pane over the current view. */
    val lyricsCenter: Boolean = false,
    /** A floating window over the app (the equalizer, About, the profile picture); null when none is open. */
    val floating: Floating? = null,
    val nowPlayingOpen: Boolean = false,
    val osFullscreen: Boolean = false,
    val toasts: List<Toast> = emptyList(),
    val contextMenu: ContextMenuState? = null,
    val dialog: DialogRequest? = null,
    /** songs waiting for the "Add to playlists" picker (Track JSON) */
    val playlistPicker: List<kotlinx.serialization.json.JsonElement>? = null,
    /** Artwork URL the pointer is hovering: drives the middle panel's wash; null = at rest */
    val tintThumb: String? = null,
    /** Bumped by the TopBar refresh button: Home drops its caches and re-orchestrates the feed. */
    val homeReloadNonce: Int = 0,
    /** Bumped to re-run the CURRENT view's data lifecycle (the page remounts). */
    val viewReloadNonce: Int = 0,
)

class UiStore(
    /** scrollTop of the content scroller (App's #view-scroll); the nav stack reads it when a view is left */
    /** set by the screen that owns the scroller (the shell); 0 until then */
    var readViewScroll: () -> Int = { 0 },
) {
    /** Runs synchronously whenever the view object changes (zustand's subscribe): tab memory follows moves through it. */
    var onViewChange: ((prev: View, prevPast: List<NavEntry>) -> Unit)? = null
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> get() = _state
    private val lock = Any()
    private var toastSeq = 1

    private inline fun update(f: (UiState) -> UiState) = synchronized(lock) { set(f(_state.value)) }
    private fun set(next: UiState) {
        val prev = _state.value
        _state.value = next
        if (next.view !== prev.view) onViewChange?.invoke(prev.view, prev.navPast)
    }
    private fun get() = _state.value
    private fun sameView(a: View, b: View) = a.name == b.name && a.param == b.param

    fun navigate(view: View) = synchronized(lock) {
        com.blutheist.music.diag.DiagLog.log("open", "${view.name}") // DIAG
        val s = get()
        if (sameView(s.view, view)) {
            // Same destination, but a lyrics overlay may still be hiding it.
            if (s.lyricsCenter) set(s.copy(lyricsCenter = false))
            return@synchronized
        }
        // Any navigation reveals the clicked content; the wash hover dies with the pointer's card.
        set(s.copy(
            view = view,
            navPast = s.navPast.takeLast(40) + NavEntry(s.view, readViewScroll()),
            navFuture = emptyList(),
            lyricsCenter = false,
            tintThumb = null,
            // A new page opens at its top; only back/forward return to a left scroll.
            pendingScroll = 0,
        ))
    }

    /** Swap the current view in place, with no history step: a Settings category. */
    fun replaceView(view: View) = synchronized(lock) {
        val s = get()
        if (sameView(s.view, view)) return@synchronized
        set(s.copy(view = view, pendingScroll = 0, lyricsCenter = false, tintThumb = null))
    }

    /** Show Settings, on [section] when given. Already open: bring it into view without stacking a second entry. */
    fun openSettings(section: String? = null) {
        val view = get().view
        if (view.name != ViewName.SETTINGS) {
            navigate(View(ViewName.SETTINGS, section))
            return
        }
        update { it.copy(lyricsCenter = false) }
        if (section != null) replaceView(View(ViewName.SETTINGS, section))
    }

    /** The profile button: open Settings, or close it when it's what you're looking at (home when there's nowhere to go back to). */
    fun toggleSettings() {
        val s = get()
        if (s.view.name != ViewName.SETTINGS || s.lyricsCenter) { openSettings(); return }
        if (s.navPast.isNotEmpty()) goBack() else navigate(View(ViewName.HOME))
    }

    fun goBack() = synchronized(lock) {
        val s = get()
        val prev = s.navPast.lastOrNull() ?: return@synchronized
        set(s.copy(
            view = prev.view,
            navPast = s.navPast.dropLast(1),
            navFuture = listOf(NavEntry(s.view, readViewScroll())) + s.navFuture.take(40),
            pendingScroll = prev.scroll,
            lyricsCenter = false,
        ))
    }

    fun goForward() = synchronized(lock) {
        val s = get()
        val next = s.navFuture.firstOrNull() ?: return@synchronized
        set(s.copy(
            view = next.view,
            navPast = s.navPast + NavEntry(s.view, readViewScroll()),
            navFuture = s.navFuture.drop(1),
            pendingScroll = next.scroll,
            lyricsCenter = false,
        ))
    }

    /** A tab switch (mobile/tabMemory.ts `useUI.setState`): another history takes the screen. */
    fun restoreTab(view: View, past: List<NavEntry>, scroll: Int) = update {
        it.copy(view = view, navPast = past, navFuture = emptyList(), pendingScroll = scroll, lyricsCenter = false, tintThumb = null)
    }
    fun closeLyrics() = update { if (it.lyricsCenter) it.copy(lyricsCenter = false) else it }
    fun closeRightPanel() = update { it.copy(rightPanel = RightPanel.DETAILS) }

    fun setSearchQuery(q: String) = update { it.copy(searchQuery = q) }
    /** A filter flip replaces the result rows in place: hand the wash back to the playing track. */
    fun setSearchFilter(f: String) = update { it.copy(searchFilter = f, tintThumb = null) }
    fun toggleQueue() = update { it.copy(rightPanel = if (it.rightPanel == RightPanel.QUEUE) RightPanel.DETAILS else RightPanel.QUEUE) }
    fun toggleRoom() = update { it.copy(rightPanel = if (it.rightPanel == RightPanel.ROOM) RightPanel.DETAILS else RightPanel.ROOM) }
    /** An invite link opens the panel; unlike [toggleRoom] it never closes it. */
    fun openRoom() = update { it.copy(rightPanel = RightPanel.ROOM) }
    fun toggleLyrics() = update { it.copy(lyricsCenter = !it.lyricsCenter) }
    fun openFloating(kind: Floating) = update { it.copy(floating = kind) }
    fun closeFloating() = update { it.copy(floating = null) }
    fun toggleNowPlaying() = update { it.copy(nowPlayingOpen = !it.nowPlayingOpen) }
    fun setOsFullscreen(fs: Boolean) = update { it.copy(osFullscreen = fs) }
    fun closePanels() = update { it.copy(rightPanel = RightPanel.DETAILS, lyricsCenter = false, nowPlayingOpen = false) }

    fun toast(message: String, kind: ToastKind = ToastKind.INFO, duration: Int = 4600) = update {
        com.blutheist.music.diag.DiagLog.log("toast", "$kind $message") // DIAG
        // No self-removal timer here: the toast card runs the countdown so a press can pause it.
        it.copy(toasts = (it.toasts + Toast(toastSeq++, message, kind, duration)).takeLast(4))
    }
    fun dismissToast(id: Int) = update { it.copy(toasts = it.toasts.filter { t -> t.id != id }) }

    fun setTintThumb(url: String?) = update { if (it.tintThumb == url) it else it.copy(tintThumb = url) }

    fun openContextMenu(x: Float, y: Float, items: List<MenuItem>, above: Boolean = false, alignRight: Boolean = false, owner: String? = null) =
        update { it.copy(contextMenu = ContextMenuState(x, y, items, above, alignRight, owner)) }
    fun closeContextMenu() = update { it.copy(contextMenu = null) }
    fun openDialog(req: DialogRequest) = update { it.copy(dialog = req) }
    fun closeDialog() = update { it.copy(dialog = null) }
    fun openPlaylistPicker(tracks: List<kotlinx.serialization.json.JsonElement>) = update { it.copy(playlistPicker = tracks) }
    fun closePlaylistPicker() = update { it.copy(playlistPicker = null) }
    fun bumpHomeReload() = update { it.copy(homeReloadNonce = it.homeReloadNonce + 1) }
    fun bumpViewReload() = update { it.copy(viewReloadNonce = it.viewReloadNonce + 1) }
    fun clearPendingScroll() = update { if (it.pendingScroll != null) it.copy(pendingScroll = null) else it }
}
