package com.blutheist.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Design tokens, copied 1:1 from the WebView app (tailwind.config.js + :root / [data-theme="light"] in index.css).
 * Nothing here is a new design decision; if a value differs from the web app it is a bug.
 */
data class BlutheistColors(
    val accent: Color, val base: Color, val surface: Color, val panel: Color, val elevated: Color,
    val primary: Color, val onPrimary: Color,
    val inkHi: Color, val ink: Color, val inkDim: Color, val inkFaint: Color, val inkGhost: Color,
    val ambient0: Color, val ambient1: Color,
    val shell: Color, val drawer: Color, val sheet: Color, val mini: Color,
    val tint: Color,              // --tw : colour of faint overlays
    val pageBg: Color, val pageOn: Color,   // --page-bg / --page-on : album, artist and playlist heroes
    val hairlineAlpha: Float, val hairlineStrongAlpha: Float, val selectedTintAlpha: Float,
)

private fun rgb(r: Int, g: Int, b: Int, a: Float = 1f) = Color(r / 255f, g / 255f, b / 255f, a)

val DarkColors = BlutheistColors(
    accent = rgb(255, 255, 255), base = rgb(0, 0, 0), surface = rgb(13, 13, 15), panel = rgb(28, 28, 30),
    elevated = rgb(44, 44, 46), primary = rgb(255, 255, 255), onPrimary = rgb(0, 0, 0),
    inkHi = rgb(255, 255, 255), ink = rgb(255, 255, 255, 0.92f), inkDim = rgb(142, 142, 147),
    inkFaint = rgb(255, 255, 255, 0.55f), inkGhost = rgb(255, 255, 255, 0.34f),
    ambient0 = rgb(60, 60, 64), ambient1 = rgb(40, 40, 44),
    shell = rgb(0, 0, 0), drawer = rgb(14, 14, 16), sheet = rgb(18, 18, 20), mini = rgb(30, 30, 33),
    tint = rgb(255, 255, 255), pageBg = rgb(13, 13, 15), pageOn = rgb(255, 255, 255), hairlineAlpha = 0.10f, hairlineStrongAlpha = 0.15f, selectedTintAlpha = 0.14f,
)

val LightColors = BlutheistColors(
    accent = rgb(17, 17, 19), base = rgb(250, 247, 240), surface = rgb(246, 242, 234), panel = rgb(255, 253, 248),
    elevated = rgb(255, 254, 250), primary = rgb(17, 17, 19), onPrimary = rgb(255, 253, 248),
    inkHi = rgb(17, 17, 19), ink = rgb(32, 32, 34, 0.92f), inkDim = rgb(99, 96, 90),
    inkFaint = rgb(70, 68, 63, 0.55f), inkGhost = rgb(70, 68, 63, 0.34f),
    ambient0 = rgb(232, 226, 212), ambient1 = rgb(244, 240, 230),
    shell = rgb(250, 247, 240), drawer = rgb(250, 247, 240), sheet = rgb(255, 253, 248), mini = rgb(255, 253, 248),
    tint = rgb(0, 0, 0), pageBg = rgb(250, 247, 240), pageOn = rgb(17, 17, 19), hairlineAlpha = 0.10f, hairlineStrongAlpha = 0.16f, selectedTintAlpha = 0.14f,
)

/** Radii: rows 8 · cards/artwork 12 · hero 18 · floating panels 20 · modals 24 (tailwind.config.js header). */
object Radii {
    val row = RoundedCornerShape(8.dp)
    val card = RoundedCornerShape(12.dp)
    val hero = RoundedCornerShape(18.dp)
    val floating = RoundedCornerShape(20.dp)
    val modal = RoundedCornerShape(24.dp)
}

/** Keyframe easings from tailwind.config.js (animation block); durations live next to each animation in Motion.kt. */
object Easing {
    val popIn = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)     // pop-in 0.22s, slide-up 0.28s, slide-in-right 0.24s
    val menuIn = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)     // menu-in 0.18s
    val meshIn = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)      // mesh-in 0.9s
}
