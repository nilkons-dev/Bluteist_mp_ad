package com.blutheist.music.ui.intro

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/** Where the intro's logo and wordmark land (`data-intro-mark` / `data-intro-word`), in window pixels. */
class IntroTargets {
    var mark by mutableStateOf(Rect.Zero)
    var word by mutableStateOf(Rect.Zero)
    /** True while the flying copies are on their way: the app's own stay hidden. */
    var hidden by mutableStateOf(false)
}

val LocalIntroTargets = staticCompositionLocalOf<IntroTargets?> { null }
