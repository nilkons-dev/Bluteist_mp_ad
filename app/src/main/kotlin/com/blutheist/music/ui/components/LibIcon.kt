package com.blutheist.music.ui.components

import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

private const val HEART = "M24 40C10 30 6 22 6 16.5C6 11.5 10 8 14.5 8C18.5 8 22 10.5 24 14C26 10.5 29.5 8 33.5 8C38 8 42 11.5 42 16.5C42 22 38 30 24 40Z"
private const val FOLDER = "M6 15Q6 10 11 10H18L23 15H37Q42 15 42 20V34Q42 39 37 39H11Q6 39 6 34Z"
private const val SPOTIFY = "M12.438 1.009C6.368.769 1.251 5.494 1.008 11.565c-.24 6.07 4.485 11.186 10.556 11.426 6.07.242 11.185-4.484 11.427-10.554S18.507 1.251 12.438 1.009m4.644 16.114a.657.657 0 0 1-.897.246 13.2 13.2 0 0 0-4.71-1.602 13.2 13.2 0 0 0-4.968.242.658.658 0 0 1-.31-1.278 14.5 14.5 0 0 1 5.46-.265c1.837.257 3.579.851 5.177 1.76.315.178.425.58.246.896zm1.445-2.887a.853.853 0 0 1-1.158.344 16.2 16.2 0 0 0-5.475-1.797 16.2 16.2 0 0 0-5.758.219.855.855 0 0 1-1.018-.65.85.85 0 0 1 .65-1.018 17.9 17.9 0 0 1 6.362-.241 17.9 17.9 0 0 1 6.049 1.985c.415.224.57.743.344 1.158zm1.602-3.255a1.05 1.05 0 0 1-1.418.448 19.7 19.7 0 0 0-6.341-2.025 19.6 19.6 0 0 0-6.655.199 1.05 1.05 0 1 1-.417-2.06 21.7 21.7 0 0 1 7.364-.22 21.7 21.7 0 0 1 7.019 2.24c.515.268.715.903.448 1.418"

private fun parse(d: String) = PathParser().parsePathString(d).toPath()

private fun stroke(w: Float) = Stroke(w, cap = StrokeCap.Butt, join = StrokeJoin.Round)

private fun DrawScope.bar(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r))

/**
 * components/LibraryIcons.tsx `LibIcon` at rest (its stars are invisible until the row animates, step 5-13).
 * [kind]: liked, downloads, local, replay, playlist, folder. [cut] is `--lb-cut` (the note on the local
 * folder); it is only defined inside Your Library, so elsewhere the note does not show.
 */
@Composable
fun LibIcon(kind: String, size: Dp, color: Color, modifier: Modifier = Modifier, cut: Color? = null) {
    val path = remember(kind) {
        when (kind) {
            "liked" -> parse(HEART)
            "downloads" -> parse("M20 7H28V21H34.5L24 33L13.5 21H20Z")
            "playlist" -> parse("M30 29.5L42 35.5L30 41.5Z")
            else -> parse(FOLDER)
        }
    }
    val note = remember { parse("M24 31V22L30 20.5") }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 48f, pivot = Offset.Zero) {
            when (kind) {
                "liked" -> { drawPath(path, color); drawPath(path, color, style = stroke(2f)) }
                "downloads" -> { drawPath(path, color); drawPath(path, color, style = stroke(2f)); bar(color, 9f, 37f, 30f, 4.5f, 2.25f) }
                "replay" -> { bar(color, 8f, 26f, 9f, 13f, 3f); bar(color, 19.5f, 13f, 9f, 26f, 3f); bar(color, 31f, 20f, 9f, 19f, 3f) }
                "playlist" -> {
                    bar(color, 8f, 9f, 32f, 6f, 3f); bar(color, 8f, 20f, 32f, 6f, 3f); bar(color, 8f, 31f, 16f, 6f, 3f)
                    drawPath(path, color); drawPath(path, color, style = stroke(2f))
                }
                else -> {
                    drawPath(path, color)
                    if (kind == "local" && cut != null) {
                        drawCircle(cut, 3f, Offset(21f, 31f))
                        drawPath(note, cut, style = Stroke(2.4f, cap = StrokeCap.Round))
                    }
                }
            }
        }
    }
}

/** components/SpotifyIcon.tsx, in Spotify's green. */
@Composable
fun SpotifyIcon(size: Dp, modifier: Modifier = Modifier) {
    val path = remember { parse(SPOTIFY) }
    Canvas(modifier.size(size)) { scale(this.size.width / 24f, pivot = Offset.Zero) { drawPath(path, Color(0xFF1ED760)) } }
}

/** The red YouTube Music circle: a white ring around a play triangle (drawn on a 1932-unit square). */
@Composable
fun YtMusicIcon(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val u = this.size.width / 1932f
        drawCircle(Color(0xFFFF0000), 966f * u)
        drawCircle(Color.White, 483f * u, style = Stroke(44f * u))
        drawPath(
            Path().apply { moveTo(790f * u, 714f * u); lineTo(1218f * u, 955f * u); lineTo(790f * u, 1218f * u); close() },
            Color.White,
        )
    }
}
