package com.blutheist.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.DownloadStatus
import com.blutheist.music.data.Floating
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

/** `.m-player-actions`: Download (with its progress) and Equalizer. */
@Composable
fun PlayerChips(container: AppContainer, track: Track, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val library = container.library.state.collectAsStateWithLifecycle()
    val status by remember(track.id) { derivedStateOf { library.value.downloads[track.id]?.status } }
    val pct by remember(track.id) { derivedStateOf { PlayerMath.downloadPercent(library.value.downloads[track.id]?.progress ?: 0.0) } }
    val downloading = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
    val text = TextStyle(color = c.inkHi, fontSize = 13.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val fill = if (downloading) {
            val done = if (light) Color.Black.copy(alpha = 0.3f) else c.tint.copy(alpha = 0.28f)
            val rest = if (light) Color.Black.copy(alpha = 0.13f) else c.tint.copy(alpha = 0.1f)
            val at = pct / 100f
            Brush.horizontalGradient(0f to done, at to done, at to rest, 1f to rest)
        } else {
            SolidColor(if (light) Color.Black.copy(alpha = 0.13f) else c.tint.copy(alpha = 0.1f))
        }
        Chip(if (downloading) "Downloading $pct%" else "Download", fill, light, Modifier.weight(1f), { container.downloadFlow.startDownload(track) }) {
            when {
                status == DownloadStatus.DONE -> LucideIcon("Check", 18.dp, c.inkHi)
                downloading -> Canvas(Modifier.size(18.dp)) {
                    // conic ring: a 3.75 dp band between radius 5.25 and 9
                    val band = 3.75.dp.toPx()
                    val corner = Offset(band / 2f, band / 2f)
                    val box = Size(size.width - band, size.height - band)
                    drawArc(c.tint.copy(alpha = 0.25f), 0f, 360f, false, corner, box, style = Stroke(band))
                    drawArc(c.inkHi, -90f, 3.6f * pct, false, corner, box, style = Stroke(band))
                }
                else -> LucideIcon("Download", 18.dp, c.inkHi)
            }
            BasicText(if (status == DownloadStatus.DONE) "Saved offline" else if (downloading) "$pct%" else "Download", style = text)
        }
        val plain = SolidColor(if (light) Color.Black.copy(alpha = 0.13f) else c.tint.copy(alpha = 0.1f))
        Chip("Equalizer", plain, light, Modifier.weight(1f), { container.ui.openFloating(Floating.EQ) }) {
            Box(
                Modifier.background(if (light) c.inkHi else c.tint.copy(alpha = 0.2f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                BasicText(
                    "EQ",
                    style = TextStyle(color = if (light) c.onPrimary else c.inkHi, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.04.em),
                )
            }
            BasicText("Equalizer", style = text)
        }
    }
}

@Composable
private fun Chip(label: String, fill: Brush, light: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .heightIn(min = 44.dp) // .m-tap's 44 wins over the chip's 42
            .graphicsLayer {
                val k = if (pressed) 0.97f else 1f
                scaleX = k
                scaleY = k
            }
            .clip(shape)
            .background(fill)
            .then(if (light) Modifier.border(1.dp, Color.Black.copy(alpha = 0.1f), shape) else Modifier)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) { content() }
}
