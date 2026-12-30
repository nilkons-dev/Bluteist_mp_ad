package com.blutheist.music.ui.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.TrackJson
import com.blutheist.music.data.YtMusicSessionError
import com.blutheist.music.ui.components.ErrorState
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.components.HeroSkeleton
import com.blutheist.music.ui.components.ListSkeleton
import com.blutheist.music.ui.search.OutlineButton
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private class RemotePage(val title: String, val credit: String, val meta: String, val thumb: String, val tracks: List<Track>)

private fun JsonObject.field(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

private fun parse(o: JsonObject) = RemotePage(
    o.field("title"), o.field("credit"), o.field("meta"), o.field("thumb"),
    (o["tracks"] as? JsonArray).orEmpty().mapNotNull { TrackJson.decode(it as? JsonObject) },
)

private fun RemotePage.named(name: String?): RemotePage =
    if (name.isNullOrEmpty()) this else RemotePage(name, credit, meta, thumb, tracks)

/** views/RemotePlaylistView.tsx: a YouTube playlist's cover hero, shuffle and play, and its own track rows. */
@Composable
fun RemotePlaylistView(container: AppContainer, playlistId: String, modifier: Modifier = Modifier, account: Boolean = false) {
    var page by remember(playlistId) { mutableStateOf<RemotePage?>(null) }
    var failed by remember(playlistId) { mutableStateOf(false) }
    /** why, when it is not the connection */
    var reason by remember(playlistId) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(playlistId, retry) {
        page = null
        failed = false
        try {
            container.ready.await()
            val loaded = if (account) {
                // the account's own list name, where the page has none
                val name = container.ytMusicHub.state.value.playlists.find { it.id == playlistId }?.name
                parse(container.ytMusic.playlistPage(playlistId)).named(name)
            } else parse(container.music.getPlaylistPage(playlistId))
            page = loaded
            container.playback.prewarmStreams(loaded.tracks, 12)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reason = (e as? YtMusicSessionError)?.message
            failed = true
        }
    }

    val shown = page
    when {
        failed -> ErrorState(
            modifier.fillMaxWidth().padding(top = 40.dp), title = "Couldn't load this playlist",
            body = reason ?: "This is usually a connection hiccup. Give it another try.", onRetry = { retry++ },
        )
        shown == null -> Column(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp)) {
            HeroSkeleton()
            ListSkeleton(rows = 7)
        }
        else -> Body(container, shown, playlistId, account, modifier)
    }
}

@Composable
private fun Body(container: AppContainer, list: RemotePage, playlistId: String, account: Boolean, modifier: Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val palette by produceState(remember { container.coverColors.initial(list.thumb, light) }, list.thumb, light) {
        container.coverColors.palettes(list.thumb, light).collect { value = it }
    }
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val tracks = list.tracks

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item(key = "hero") { Hero(container, list, Color(palette.background)) }
        // a pasted link is an import: offer to keep it
        if (tracks.isNotEmpty() && (account || container.music.linkedList(playlistId) != null)) item(key = "save") {
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                OutlineButton("ListPlus", "Save to Your Library", filled = false) {
                    if (account) container.sharing.saveLinkedList(playlistId, list.title) { container.ytMusic.playlistPage(playlistId) }
                    else container.sharing.saveLinkedList(playlistId)
                }
            }
        }
        if (tracks.isEmpty()) item(key = "empty") {
            BasicText(
                "This playlist is empty.", Modifier.fillMaxWidth().padding(vertical = 40.dp),
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, textAlign = TextAlign.Center),
            )
        }
        items(tracks.size, key = { "${tracks[it].id}-$it" }) { i ->
            val song = tracks[i]
            Column(Modifier.padding(horizontal = 20.dp)) {
                AlbumRow(container, song, list.thumb, song.id == currentId) { container.player.playQueue(tracks, i) }
                if (i < tracks.size - 1) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
            }
        }
    }
}

/** components/PlaylistHero.tsx with the phone's 150 px top. */
@Composable
private fun Hero(container: AppContainer, list: RemotePage, pageBg: Color) {
    val c = LocalColors.current
    val density = LocalDensity.current.density
    val tracks = list.tracks
    val shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 2f * density), 12f * density)
    val small = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, density), 6f * density)

    CollectionHero(
        list.thumb, pageBg, listOf(0f to 0.20f, 0.5f to 0.45f, 0.8f to 0.90f, 1f to 1f), 150.dp,
        placeholderIcon = "ListMusic",
    ) {
        val size = when (Format.titleStep(list.title)) { 0 -> 34.sp; 1 -> 28.sp; else -> 24.sp }
        BasicText(
            list.title,
            style = TextStyle(
                color = Color.White, fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.ExtraBold,
                letterSpacing = size * -0.03f, textAlign = TextAlign.Center, shadow = shadow,
            ),
        )
        if (list.credit.isNotEmpty()) FitText(
            list.credit,
            TextStyle(color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, shadow = small),
            Modifier.padding(top = 8.dp).fillMaxWidth(),
        )
        if (list.meta.isNotEmpty()) BasicText(
            list.meta.uppercase(), Modifier.padding(top = 6.dp),
            style = TextStyle(
                color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.14.em, textAlign = TextAlign.Center, shadow = small,
            ),
        )
        HeroActions(
            enabled = tracks.isNotEmpty(),
            onShuffle = {
                if (!container.player.state.value.shuffle) container.player.toggleShuffle()
                container.player.playQueue(tracks, tracks.indices.random())
            },
            onPlay = { container.player.playQueue(tracks, 0) },
            onMore = { x, y ->
                container.ui.openContextMenu(
                    x, y,
                    listOf(
                        MenuItem(label = "Add all to queue", action = {
                            container.player.addToQueue(tracks)
                            container.ui.toast("Playlist added to queue")
                        }),
                        MenuItem(label = "Download all", action = { container.downloadFlow.downloadAll(tracks, "this playlist") }),
                    ),
                )
            },
        )
    }
}
