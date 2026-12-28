package com.blutheist.music.ui.settings

import androidx.compose.ui.unit.IntRect
import com.blutheist.music.AppContainer
import com.blutheist.music.data.LoudnessLevel
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.Settings
import com.blutheist.music.data.SettingsLabels
import com.blutheist.music.data.StreamQuality
import com.blutheist.music.data.ThemeMode
import com.blutheist.music.lyrics.LyricsText
import com.blutheist.music.ui.components.EqualizerBoard

// The rows of each category (PlaybackPane, SoundPane, LyricsPane, DisplayPane). The desktop-only groups
// (close to tray, output device, now playing, player bar) are hidden on a phone in the original too.

private const val THEME_MENU = "settings-theme"

private val THEME_LABEL = mapOf(ThemeMode.SYSTEM to "System default", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")

fun settingGroups(container: AppContainer, id: String, s: Settings, density: Float, pickers: DataPickers, library: LibraryActions): List<SetGroup> = when (id) {
    "playback" -> playback(container, s)
    "sound" -> sound(container, s)
    "lyrics" -> lyrics(container, s)
    "display" -> display(container, s, density)
    "account" -> accountGroups(container, s, density)
    "data" -> dataGroups(container, pickers)
    "library" -> libraryGroups(container, s, library)
    else -> emptyList()
}

/** A picker's list, right-aligned under its value; the same tap closes an open one. */
internal fun <T> toggleMenu(container: AppContainer, owner: String, at: IntRect, density: Float, order: List<T>, name: (T) -> String, current: T, pick: (T) -> Unit) {
    val ui = container.ui
    if (ui.state.value.contextMenu?.owner == owner) {
        ui.closeContextMenu()
        return
    }
    val items = order.map { MenuItem(label = name(it), checked = it == current, action = { pick(it) }) }
    ui.openContextMenu(at.right / density, at.bottom / density + 6f, items, alignRight = true, owner = owner)
}

private fun playback(container: AppContainer, s: Settings): List<SetGroup> {
    val set = container.settings
    val fade = SettingsModel.fade(s.crossfadeSeconds, s.smartFade)
    val speed = SettingsModel.speed(s.playbackSpeed)
    val low = if (s.smartFade) "Auto" else "Off"
    return listOf(
        SetGroup(
            "Transitions",
            rows = listOf(
                SetRow(
                    "Activity", "Crossfade", "Blend the end of one track into the next", words = "$fade $low 12s",
                    control = { Reading(fade, listOf("Auto", "12s")) },
                    body = { Range("Crossfade", fade, 0.0, 12.0, 1.0, s.crossfadeSeconds, set::setCrossfadeSeconds, low to "12s", major = 3.0) },
                ),
                SetRow(
                    "Sparkles", "Automix",
                    if (s.smartFade) "Blends where the music really ends and lines up beats when tempos match" else "Off: blends use the crossfade length above",
                    toggle = Flip(s.smartFade, set::setSmartFade),
                ),
                SetRow("VolumeX", "Skip silence", "Skip the silence at the start and end of songs", toggle = Flip(s.skipSilence, set::setSkipSilence)),
            ),
        ),
        SetGroup(
            "Suggestions",
            rows = listOf(
                SetRow("Infinity", "Autoplay", "When your songs run out, keep playing music like them", toggle = Flip(s.autoplay, set::setAutoplay)),
                SetRow(
                    "Repeat2", "Don't repeat suggestions", "Keep recently played tracks out of the home feed",
                    toggle = Flip(s.dontRepeatSuggestions, set::setDontRepeatSuggestions),
                ),
            ),
        ),
        SetGroup(
            "Speed",
            rows = listOf(
                SetRow(
                    "Gauge", "Playback speed", "Pitch-preserving tempo for everything you play", words = "$speed 0.5x 2x",
                    control = { Reading(speed, listOf("1.75x")) },
                    body = { Range("Playback speed", speed, 0.5, 2.0, 0.05, s.playbackSpeed, set::setPlaybackSpeed, "0.5x" to "2x", major = 0.25, origin = 1.0) },
                ),
            ),
        ),
    )
}

private fun sound(container: AppContainer, s: Settings): List<SetGroup> {
    val set = container.settings
    fun stream(q: StreamQuality) = SettingsLabels.streamQuality.getValue(q)
    fun loud(l: LoudnessLevel) = SettingsLabels.loudness.getValue(l)
    return listOf(
        SetGroup(
            "Streaming",
            rows = listOf(
                SetRow(
                    "Wifi", "Streaming quality", "The highest quality Blutheist streams", words = SettingsLabels.streamQuality.values.joinToString(" "),
                    body = { Choice("Streaming quality", s.streamingQuality, StreamQuality.entries, ::stream, set::setStreamingQuality) },
                ),
            ),
        ),
        SetGroup(
            "Loudness",
            rows = listOf(
                SetRow(
                    "Volume2", "Volume leveling", "Bring every song to a similar loudness", words = SettingsLabels.loudness.values.joinToString(" "),
                    body = { Choice("Volume leveling", s.loudnessLevel, LoudnessLevel.entries, ::loud, set::setLoudnessLevel) },
                ),
            ),
        ),
        SetGroup(
            "Opening",
            rows = listOf(
                SetRow(
                    "Clapperboard", "Launch sound", "The soft spatial sound under the opening animation (best on headphones). On by default",
                    toggle = Flip(s.introSound, set::setIntroSound),
                ),
            ),
        ),
        SetGroup(
            "Equalizer",
            rows = listOf(
                SetRow(
                    "SlidersVertical", "Equalizer", "Shape the sound with 10 bands",
                    toggle = Flip(s.eqEnabled, set::setEqEnabled), wide = { EqualizerBoard(container) },
                ),
            ),
        ),
    )
}

private fun lyrics(container: AppContainer, s: Settings): List<SetGroup> {
    val set = container.settings
    val off = !s.syncedLyrics
    val shift = LyricsText.describeShift(s.lyricsOffset)
    return listOf(
        SetGroup(
            note = if (off) "Blur, romanized lyrics and timing work while synced lyrics are on." else null,
            rows = listOf(
                SetRow("ListMusic", "Synced lyrics", "Highlight the current line and auto-scroll", toggle = Flip(s.syncedLyrics, set::setSyncedLyrics)),
                SetRow(
                    "Droplets", "Blur unfocused lyrics", "Keep the spotlight on the current line",
                    toggle = Flip(s.blurUnfocusedLyrics, set::setBlurUnfocusedLyrics, enabled = !off),
                ),
                SetRow(
                    "Languages", "Romanized lyrics", "Show a Latin-letters reading under lyrics in other scripts, like Hindi, Telugu or Korean",
                    toggle = Flip(s.romanizeLyrics, set::setRomanizeLyrics, enabled = !off),
                ),
                SetRow(
                    "Timer", "Lyrics timing", "On this device, for headphones that lag. [ and ] adjust one song while lyrics are open",
                    words = "$shift 3 s earlier 3 s later", disabled = off,
                    control = { Reading(shift, listOf("2.75 s earlier")) },
                    body = {
                        Range(
                            "Lyrics timing", shift, -3.0, 3.0, 0.25, s.lyricsOffset, set::setLyricsOffset, "3 s earlier" to "3 s later",
                            major = 1.0, origin = 0.0, enabled = !off,
                        )
                    },
                ),
            ),
        ),
    )
}

private fun display(container: AppContainer, s: Settings, density: Float): List<SetGroup> {
    val set = container.settings
    val theme = THEME_LABEL.getValue(s.themeMode)
    return listOf(
        SetGroup(
            "Appearance", note = "System default follows your phone: dark when it is in dark mode, light when it is in light mode.",
            rows = listOf(
                SetRow(
                    "Sparkles", "Theme", if (s.themeMode == ThemeMode.SYSTEM) "Following your phone" else "Chosen by you", words = theme,
                    control = { PickValue(theme) },
                    onClick = { at -> toggleMenu(container, THEME_MENU, at, density, ThemeMode.entries, { THEME_LABEL.getValue(it) }, s.themeMode, set::setThemeMode) },
                ).also { it.menuOwner = THEME_MENU },
            ),
        ),
        SetGroup(
            "Motion and glass",
            rows = listOf(
                SetRow("AppWindow", "Reduce animation", "Cut crossfades and motion through the app", toggle = Flip(s.reduceAnimation, set::setReduceAnimation)),
                SetRow("Droplets", "Reduce dynamic blur", "Fill glass surfaces solid instead of blurring", toggle = Flip(s.reduceDynamicBlur, set::setReduceDynamicBlur)),
                SetRow(
                    "Sparkles", "Liquid glass",
                    if (s.reduceDynamicBlur) "Off while dynamic blur is reduced" else "Refractive glass on the floating chrome",
                    toggle = Flip(s.liquidGlass, set::setLiquidGlass, enabled = !s.reduceDynamicBlur),
                ),
            ),
        ),
    )
}
