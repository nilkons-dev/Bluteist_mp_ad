package com.blutheist.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import com.blutheist.music.AppContainer
import com.blutheist.music.covers.playlistCovers
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.util.Format

/**
 * components/PlaylistStack.tsx: a playlist as a stack of its covers (Your Library, a folder's page).
 * [active] / [onTouch]: the screen keeps which card was touched last. Dragging into folders is not ported.
 */
@Composable
fun PlaylistStack(
    container: AppContainer,
    playlist: Playlist,
    active: Boolean,
    onTouch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val covers = remember(playlist) { listOf(playlist.cover ?: playlist.artistThumb) + playlist.tracks.map { it.thumb } }
    val mosaic = remember(playlist) { playlistCovers(playlist.cover, playlist.artistThumb, playlist.tracks.map { it.thumb }) }
    val pinned = playlist.pinned == true && playlist.folderId.isNullOrEmpty()
    fun menu(x: Float, y: Float) {
        val pin = if (!playlist.folderId.isNullOrEmpty()) emptyList() else listOf(
            MenuItem(
                label = if (pinned) "Unpin playlist" else "Pin playlist",
                icon = if (pinned) "PinOff" else "Pin",
                action = { container.library.togglePinPlaylist(playlist.id) },
            ),
        )
        container.ui.openContextMenu(x, y, pin + container.trackActions.playlistOwnItems(playlist))
    }
    val density = LocalDensity.current.density
    val centre = remember { floatArrayOf(0f, 0f) }
    CoverStack(
        covers = covers,
        mosaic = mosaic,
        title = playlist.name,
        subtitle = (if (pinned) "Pinned · " else "") + Format.plural(playlist.tracks.size, "song", "songs"),
        onOpen = {
            val artist = playlist.artistId
            container.ui.navigate(if (!artist.isNullOrEmpty()) View(ViewName.ARTIST, artist) else View(ViewName.PLAYLIST, playlist.id))
        },
        modifier = modifier.onGloballyPositioned {
            val at = it.boundsInWindow().center
            centre[0] = at.x / density
            centre[1] = at.y / density
        },
        onPlay = if (playlist.tracks.isEmpty()) null else ({ container.player.playQueue(playlist.tracks, 0, playlist.id) }),
        onMenu = { menu(centre[0], centre[1]) },
        onMenuAt = ::menu,
        active = active,
        onTouch = onTouch,
    )
}
