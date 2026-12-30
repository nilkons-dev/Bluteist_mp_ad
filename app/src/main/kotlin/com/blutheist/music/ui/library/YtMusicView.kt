package com.blutheist.music.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.data.YtMusic
import com.blutheist.music.data.YtMusicPlaylistInfo
import com.blutheist.music.ui.components.CoverStack
import com.blutheist.music.ui.components.YtMusicIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.launch

private val RED = Color(0xFFFF0000)

/** Opens a list (or, with null, the home page) in the YouTube Music app or a browser. */
internal fun openOnYtMusic(context: Context, id: String?) {
    val url = if (id == null) "https://music.youtube.com" else "https://music.youtube.com/playlist?list=" + Uri.encode(id)
    runQuietly { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** One YouTube Music playlist as a stack of covers; the Library page shows the same ones. */
internal fun ytMusicEntry(container: AppContainer, p: YtMusicPlaylistInfo, context: Context, density: Float, inLibrary: Boolean = false) =
    Entry("yt:${p.id}") { modifier ->
        val isLiked = p.id == YtMusic.LIKED
        var at by remember { mutableStateOf(Offset.Zero) }
        fun menu(x: Float, y: Float) = container.ui.openContextMenu(x, y, listOfNotNull(
            MenuItem("Open in YouTube Music", icon = "ExternalLink", action = { openOnYtMusic(context, p.id) }),
            if (!inLibrary) null else MenuItem("Remove from Library", icon = "Trash2", danger = true, separatorBefore = true, action = {
            container.hiddenLists.hide("yt:${p.id}")
            container.ui.toast("Removed from your library")
        }),
        ))
        CoverStack(
            covers = listOf(if (isLiked) null else p.thumb),
            title = p.name,
            subtitle = if (isLiked) "Liked on YouTube Music" else p.subtitle.ifEmpty { "Playlist" },
            fallback = "ListMusic",
            onOpen = { container.ui.navigate(View(ViewName.YTMUSIC, p.id)) },
            modifier = modifier.onGloballyPositioned { at = it.positionInWindow() },
            onMenu = { menu(at.x / density, at.y / density) },
            sleeveArt = if (isLiked) ({ LikedSleeve(RED) }) else null,
        )
    }

/** The connected YouTube Music account's playlists, Liked Music first. */
@Composable
internal fun YtMusicView(container: AppContainer) {
    val account by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val status = account.status
    val problem = status.problem
    val c = LocalColors.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val scope = rememberCoroutineScope()
    val covers = ytMusicCovers(container)
    var refreshing by remember { mutableStateOf(false) }
    var moreAt by remember { mutableStateOf(Offset.Zero) }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try { runQuietly { container.ytMusicHub.refresh() } } finally { refreshing = false }
        }
    }
    LaunchedEffect(Unit) { if (container.ytMusicHub.state.value.status.connected) refresh() }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 64.dp)) {
        item(key = "hero") {
            val off = !status.connected || problem != null
            val kind = when {
                !status.connected -> "Not connected"
                problem != null -> "Needs attention"
                else -> status.name?.let { "Connected as $it" } ?: "Connected"
            }
            val facts = when {
                off -> problem ?: "Sign in to YouTube Music, and your playlists and Liked Music show up here."
                account.playlists.isNotEmpty() -> Format.plural(account.playlists.size, "playlist", "playlists")
                refreshing -> "Reading your library"
                else -> "No playlists yet"
            }
            WallHero(
                "ListMusic", kind, "YouTube Music", if (off) emptyList() else covers, scroll, AnnotatedString(facts),
                mark = { YtMusicIcon(24.dp) }, glow = RED,
            ) {
                if (!status.connected) {
                    HeroRound("Link2", "Connect YouTube Music", !account.connecting) { container.connectYtMusic() }
                } else {
                    HeroRound("RefreshCw", "Refresh", !refreshing) { refresh() }
                    Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                        HeroRound("MoreHorizontal", "More options", true) {
                            container.ui.openContextMenu(
                                moreAt.x / density, moreAt.y / density,
                                listOf(
                                    MenuItem("Open YouTube Music", icon = "ExternalLink", action = { openOnYtMusic(context, null) }),
                                    MenuItem("Sign in again", icon = "RefreshCw", action = { container.connectYtMusic() }),
                                    MenuItem("Disconnect YouTube Music", icon = "Unplug", danger = true, separatorBefore = true, action = container::askToDisconnectYtMusic),
                                ),
                            )
                        }
                    }
                }
            }
        }
        if (status.connected) {
            item(key = "title") {
                BasicText(
                    "Playlists", Modifier.padding(start = 14.dp, end = 14.dp, top = 32.dp, bottom = 16.dp),
                    style = TextStyle(color = c.inkHi, fontSize = 19.sp, fontWeight = FontWeight.Bold),
                )
            }
            if (account.playlists.isNotEmpty()) stackRows("yt", account.playlists.map { ytMusicEntry(container, it, context, density) })
        }
    }
}
