package com.blutheist.music.ui.replay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.DarkColors
import com.blutheist.music.ui.theme.LocalAppearance
import java.text.NumberFormat
import kotlin.math.roundToInt

/** One `.rp-count`: how many, what of, and up to five covers from them. */
data class CountTile(val value: Int, val label: String, val pile: List<String>, val round: Boolean = false)

private val Card = Color(0xFF141416)
private val PileEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val CountEase = Easing { k -> 1f - (1f - k) * (1f - k) * (1f - k) * (1f - k) }

/** `.rp-counts`: a dark card in both themes; a single column at phone width. */
@Composable
fun ReplayCounts(tiles: List<CountTile>) {
    val dark = LocalAppearance.current.dark
    val still = LocalAppearance.current.reduceMotion
    // counts up and slides in once; scrolling back to it doesn't replay
    var done by rememberSaveable { mutableStateOf(false) }
    val play = remember { !done && !still }
    val count = remember { Animatable(if (play) 0f else 1f) }
    val piles = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) {
        done = true
        if (play) count.animateTo(1f, tween(1100, easing = CountEase))
    }
    // 450 ms each, 60 ms apart
    LaunchedEffect(Unit) { if (play) piles.animateTo(1f, tween(690, easing = LinearEasing)) }
    val shape = RoundedCornerShape(20.dp)
    val shadow = Color(0xFF3A2C12)
    Column(
        Modifier.fillMaxWidth()
            .then(
                if (dark) Modifier
                else Modifier.cssShadow(shadow.copy(alpha = 0.45f), 30.dp, 14.dp, 20.dp, (-10).dp)
                    .cssShadow(shadow.copy(alpha = 0.14f), 4.dp, 2.dp, 20.dp),
            )
            .clip(shape)
            .background(Card)
            .border(1.dp, Color.White.copy(alpha = if (dark) 0.05f else 0.07f), shape),
    ) {
        tiles.forEachIndexed { index, tile ->
            if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 20.dp)) {
                if (tile.pile.isNotEmpty()) {
                    // 34 dp covers overlapping by 9, each ringed by 2.5 dp of the card's colour
                    Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
                        tile.pile.forEachIndexed { i, src ->
                            val corner = if (tile.round) 17.dp else 7.dp
                            Box(
                                Modifier.graphicsLayer {
                                    val p = PileEase.transform(((piles.value * 690f - 60f * i) / 450f).coerceIn(0f, 1f))
                                    alpha = p
                                    translationX = -10.dp.toPx() * (1f - p)
                                }
                                    .background(Card, if (tile.round) CircleShape else RoundedCornerShape(9.5.dp))
                                    .padding(2.5.dp),
                            ) { Artwork(src, Modifier.size(34.dp), radius = corner) }
                        }
                    }
                }
                val shown by remember(tile.value) { derivedStateOf { (tile.value * count.value).roundToInt() } }
                BasicText(
                    NumberFormat.getIntegerInstance().format(shown),
                    Modifier.padding(top = 16.dp),
                    style = TextStyle(
                        color = Color.White, fontSize = 36.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.03).em, fontFeatureSettings = "tnum",
                    ),
                )
                BasicText(tile.label, Modifier.padding(top = 6.dp), style = TextStyle(color = DarkColors.inkDim, fontSize = 13.sp))
            }
        }
    }
}
