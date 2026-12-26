package com.blutheist.music.ui.shell

/** mobile/preboot.ts `handleBack`: the topmost layer closes first. */
enum class BackStep {
    FOLDER_BROWSER, DIALOG, CONTEXT_MENU, PLAYLIST_PICKER, FLOATING, DRAWER, RIGHT_PANEL, NOW_PLAYING, LYRICS, INPUT,
    HISTORY, /** the Home tab if elsewhere, else minimise */ TAB_ROOT,
}

fun backStep(
    folderBrowser: Boolean, dialog: Boolean, contextMenu: Boolean, picker: Boolean, floating: Boolean, drawer: Boolean,
    rightPanel: Boolean, nowPlaying: Boolean, lyrics: Boolean, input: Boolean, history: Boolean,
): BackStep = when {
    folderBrowser -> BackStep.FOLDER_BROWSER
    dialog -> BackStep.DIALOG
    contextMenu -> BackStep.CONTEXT_MENU
    picker -> BackStep.PLAYLIST_PICKER
    floating -> BackStep.FLOATING
    drawer -> BackStep.DRAWER
    rightPanel -> BackStep.RIGHT_PANEL
    nowPlaying -> BackStep.NOW_PLAYING
    lyrics -> BackStep.LYRICS
    input -> BackStep.INPUT
    history -> BackStep.HISTORY
    else -> BackStep.TAB_ROOT
}
