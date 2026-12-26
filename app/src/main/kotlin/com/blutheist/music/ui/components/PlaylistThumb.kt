package com.blutheist.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blutheist.music.ui.theme.LocalColors

/** components/PlaylistThumb.tsx: one cover, two side by side, one tall beside two, or a 2×2; a note tile when empty. */
@Composable
fun PlaylistThumb(covers: List<String>, size: Dp, round: Dp, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(round)
    val gap = Arrangement.spacedBy(1.dp)
    Box(modifier.size(size).clip(shape).background(c.panel)) {
        @Composable
        fun art(i: Int, m: Modifier) = Artwork(covers[i], m, radius = 0.dp)
        when (minOf(covers.size, 4)) {
            0 -> CoverPlaceholder(Modifier.fillMaxSize(), 0.dp)
            1 -> art(0, Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize(), gap) { art(0, Modifier.weight(1f).fillMaxHeight()); art(1, Modifier.weight(1f).fillMaxHeight()) }
            3 -> Row(Modifier.fillMaxSize(), gap) {
                art(0, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), gap) { art(1, Modifier.weight(1f).fillMaxWidth()); art(2, Modifier.weight(1f).fillMaxWidth()) }
            }
            else -> Column(Modifier.fillMaxSize(), gap) {
                for (row in 0..1) Row(Modifier.weight(1f).fillMaxWidth(), gap) {
                    for (col in 0..1) art(row * 2 + col, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        Box(Modifier.fillMaxSize().border(1.dp, c.tint.copy(alpha = 0.15f), shape))
    }
}
