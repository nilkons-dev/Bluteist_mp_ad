package com.blutheist.music.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.ImportSong
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.YtMusic
import com.blutheist.music.data.YtMusicSessionError
import com.blutheist.music.playback.Collections
import com.blutheist.music.playback.MatchState
import com.blutheist.music.ui.components.*
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private class AccountList(val title: String, val credit: String, val tracks: List<Track>)

/** One of the connected YouTube Music account's lists: the same header and rows as a Spotify list. */
@Composable
internal fun YtMusicPlaylistView(container: AppContainer, playlistId: String) {
    val account by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val hidden by container.hiddenLists.state.collectAsStateWithLifecycle()
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val playing by remember { derivedStateOf { player.value.playing } }
    var loaded by remember(playlistId) { mutableStateOf<AccountList?>(null) }
    var error by remember(playlistId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(playlistId, reload) {
        error = null
        try {
            container.ready.await()
            val page = container.ytMusic.playlistPage(playlistId)
            fun text(key: String) = (page[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            loaded = AccountList(text("title"), text("credit"), Collections.tracksIn(page))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = (e as? YtMusicSessionError)?.message ?: "This is usually a connection hiccup. Give it another try."
        }
    }

    val failure = error
    if (failure != null) {
        ErrorState(Modifier.padding(top = 40.dp), "Couldn't load this playlist", failure, onRetry = { reload++ })
        return
    }

    val c = LocalColors.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    var moreAt by remember { mutableStateOf(Offset.Zero) }

    val tracks = loaded?.tracks.orEmpty()
    val loading = loaded == null
    val key = "yt:$playlistId"
    val removed = key in hidden
    val name = account.playlists.find { it.id == playlistId }?.name?.takeIf { it.isNotEmpty() }
        ?: loaded?.title?.takeIf { it.isNotEmpty() } ?: "YouTube Music playlist"
    val owner = loaded?.credit.orEmpty().substringBefore(", ")
    val by = owner.takeIf { it.isNotEmpty() }?.let { if (it == account.status.name) "By you" else "By $it" }
    val facts = if (loading) "Reading the playlist from YouTube Music"
    else listOfNotNull(Format.plural(tracks.size, "song", "songs"), by).joinToString(" \u00b7 ")

    fun play(start: Int, shuffle: Boolean) {
        if (tracks.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(tracks, start)
    }

    fun restore() {
        container.hiddenLists.show(key)
        container.ui.toast("Saved to your library", ToastKind.SUCCESS)
    }

    fun menu() {
        val items = mutableListOf(
            MenuItem("Add all to queue", icon = "ListPlus", disabled = tracks.isEmpty(), action = { container.player.addToQueue(tracks); container.ui.toast("Added to queue") }),
            MenuItem("Download all", icon = "Download", disabled = tracks.isEmpty(), action = { container.downloadFlow.downloadAll(tracks, "this playlist") }),
        )
        if (removed) items += MenuItem("Save to Your Library", icon = "Plus", action = ::restore)
        items += MenuItem("Open in YouTube Music", icon = "ExternalLink", separatorBefore = true, action = { openOnYtMusic(context, playlistId) })
        container.ui.openContextMenu(moreAt.x / density, moreAt.y / density, items)
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 56.dp)) {
        item(key = "hero") {
            WallHero(
                "ListMusic", if (playlistId == YtMusic.LIKED) "Liked on YouTube Music" else "YouTube Music playlist",
                name, tracks.map { it.thumb }, scroll, AnnotatedString(facts),
                mark = { YtMusicIcon(24.dp) }, glow = Color(0xFFFF0000),
            ) {
                HeroPlay("Play $name", tracks.isNotEmpty()) { play(0, false) }
                HeroRound("Shuffle", "Shuffle", tracks.isNotEmpty()) { play(tracks.indices.random(), true) }
                if (removed) HeroRound("Plus", "Save to Your Library", true, ::restore)
                Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                    HeroRound("MoreHorizontal", "More options", true, ::menu)
                }
            }
        }
        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
        if (loading) item(key = "loading") { ListSkeleton(Modifier.padding(horizontal = 14.dp), 7) }
        itemsIndexed(tracks, key = { i, t -> "${t.id}-$i" }) { i, track ->
            val song = remember(track) { ImportSong(title = track.title, artist = track.artist, thumb = track.thumb) }
            MatchRow(container, song, MatchState.Matched(track), i + 1, track.id == currentId, playing, {}) { play(i, false) }
        }
        item(key = "note") {
            Column(Modifier.padding(horizontal = 14.dp)) {
                if (!loading && tracks.isEmpty()) BasicText("This playlist has no songs yet.", style = TextStyle(color = c.inkDim, fontSize = 14.sp))
                BasicText(
                    "Read from YouTube Music's web player. That isn't an official feature, so it may stop working.",
                    Modifier.padding(top = 24.dp), style = TextStyle(color = c.inkFaint, fontSize = 12.sp, lineHeight = 19.5.sp),
                )
            }
        }
    }
}
