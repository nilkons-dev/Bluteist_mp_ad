package com.blutheist.music.ui.replay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import com.blutheist.music.AppContainer
import com.blutheist.music.replay.ReplayFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val NEUTRAL = listOf(Color(0xFF3C3C40), Color(0xFF28282C))

/** `useCoverColors`: a cover's two colours (`--rp-a`, `--rp-b`) made poster-bright; neutral until they're read. */
@Composable
internal fun replayColors(container: AppContainer, url: String?): List<Color> {
    val colors by produceState(NEUTRAL, url) {
        val found = url?.takeIf { it.isNotEmpty() }?.let { container.ambient.extract(it) }
        value = if (found == null) {
            NEUTRAL
        } else {
            withContext(Dispatchers.Default) {
                fun vivid(argb: Int, minS: Double, l: Double): Color {
                    val triplet = "${(argb shr 16) and 0xFF} ${(argb shr 8) and 0xFF} ${argb and 0xFF}"
                    val (r, g, b) = ReplayFormat.vividRgb(triplet, minS, l).split(' ').map { it.toInt() }
                    return Color(r, g, b)
                }
                listOf(vivid(found.primary, 0.5, 0.36), vivid(found.secondary, 0.55, 0.48))
            }
        }
    }
    return colors
}
