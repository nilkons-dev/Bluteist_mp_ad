package com.blutheist.music.ui.replay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.replay.ReplayAlbum
import com.blutheist.music.replay.ReplayArtist
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.ReplayTrack
import com.blutheist.music.replay.meterTint
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.FitLines
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.RecordArt
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val MeterEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val BadgeDark = Color(0xFF1C1C1F)

/** `.section-title` at 24 px. */
@Composable
private fun SectionTitle(text: String, below: Int) {
    BasicText(
        text, Modifier.padding(bottom = below.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
    )
}

/** `.rp-meter`: the share of the top song's time, growing from the left once. */
@Composable
private fun Meter(share: Float, delayMs: Int, colors: List<Color>) {
    val still = LocalAppearance.current.reduceMotion
    var done by rememberSaveable { mutableStateOf(false) }
    val grow = remember { Animatable(if (still || done) 1f else 0f) }
    LaunchedEffect(still) {
        done = true
        if (still) grow.snapTo(1f) else grow.animateTo(1f, tween(900, delayMs, MeterEase))
    }
    Box(
        Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).drawBehind {
            val round = CornerRadius(2.dp.toPx())
            drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = round)
            val full = size.width * share
            val width = full * grow.value
            if (width > 0f) {
                drawRoundRect(Brush.horizontalGradient(colors, 0f, full.coerceAtLeast(1f)), Offset.Zero, Size(width, size.height), round)
            }
        },
    )
}

/** `TopSongs`: ten rows, each with its share of the first one's time. */
@Composable
fun TopSongs(container: AppContainer, songs: List<ReplayTrack>, thumbs: List<String?>, onPlay: (Int) -> Unit) {
    val c = LocalColors.current
    val cover = replayColors(container, songs.firstOrNull()?.thumb)
    // left to right: --rp-b, then --rp-a
    val colors = remember(cover) { listOf(Color(meterTint(cover[1].toArgb())), Color(meterTint(cover[0].toArgb()))) }
    val playingId by remember {
        container.player.state.map { s -> if (s.playing) s.queue.getOrNull(s.index)?.id else null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null)
    val top = maxOf(1.0, songs.firstOrNull()?.ms ?: 1.0)
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("Top songs", 16)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            songs.forEachIndexed { i, t ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(interactionSource = null, indication = null) { onPlay(i) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    BasicText(
                        (i + 1).toString().padStart(2, '0'), Modifier.width(40.dp),
                        style = TextStyle(
                            color = if (i == 0) c.inkHi else c.inkFaint, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum", textAlign = TextAlign.End,
                        ),
                        maxLines = 1,
                    )
                    Artwork(thumbs.getOrNull(i) ?: t.thumb, Modifier.size(52.dp), radius = 8.dp)
                    Column(Modifier.weight(1f)) {
                        FitText(
                            Format.shortTitle(t.title),
                            TextStyle(color = if (playingId == t.id) c.accent else c.inkHi, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                            Modifier.fillMaxWidth(), full = t.title,
                        )
                        FitText(t.artist, TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth())
                        Meter(maxOf(0.04f, (t.ms / top).toFloat()), 150 + i * 50, colors)
                    }
                    val plays = t.plays.toLong()
                    BasicText(
                        "${ReplayFormat.fmtHours(t.ms)}\n$plays ${if (plays == 1L) "play" else "plays"}",
                        style = TextStyle(color = c.inkFaint, fontSize = 12.5.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum", textAlign = TextAlign.End),
                    )
                }
            }
        }
    }
}

/** `TopArtists`: round portraits two to a row on a phone; eight when there are that many, else four. */
@Composable
fun TopArtists(artists: List<ReplayArtist>, photo: (ReplayArtist) -> String?, onOpen: (String) -> Unit) {
    val c = LocalColors.current
    val rows = artists.take(if (artists.size >= 8) 8 else 4)
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("Top artists", 20)
        Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
            rows.chunked(2).forEachIndexed { r, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    pair.forEachIndexed { j, a ->
                        val place = r * 2 + j + 1
                        Column(
                            Modifier.weight(1f).clickable(interactionSource = null, indication = null) { onOpen(a.name) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.widthIn(max = 176.dp).fillMaxWidth().aspectRatio(1f)) {
                                Box(Modifier.fillMaxSize().cssShadow(Color.Black.copy(alpha = 0.75f), 64.dp, 24.dp, 88.dp, (-16).dp)) {
                                    Artwork(photo(a), Modifier.fillMaxSize().clip(CircleShape), radius = 88.dp)
                                }
                                Box(
                                    Modifier.defaultMinSize(minWidth = 36.dp).height(36.dp)
                                        .cssShadow(Color.Black.copy(alpha = 0.45f), 24.dp, 4.dp, 18.dp)
                                        .clip(CircleShape).background(if (place == 1) Color.White else BadgeDark).padding(horizontal = 8.dp),
                                    Alignment.Center,
                                ) {
                                    BasicText(
                                        "$place",
                                        style = TextStyle(
                                            color = if (place == 1) Color.Black else c.inkHi, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
                                        ),
                                    )
                                }
                            }
                            FitLines(
                                a.name,
                                style = TextStyle(
                                    color = c.inkHi, fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                ),
                                modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                            )
                            BasicText(ReplayFormat.fmtHours(a.ms), Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkFaint, fontSize = 12.5.sp))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** `TopAlbums`: the record wall, two across; six show at phone width. */
@Composable
fun TopAlbums(albums: List<ReplayAlbum>, onOpen: (ReplayAlbum) -> Unit) {
    val c = LocalColors.current
    Column(Modifier.fillMaxWidth()) {
        SectionTitle("Top albums", 20)
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            albums.take(6).chunked(2).forEachIndexed { r, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    pair.forEachIndexed { j, al ->
                        Column(Modifier.weight(1f).clickable(interactionSource = null, indication = null) { onOpen(al) }) {
                            RecordArt(al.thumb, Modifier.fillMaxWidth(0.82f).aspectRatio(1f))
                            val title = TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                BasicText("${r * 2 + j + 1}", style = title.copy(color = c.inkFaint, fontFeatureSettings = "tnum"))
                                FitLines(Format.shortTitle(al.name), title, full = al.name)
                            }
                            val artist = al.artist
                            FitText(
                                (if (artist.isNullOrEmpty()) "" else "$artist · ") + ReplayFormat.fmtHours(al.ms),
                                TextStyle(color = c.inkDim, fontSize = 13.sp), Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
