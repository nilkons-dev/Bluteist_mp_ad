package com.blutheist.music.ui.library

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.ImportSong
import com.blutheist.music.data.ImportedPlaylist
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.MatchState
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LANGUAGES = mapOf("telugu" to "Telugu", "tamil" to "Tamil", "hindi" to "Hindi", "kannada" to "Kannada", "malayalam" to "Malayalam", "english" to "English")

/** views/MatchedPlaylistView.tsx: an outside playlist matched to YouTube Music. [spotifyId] = the account's; else [importId]. */
@Composable
internal fun MatchedPlaylistView(container: AppContainer, spotifyId: String?, importId: String) {
    val prefer = container.settings.state.collectAsStateWithLifecycle().value.matchLanguage
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val playing by remember { derivedStateOf { player.value.playing } }
    val pending = remember(importId) { if (spotifyId == null) container.sharing.pendingImport(importId) else null }
    var loaded by remember { mutableStateOf<ImportedPlaylist?>(pending?.playlist) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        if (spotifyId == null) return@LaunchedEffect
        error = null
        loaded = null
        try {
            loaded = withContext(Dispatchers.IO) { container.spotify.playlist(spotifyId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load this playlist."
        }
    }

    val playlist = loaded
    val songs: List<ImportSong> = playlist?.songs ?: emptyList()
    val matches = remember(playlist, prefer, attempt) { container.songMatches.states(playlist?.songs, prefer) }
    val states by matches.collectAsState(emptyList())

    val failure = error
    if (failure != null) {
        ErrorState(Modifier.padding(top = 40.dp), "Couldn't load this playlist", failure, onRetry = { reload++ })
        return
    }
    if (spotifyId == null && playlist == null) {
        ErrorState(Modifier.padding(top = 40.dp), "Nothing to import", "Import a playlist from the + in Your Library: a Spotify or YouTube link, a CSV file, or a list of songs.")
        return
    }

    val c = LocalColors.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    var moreAt by remember { mutableStateOf(Offset.Zero) }
    val hidden by container.hiddenLists.state.collectAsStateWithLifecycle()
    val removed = spotifyId != null && "sp:$spotifyId" in hidden

    fun restore() {
        container.hiddenLists.show("sp:$spotifyId")
        container.ui.toast("Saved to your library", ToastKind.SUCCESS)
    }

    val found = songs.indices.map { (states.getOrNull(it) as? MatchState.Matched)?.track }
    val matched = found.filterNotNull()
    val gone = songs.indices.map { states.getOrNull(it) == MatchState.Missing }
    val finding = songs.indices.count { states.getOrNull(it).let { s -> s == null || s == MatchState.Matching } }
    val missing = gone.count { it }
    val failed = songs.indices.count { states.getOrNull(it) == MatchState.Failed }
    val loading = playlist == null
    val done = !loading && finding == 0
    // numbering carries on without the songs that are nowhere
    val numbers = gone.runningFold(0) { n, out -> if (out) n else n + 1 }

    val fromSpotify = pending?.fromSpotify ?: true
    val known = spotify.playlists.find { it.id == spotifyId }
    val name = playlist?.name ?: known?.name ?: if (spotifyId == "liked") "Liked Songs" else "Spotify playlist"
    val owner = playlist?.owner ?: known?.owner
    val by = owner?.takeIf { it.isNotEmpty() }?.let { if (fromSpotify && it == spotify.status.name) "By you" else "By $it" }
    val progress = when {
        loading || songs.isEmpty() -> null
        !done -> "Matching songs \u00b7 ${songs.size - finding} of ${songs.size}"
        else -> (if (missing == 0) "Every song was found" else if (missing == 1) "1 song wasn't available and was left out" else "$missing songs weren't available and were left out") +
            (if (failed > 0) ". $failed couldn't be checked" else "") + "."
    }
    val cut = playlist?.takeIf { it.total > songs.size }?.let { "The playlist has ${it.total} songs; Blutheist could read the first ${songs.size}." }
    val head = if (loading) "Reading the playlist from Spotify" else listOfNotNull(Format.plural(songs.size - missing, "song", "songs"), by).joinToString(" \u00b7 ")
    val facts = listOfNotNull(head, listOfNotNull(progress, cut).joinToString(" ").takeIf { it.isNotEmpty() }).joinToString("\n")
    val covers = listOf(playlist?.thumb) + songs.map { it.thumb } + if (done) matched.map { it.thumb } else emptyList()

    fun play(start: Int, shuffle: Boolean) {
        if (matched.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(matched, start)
    }

    fun menu() {
        val items = mutableListOf(
            MenuItem("Add all to queue", icon = "ListPlus", disabled = matched.isEmpty(), action = { container.player.addToQueue(matched); container.ui.toast("Added to queue") }),
            MenuItem("Download all", icon = "Download", disabled = matched.isEmpty(), action = { container.downloadFlow.downloadAll(matched, "this playlist") }),
        )
        if (removed) items += MenuItem("Save to Your Library", icon = "Plus", action = ::restore)
        if (spotifyId != null) items += MenuItem("Open in Spotify", icon = "ExternalLink", separatorBefore = true, action = {
            val url = if (spotifyId == "liked") "https://open.spotify.com/collection/tracks" else "https://open.spotify.com/playlist/" + Uri.encode(spotifyId)
            runQuietly { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        })
        container.ui.openContextMenu(moreAt.x / density, moreAt.y / density, items)
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 56.dp)) {
        item(key = "hero") {
            WallHero(
                "ListMusic", if (!fromSpotify) "Imported list" else if (spotifyId == "liked") "Liked on Spotify" else "Spotify playlist",
                name, covers, scroll, AnnotatedString(facts),
                mark = if (fromSpotify) ({ SpotifyIcon(24.dp) }) else null, glow = if (fromSpotify) Color(0xFF1ED760) else null,
            ) {
                HeroPlay("Play $name", matched.isNotEmpty()) { play(0, false) }
                HeroRound("Shuffle", "Shuffle", matched.isNotEmpty()) { play(matched.indices.random(), true) }
                if (removed) HeroRound("Plus", "Save to Your Library", true, ::restore)
                // a pasted link or file isn't in the library until it is saved
                if (spotifyId == null) HeroRound("Plus", "Save to library", done && matched.isNotEmpty()) {
                    val saved = container.library.importPlaylist(name, matched)
                    container.ui.toast("Saved \u201c${saved.name}\u201d to your library", ToastKind.SUCCESS)
                    container.ui.navigate(View(ViewName.PLAYLIST, saved.id))
                }
                Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                    HeroRound("MoreHorizontal", "More options", true, ::menu)
                }
            }
        }
        if (done && failed > 0) item(key = "retry") {
            Box(Modifier.padding(start = 14.dp, top = 12.dp)) { Btn("Try again", { attempt++ }, variant = BtnVariant.WHITE) }
        }
        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
        if (loading) item(key = "loading") { ListSkeleton(Modifier.padding(horizontal = 14.dp), 7) }
        itemsIndexed(songs, key = { i, s -> "${s.spotifyId ?: s.title}-$i" }) { i, song ->
            AnimatedVisibility(!gone[i], exit = shrinkVertically(tween(380)) + fadeOut(tween(380))) {
                MatchRow(container, song, states.getOrNull(i), numbers[i] + 1, found[i]?.id != null && found[i]?.id == currentId, playing, { attempt++ }) {
                    found[i]?.let { play(matched.indexOf(it), false) }
                }
            }
        }
        val empty = if (loading) null else if (songs.isEmpty()) "This playlist has no songs yet." else if (done && missing == songs.size) "None of these songs are available." else null
        val note = listOfNotNull(
            prefer.takeIf { it.isNotEmpty() }?.let { "Prefers ${LANGUAGES[it] ?: it} versions of a song where there are several (Settings \u203a Connected services)." },
            "Read from Spotify's own pages. That isn't an official Spotify feature, so it may stop working.".takeIf { fromSpotify },
        ).joinToString(" ")
        item(key = "note") {
            Column(Modifier.padding(horizontal = 14.dp)) {
                if (empty != null) BasicText(empty, style = TextStyle(color = c.inkDim, fontSize = 14.sp))
                BasicText(note, Modifier.padding(top = 24.dp), style = TextStyle(color = c.inkFaint, fontSize = 12.sp, lineHeight = 19.5.sp))
            }
        }
    }
}

/** A song as its source lists it; it plays the YouTube Music match once there is one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MatchRow(
    container: AppContainer, song: ImportSong, state: MatchState?, number: Int,
    current: Boolean, playing: Boolean, onRetry: () -> Unit, onPlay: () -> Unit,
) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val track = (state as? MatchState.Matched)?.track
    var at by remember { mutableStateOf(Offset.Zero) }
    var moreAt by remember { mutableStateOf(Offset.Zero) }
    fun menu(p: Offset) {
        if (track != null) container.ui.openContextMenu(p.x / density, p.y / density, container.trackActions.trackMenuItems(track))
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp)
            .onGloballyPositioned { at = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
            .alpha(if (state == MatchState.Failed) 0.6f else 1f)
            .then(if (current) Modifier.background(c.tint.copy(alpha = 0.07f), RoundedCornerShape(12.dp)) else Modifier)
            .combinedClickable(null, null, enabled = track != null, onLongClick = { menu(at) }, onClick = onPlay),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(24.dp), Alignment.Center) {
            if (current && playing) EqBars() else BasicText("$number", style = TextStyle(color = if (current) c.inkHi else c.inkFaint, fontSize = 13.sp))
        }
        Artwork(song.thumb?.takeIf { it.isNotEmpty() } ?: track?.thumb, Modifier.size(52.dp), radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (song.explicit == true) ExplicitBadge()
                FitText(Format.shortTitle(song.title), TextStyle(color = c.inkHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), full = song.title)
            }
            FitText(song.artist.ifEmpty { "Unknown artist" }, TextStyle(color = c.inkDim, fontSize = 14.sp), Modifier.padding(top = 2.dp).fillMaxWidth())
        }
        when {
            track != null -> {
                DownloadBadge(container, track.id)
                Box(
                    Modifier.size(44.dp).onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }
                        .combinedClickable(null, null, onClickLabel = "More options", onClick = { menu(moreAt) }),
                    Alignment.Center,
                ) { LucideIcon("MoreHorizontal", 16.dp, c.inkFaint) }
            }
            state == MatchState.Failed -> Btn("Retry", onRetry, variant = BtnVariant.WHITE)
            else -> BasicText("\u2026", style = TextStyle(color = c.inkFaint, fontSize = 16.sp))
        }
    }
}
