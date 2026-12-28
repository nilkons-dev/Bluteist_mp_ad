package com.blutheist.music.ui.replay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.recs.Recs
import com.blutheist.music.replay.DayMs
import com.blutheist.music.replay.ReplayArtist
import com.blutheist.music.replay.ReplayData
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.ReplayPeriod
import com.blutheist.music.replay.periodLabel
import com.blutheist.music.replay.sameName
import com.blutheist.music.ui.components.slideUpOnce
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.runQuietly
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PERIODS = listOf(
    ReplayPeriod.WEEK to "This week",
    ReplayPeriod.MONTH to "This month",
    ReplayPeriod.LAST_MONTH to "Last month",
    ReplayPeriod.YEAR to "This year",
    ReplayPeriod.ALL to "All time",
)

/** views/ReplayView.tsx, first part: period switch, totals, top songs, artists and albums. */
@Composable
fun ReplayView(container: AppContainer) {
    val c = LocalColors.current
    var period by rememberSaveable { mutableStateOf(ReplayPeriod.MONTH) }
    val journalVersion by container.journal.version.collectAsStateWithLifecycle()
    // null while loading
    var data by remember(period) { mutableStateOf<ReplayData?>(null) }
    var failed by remember(period) { mutableStateOf(false) }
    var nonce by remember { mutableStateOf(0) }
    // the credit lines as stored, and a tick once the catalogue has answered about the joined ones
    var lines by remember(period) { mutableStateOf<List<ReplayArtist>>(emptyList()) }
    var checked by remember { mutableStateOf(0) }
    LaunchedEffect(period, journalVersion, nonce, checked) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val raw = if (period == ReplayPeriod.WEEK) {
                    ReplayFormat.journalReplay(container.journal.state.value.entries)
                } else {
                    ReplayFormat.data(container.stats.summary(period.id))
                }
                // a band the catalogue knows as one artist ("Mumford & Sons") is not split
                val whole = raw.artists.filter { a ->
                    val found = container.artistMeta.peek(a.name)?.name
                    found != null && Recs.creditNames(a.name).size > 1 && sameName(found, a.name)
                }.map { it.name.trim().lowercase() }.toSet()
                raw.artists to raw.copy(artists = ReplayFormat.creditArtists(raw.artists, whole))
            }.getOrNull()
        }
        lines = result?.first.orEmpty()
        data = result?.second
        failed = result == null
    }
    LaunchedEffect(lines) {
        val unchecked = withContext(Dispatchers.IO) {
            lines.take(20).filter { Recs.creditNames(it.name).size > 1 && container.artistMeta.peek(it.name)?.name == null }
        }
        if (unchecked.isEmpty()) return@LaunchedEffect
        coroutineScope { unchecked.map { a -> async { container.recs.resolveArtist(a.name, withName = true) } }.awaitAll() }
        checked++
    }
    // every month on record, for the calendar; read again when music starts or stops, so today counts at once
    var allDays by remember { mutableStateOf<List<DayMs>?>(null) }
    val listening by remember { container.player.state.map { it.playing }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    LaunchedEffect(listening, nonce, journalVersion) {
        val days = withContext(Dispatchers.IO) { runCatching { ReplayFormat.data(container.stats.summary("all")).days }.getOrNull() }
        if (days != null) allDays = days
    }
    val library by container.library.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val photos = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(data) {
        data?.artists?.take(8)?.forEach { a ->
            if (a.thumb.isNullOrEmpty()) runQuietly { container.recs.resolveArtist(a.name)?.thumb?.let { photos[a.name] = it } }
        }
    }
    // the library's full copy of a song where it has one (length, album, local file)
    val known = remember(library, journalVersion) {
        (container.journal.state.value.entries.map { it.track } + library.playlists.flatMap { it.tracks } + library.liked + library.history).associateBy { it.id }
    }
    fun search(q: String) {
        container.ui.setSearchQuery(q)
        container.ui.navigate(View(ViewName.SEARCH))
    }
    fun openArtist(name: String) {
        scope.launch {
            var id: String? = null
            runQuietly { id = container.recs.resolveArtist(name)?.id }
            id?.let { container.ui.navigate(View(ViewName.ARTIST, it)) } ?: search(name)
        }
    }
    val title = TextStyle(color = c.inkHi, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
    val dim = TextStyle(color = c.inkDim, fontSize = 13.sp)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 20.dp, bottom = 32.dp)) {
        item(key = "head") {
            ReplayHeader(periodLabel(period.id, data?.months?.firstOrNull(), LocalDate.now()), PERIODS, period) { period = it }
        }
        val shown = data
        if (failed) {
            item(key = "error") {
                Column(Modifier.clickable(interactionSource = null, indication = null) { nonce++ }) {
                    BasicText("Encore didn't load", style = title)
                    BasicText("Give it another try. Tap to retry.", style = dim)
                }
            }
        } else if (shown != null && shown.tracks.isEmpty()) {
            item(key = "empty") {
                Column {
                    BasicText("Nothing on this record yet", style = title)
                    BasicText(
                        if (period == ReplayPeriod.WEEK) "Your week fills in as you listen — every song you play from now on counts here."
                        else "Play something first — Encore fills in as Blutheist counts what you actually listen to.",
                        style = dim,
                    )
                }
            }
        } else if (shown != null) {
            val songs = shown.tracks.take(10)
            val queue = shown.tracks.take(50).map { known[it.id] ?: Track(id = it.id, title = it.title, artist = it.artist, thumb = it.thumb) }
            // keyed by period: each one arrives fresh, as in the original
            item(key = "hero") {
                key(period) {
                    Box(Modifier.padding(bottom = 48.dp).slideUpOnce()) {
                        ReplayHero(container, shown, period, photos) { container.player.playQueue(queue, 0, "__replay__") }
                    }
                }
            }
            item(key = "notes") {
                key(period) {
                    val a = shown.artists.firstOrNull()
                    Box(Modifier.padding(bottom = 48.dp)) {
                        LinerNotes(container, shown, a, a?.thumb?.ifEmpty { null } ?: a?.let { photos[it.name] }) { openArtist(it) }
                    }
                }
            }
            item(key = "songs") {
                key(period) {
                    Box(Modifier.padding(bottom = 48.dp).slideUpOnce()) {
                        TopSongs(container, songs, queue.map { it.thumb }) { container.player.playQueue(queue, it, "__replay__") }
                    }
                }
            }
            item(key = "artists") {
                key(period) {
                    Box(Modifier.padding(bottom = 48.dp).slideUpOnce()) {
                        TopArtists(shown.artists, { a -> a.thumb?.ifEmpty { null } ?: photos[a.name] }) { openArtist(it) }
                    }
                }
            }
            if (shown.albums.isNotEmpty()) {
                item(key = "albums") {
                    key(period) {
                        Box(Modifier.padding(bottom = 48.dp).slideUpOnce()) {
                            TopAlbums(shown.albums) { al ->
                                val id = known.values.firstOrNull {
                                    it.albumId != null && it.album.equals(al.name, ignoreCase = true) && it.artist.equals(al.artist, ignoreCase = true)
                                }?.albumId
                                if (id != null) container.ui.navigate(View(ViewName.ALBUM, id)) else search("${al.name} ${al.artist.orEmpty()}".trim())
                            }
                        }
                    }
                }
            }
            item(key = "pattern") {
                val tiles = listOf(
                    CountTile(shown.counts?.tracks ?: shown.tracks.size, "different songs", shown.tracks.take(5).map { it.thumb }.filter { it.isNotEmpty() }),
                    CountTile(
                        shown.counts?.artists ?: shown.artists.size, "artists",
                        shown.artists.take(5).mapNotNull { a -> a.thumb?.ifEmpty { null } ?: photos[a.name] }, round = true,
                    ),
                    CountTile(shown.counts?.albums ?: shown.albums.size, "albums", shown.albums.take(5).mapNotNull { it.thumb?.ifEmpty { null } }),
                )
                key(period) { Box(Modifier.slideUpOnce()) { ReplayPattern(shown, period, allDays) { ReplayCounts(tiles) } } }
            }
            item(key = "foot") { BasicText("Counted by Blutheist on this device — nothing estimated.", Modifier.padding(top = 48.dp), style = TextStyle(color = c.inkFaint, fontSize = 12.5.sp)) }
        }
    }
}
