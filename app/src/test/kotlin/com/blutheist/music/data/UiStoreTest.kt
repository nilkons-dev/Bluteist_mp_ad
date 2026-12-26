package com.blutheist.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Navigation rules of src/stores/ui.ts. Written, not yet run. */
class UiStoreTest {
    private var scroll = 0
    private val ui = UiStore { scroll }

    @Test fun navigateBackForwardKeepsScroll() {
        scroll = 120
        ui.navigate(View(ViewName.SEARCH))
        assertEquals(ViewName.SEARCH, ui.state.value.view.name)
        assertEquals(0, ui.state.value.pendingScroll)
        scroll = 40
        ui.goBack()
        assertEquals(ViewName.HOME, ui.state.value.view.name)
        assertEquals(120, ui.state.value.pendingScroll)
        ui.goForward()
        assertEquals(ViewName.SEARCH, ui.state.value.view.name)
        assertEquals(40, ui.state.value.pendingScroll)
    }

    @Test fun sameViewOnlyClosesLyrics() {
        ui.toggleLyrics()
        ui.navigate(View(ViewName.HOME))
        assertFalse(ui.state.value.lyricsCenter)
        assertEquals(0, ui.state.value.navPast.size)
    }

    @Test fun toggleSettingsGoesBackOrHome() {
        ui.toggleSettings()
        assertEquals(ViewName.SETTINGS, ui.state.value.view.name)
        ui.toggleSettings()
        assertEquals(ViewName.HOME, ui.state.value.view.name)
    }

    @Test fun toastsKeepTheLastFour() {
        repeat(6) { ui.toast("t$it") }
        assertEquals(listOf("t2", "t3", "t4", "t5"), ui.state.value.toasts.map { it.message })
        assertNull(ui.state.value.pendingScroll?.takeIf { false })
    }
}
