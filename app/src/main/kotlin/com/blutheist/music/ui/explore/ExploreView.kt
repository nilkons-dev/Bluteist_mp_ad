package com.blutheist.music.ui.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.search.FallbackMoods
import com.blutheist.music.ui.search.Mood
import com.blutheist.music.ui.search.MoodMemory
import com.blutheist.music.ui.search.loadMoods
import com.blutheist.music.ui.search.tone
import com.blutheist.music.ui.search.MOOD_BROWSE_ID
import com.blutheist.music.ui.search.moodCoverKey
import com.blutheist.music.ui.theme.LocalColors

/**
 * views/ExploreView.tsx: header, the featured banner, the region's headings and a card per category with its
 * record sleeve. A card opens its category's page (MoodView.kt); offline fallback cards search their name.
 */
@Composable
internal fun ExploreView(container: AppContainer) {
    var moods by remember { mutableStateOf(MoodMemory.moods ?: FallbackMoods) }
    LaunchedEffect(Unit) {
        container.ready.await()
        moods = loadMoods(container)
    }
    // the page's headings in its own order; a mood without one joins "Moods & genres"
    val sections = remember(moods) { moods.groupBy { it.section?.ifEmpty { null } ?: "Moods & genres" }.toList() }
    val featured = remember(moods) { featuredMood(moods) }
    // cards whose art has already entered: a lazy row coming back does not replay xc-in
    val seen = remember { mutableSetOf<String>() }
    val open = { mood: Mood -> openMood(container, mood) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 48.dp)) {
        item(key = "head") { Header() }
        featured?.let { mood -> item(key = "featured") { Banner(container, mood, seen) { open(mood) } } }
        for ((title, list) in sections) {
            item(key = "section:$title") { SectionTitle(title, list.size) }
            val rows = list.chunked(2)
            items(rows.size, key = { "cards:$title:$it" }) { i ->
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (mood in rows[i]) {
                        MoodCard(container, mood, seen, Modifier.weight(1f)) { open(mood) }
                    }
                    if (rows[i].size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Header() {
    val c = LocalColors.current
    Row(
        Modifier.padding(top = 4.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(
            Modifier.size(72.dp)
                .background(Brush.radialGradient(listOf(c.tint.copy(alpha = 0.14f), c.tint.copy(alpha = 0.03f))), RoundedCornerShape(22.dp))
                .border(1.dp, c.tint.copy(alpha = 0.14f), RoundedCornerShape(22.dp)),
            Alignment.Center,
        ) { LucideIcon("Compass", 28.dp, c.inkHi.copy(alpha = 0.92f)) }
        Column {
            BasicText(
                "PICKED FOR YOUR REGION",
                style = TextStyle(color = c.inkHi.copy(alpha = 0.5f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.22.em),
            )
            BasicText(
                "Explore", Modifier.padding(top = 4.dp),
                style = TextStyle(
                    brush = Brush.verticalGradient(0.3f to c.inkHi, 1f to c.inkHi.copy(alpha = 0.62f)),
                    fontSize = 48.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 48.sp, letterSpacing = (-0.04).em,
                ),
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, count: Int) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BasicText(
            title.uppercase(),
            style = TextStyle(color = c.inkHi.copy(alpha = 0.78f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.em),
        )
        Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))))
        BasicText(
            count.toString(),
            Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape).padding(horizontal = 9.dp, vertical = 2.dp),
            style = TextStyle(color = c.inkHi.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Bold),
        )
    }
}

/** A category's own page; an offline fallback card (no params) runs a search instead. */
internal fun openMood(container: AppContainer, mood: Mood) {
    val params = mood.params
    if (!params.isNullOrEmpty() && mood.browseId == MOOD_BROWSE_ID) {
        container.ui.navigate(View(ViewName.MOOD, params))
    } else {
        container.ui.setSearchQuery(mood.title)
        container.ui.navigate(View(ViewName.SEARCH))
    }
}

/** The category shown big on top: the first of these the region has, else its first. */
private val FeaturedOrder = listOf("Chill", "Feel good", "Relax", "Energize", "Focus")

private fun featuredMood(moods: List<Mood>): Mood? {
    val usable = moods.filter { !it.params.isNullOrEmpty() && it.browseId == MOOD_BROWSE_ID }
    return FeaturedOrder.firstNotNullOfOrNull { t -> usable.find { it.title.equals(t, ignoreCase = true) } } ?: usable.firstOrNull()
}

private fun coverKey(mood: Mood) =
    if (!mood.params.isNullOrEmpty() && mood.browseId == MOOD_BROWSE_ID) moodCoverKey(mood.params) else ""

/** `.xc-card`: a deep take on the category's colour, lit from the top left. */
private fun Modifier.moodSurface(color: String?): Modifier {
    val muted = lerp(Color(0xFF7A7A82), tone(color), 0.58f)
    val dark = Color(0xFF08080A)
    val shape = RoundedCornerShape(16.dp)
    return clip(shape)
        .background(Brush.linearGradient(listOf(lerp(dark, muted, 0.40f), lerp(dark, muted, 0.12f))))
        // CSS draws an ellipse (110% x 95%); a circle of the width is close on a 16:10 card
        .drawBehind {
            drawRect(
                Brush.radialGradient(
                    0f to muted.copy(alpha = 0.62f), 0.64f to muted.copy(alpha = 0f),
                    center = Offset.Zero, radius = size.width * 1.1f,
                ),
            )
        }
        .border(1.dp, Color.White.copy(alpha = 0.09f), shape)
}

private fun titleStyle(size: Int) = TextStyle(
    color = Color.White, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, lineHeight = (size * 1.15f).sp,
    letterSpacing = (-0.02).em, shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 3f), 10f),
)

@Composable
private fun MoodCard(container: AppContainer, mood: Mood, seen: MutableSet<String>, modifier: Modifier, onClick: () -> Unit) {
    val key = coverKey(mood)
    val covers = moodCovers(container, key, mood.browseId, mood.params.orEmpty())
    BoxWithConstraints(modifier.press(0.985f, onClick = onClick).aspectRatio(1.6f).moodSurface(mood.color)) {
        BasicText(mood.title, Modifier.padding(start = 18.dp, top = 16.dp).widthIn(max = maxWidth * 0.46f), style = titleStyle(20))
        if (covers.isNotEmpty()) {
            // right 6%, bottom -15%, 45% wide and square
            val side = maxWidth * 0.45f
            SleeveArt(
                covers, tone(mood.color), side,
                Modifier.align(Alignment.BottomEnd).offset(x = -maxWidth * 0.06f, y = maxHeight * 0.15f).coverEnter(key, seen),
            ) { container.exploreCovers.failed(key) }
        }
    }
}

/** `.xc-banner`: one category as a wide banner, its first playlists fanned out. */
@Composable
private fun Banner(container: AppContainer, mood: Mood, seen: MutableSet<String>, onClick: () -> Unit) {
    val key = coverKey(mood)
    val covers = moodCovers(container, key, mood.browseId, mood.params.orEmpty())
    BoxWithConstraints(Modifier.fillMaxWidth().press(0.985f, onClick = onClick).height(150.dp).moodSurface(mood.color)) {
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 22.dp).widthIn(max = maxWidth * 0.55f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(mood.title, style = titleStyle(28))
            BasicText("Hand-picked playlists for the mood", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp))
        }
        if (covers.isNotEmpty()) {
            CoverFan(covers, Modifier.align(Alignment.TopEnd).offset(x = -maxWidth * 0.07f, y = 16.dp).coverEnter("banner|$key", seen)) {
                container.exploreCovers.failed(key)
            }
        }
    }
}
