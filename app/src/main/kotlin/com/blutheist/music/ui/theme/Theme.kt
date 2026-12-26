package com.blutheist.music.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/** The classes the web app put on <html> (App.tsx useAppearance), as one value. */
@Immutable
data class Appearance(
    val dark: Boolean = true,
    val reduceMotion: Boolean = false,
    val reduceBlur: Boolean = false,
    val liquidGlass: Boolean = true,
)

val LocalColors = staticCompositionLocalOf { DarkColors }
val LocalAppearance = staticCompositionLocalOf { Appearance() }

@Composable
fun BlutheistTheme(appearance: Appearance, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        LocalColors provides if (appearance.dark) DarkColors else LightColors,
        content = content,
    )
}
