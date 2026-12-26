package com.blutheist.music.ui.search

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.TrackJson
import com.blutheist.music.recs.DiscoveryMode
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.TrackRow
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.theme.LocalColors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val POPULAR_COUNT = 24
private const val MOOD_LIMIT = 40
private const val MOODS_TTL_MS = 24 * 3_600_000L
private const val MOOD_BROWSE_ID = "FEmusic_moods_and_genres_category"
private const val DEFAULT_TONE = "#5b4bd6"

internal class Mood(val title: String, val browseId: String, val params: String?, val color: String?)

/** electron/moods.ts `FALLBACK_MOODS`: the titles work as searches in every market. */
private val FallbackMoods = listOf(
    "Today's hits" to "#E13300", "Lo-fi beats" to "#4B2AAD", "Workout energy" to "#D00000", "Focus flow" to "#023E8A",
    "Rock classics" to "#370617", "Jazz evenings" to "#2B2D42", "Pop hits" to "#C9184A", "Chill mix" to "#2D6A4F",
).map { (title, color) -> Mood(title, "", null, color) }

/** The region's categories, kept a day per catalogue; covers are kept for the life of the process. */
private object MoodMemory {
    var moods: List<Mood>? = null
    var mode: DiscoveryMode? = null
    var at = 0L
    val covers = HashMap<String, String>()
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private suspend fun loadMoods(container: AppContainer): List<Mood> {
    container.recs.region.sync()
    val mode = container.recs.region.mode
    val now = System.currentTimeMillis()
    MoodMemory.moods?.let { if (MoodMemory.mode == mode && now - MoodMemory.at < MOODS_TTL_MS) return it }
    try {
        val usable = container.music.getMoods().filterIsInstance<JsonObject>().mapNotNull { m ->
            val id = m.text("browseId") ?: return@mapNotNull null
            if (!id.contains("moods_and_genres_category")) return@mapNotNull null
            Mood(m.text("title") ?: return@mapNotNull null, id, m.text("params"), m.text("color"))
        }
        if (usable.size >= 6) {
            MoodMemory.moods = usable
            MoodMemory.mode = mode
            MoodMemory.at = now
            return usable
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // offline: the neutral set below
    }
    return MoodMemory.moods?.takeIf { MoodMemory.mode == mode } ?: FallbackMoods
}

/** The state PhoneSearchHome.tsx reads, held by the page so its list rows can be lazy. */
internal class SearchHome(val songs: List<Track>, val moods: List<Mood>)

@Composable
internal fun rememberSearchHome(container: AppContainer, liked: List<Track>, starter: JsonObject?): SearchHome {
    var moods by remember { mutableStateOf(MoodMemory.moods ?: FallbackMoods) }
    LaunchedEffect(Unit) {
        container.ready.await()
        container.recs.starter.ensure()
        moods = loadMoods(container)
    }
    // Liked songs lead the list (the listener's own taste); the starter pool fills the rest.
    val songs = remember(liked, starter) {
        val pool = (starter?.get("songs") as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it as? JsonObject) }
        (liked.take(6) + pool).filter { it.episode != true }.distinctBy { it.id }.take(POPULAR_COUNT)
    }
    return SearchHome(songs, moods)
}

/** mobile/PhoneSearchHome.tsx: popular songs to play right away, then every category of the region. */
internal fun LazyListScope.searchHome(container: AppContainer, home: SearchHome, currentId: String?) {
    val songs = home.songs
    if (songs.isNotEmpty()) {
        item(key = "popularTitle") { HomeTitle("Popular right now", 8) }
        items(songs.size, key = { "popular:${songs[it].id}" }) { i ->
            val song = songs[i]
            Column {
                TrackRow(container, song, song.id == currentId, { container.player.playQueue(songs, i, "search") }, { container.trackActions.trackMenuItems(it) })
                if (i < songs.size - 1) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(LocalColors.current.inkHi.copy(alpha = 0.05f)))
            }
        }
    }
    item(key = "browseTitle") { HomeTitle("Browse all", 12) }
    val rows = home.moods.take(MOOD_LIMIT).chunked(2)
    items(rows.size, key = { "moods:$it" }) { i ->
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (mood in rows[i]) MoodTile(container, mood, Modifier.weight(1f))
            if (rows[i].size == 1) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun HomeTitle(text: String, bottom: Int) {
    BasicText(
        text, Modifier.padding(top = 36.dp, bottom = bottom.dp),
        style = TextStyle(color = LocalColors.current.inkHi, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, lineHeight = 24.sp),
    )
}

private fun tone(color: String?): Color =
    try { Color(android.graphics.Color.parseColor(color ?: DEFAULT_TONE)) } catch (_: IllegalArgumentException) { Color(0xFF5B4BD6) }

/** `.m-mood`: the category's colour, its name, and a tilted poster of its first playlist in the corner. */
@Composable
private fun MoodTile(container: AppContainer, mood: Mood, modifier: Modifier) {
    val params = mood.params.orEmpty()
    val key = if (params.isNotEmpty() && mood.browseId == MOOD_BROWSE_ID) "$MOOD_BROWSE_ID|$params" else ""
    var cover by remember(key) { mutableStateOf(MoodMemory.covers[key]) }
    LaunchedEffect(key) {
        if (key.isEmpty() || cover != null) return@LaunchedEffect
        try {
            val first = container.music.getMoodCovers(mood.browseId, params).firstOrNull() ?: return@LaunchedEffect
            MoodMemory.covers[key] = first
            cover = first
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // no poster: the tile stands on its colour
        }
    }
    val color = tone(mood.color)
    val shown by animateFloatAsState(if (cover != null) 1f else 0f, tween(200), label = "poster")
    Box(
        modifier.press(0.97f) {
            // The category page is step 5-15; until it exists the tile searches its name, as offline tiles do.
            container.ui.setSearchQuery(mood.title)
        }
            .heightIn(min = 78.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(color, lerp(Color.Black, color, 0.46f)), Offset.Zero, Offset.Infinite)),
    ) {
        // the faint square behind the poster
        Box(
            Modifier.align(Alignment.BottomEnd).offset(18.dp, 22.dp).size(64.dp)
                .graphicsLayer { rotationZ = 24f }
                .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp)),
        )
        cover?.let { src ->
            Box(
                Modifier.align(Alignment.BottomEnd).offset(10.dp, 8.dp).size(58.dp)
                    .graphicsLayer { rotationZ = 22f; alpha = shown }
                    .cssShadow(Color.Black.copy(alpha = 0.45f), 14.dp, 4.dp, 8.dp),
            ) { Artwork(src, Modifier.size(58.dp), radius = 8.dp) }
        }
        BasicText(
            mood.title, Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp, lineHeight = 18.4.sp),
        )
    }
}
