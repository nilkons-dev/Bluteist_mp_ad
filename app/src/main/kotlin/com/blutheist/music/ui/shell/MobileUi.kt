package com.blutheist.music.ui.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** mobile/mobileUi.ts: phone-only UI state. */
data class MobileUiState(
    val drawerOpen: Boolean = false,
    val searchFocused: Boolean = false,
    /** the song whose mini player the user pulled away */
    val miniHiddenFor: String? = null,
    /** a page asked for the search field; it takes the focus once and clears this */
    val searchWanted: Boolean = false,
)

class MobileUiStore {
    private val _state = MutableStateFlow(MobileUiState())
    val state: StateFlow<MobileUiState> get() = _state
    fun setDrawer(open: Boolean) = _state.update { it.copy(drawerOpen = open) }
    fun setSearchFocused(v: Boolean) = _state.update { it.copy(searchFocused = v) }
    fun wantSearch(v: Boolean) = _state.update { it.copy(searchWanted = v) }
    fun hideMini(trackId: String) = _state.update { it.copy(miniHiddenFor = trackId) }
    fun showMini() = _state.update { it.copy(miniHiddenFor = null) }
}
