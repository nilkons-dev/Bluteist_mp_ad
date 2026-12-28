package com.blutheist.music.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.Track
import com.blutheist.music.data.Playlist
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.TrackJson
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.FitText
import com.blutheist.music.ui.glassStrong
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.delay


/** components/PlaylistPicker.tsx "Add to playlists": tick any number; ones already holding every song stay ticked. */
@Composable
fun PlaylistPickerHost(container: AppContainer) {
    val state = container.ui.state.collectAsStateWithLifecycle()
    val waiting by remember { derivedStateOf { state.value.playlistPicker } }
    val json = waiting ?: return
    val tracks = remember(json) { json.mapNotNull { TrackJson.decode(it) } }
    val close = container.ui::closePlaylistPicker
    ModalFrame(420.dp, close) { PickerPanel(container, tracks, it, close) }
}

@Composable
private fun PickerPanel(container: AppContainer, tracks: List<Track>, modifier: Modifier, close: () -> Unit) {
    val c = LocalColors.current
    val library by container.library.state.collectAsStateWithLifecycle()
    var picked by remember(tracks) { mutableStateOf(emptySet<String>()) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(tracks) {
        focusManager.clearFocus()
        delay(30)
        runQuietly { focus.requestFocus() }
    }
    val what = if (tracks.size == 1) "\"${Format.shortTitle(tracks[0].title)}\"" else "${tracks.size} songs"
    val add = {
        val (_, told) = container.devicePlaylists.addSongsToPlaylists(picked.toList(), tracks)
        if (!told) container.ui.toast("Added to ${picked.size} ${if (picked.size == 1) "playlist" else "playlists"}", ToastKind.SUCCESS)
        close()
    }
    Column(
        modifier
            .glassStrong(16.dp)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = "Add to playlists" }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { close(); true } else false
            }
            .focusRequester(focus)
            .focusable()
            .padding(vertical = 24.dp),
    ) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            BasicText(
                "Add to playlists",
                style = TextStyle(color = c.inkHi, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.45).sp),
            )
            BasicText(
                "Choose where $what should go.",
                Modifier.padding(top = 6.dp),
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 19.5.sp),
            )
        }
        val half = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
        LazyColumn(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().heightIn(max = half),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (library.playlists.isEmpty()) item {
                BasicText(
                    "You don't have any playlists yet.",
                    Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                    style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 19.5.sp),
                )
            }
            items(library.playlists, key = { it.id }) { p ->
                val already = remember(p.tracks, tracks) {
                    val ids = p.tracks.mapTo(HashSet()) { it.id }
                    tracks.all { it.id in ids }
                }
                PickerRow(p, already, already || p.id in picked) {
                    picked = if (p.id in picked) picked - p.id else picked + p.id
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Btn("Cancel", close, variant = BtnVariant.GHOST, corner = 12.dp)
            Btn("Add", add, variant = BtnVariant.ACCENT, enabled = picked.isNotEmpty(), corner = 12.dp)
        }
    }
}

@Composable
private fun PickerRow(p: Playlist, already: Boolean, on: Boolean, toggle: () -> Unit) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier.fillMaxWidth()
            .background(if (pressed) c.inkHi.copy(alpha = 0.06f) else Color.Transparent, RoundedCornerShape(8.dp))
            .toggleable(on, source, indication = null, enabled = !already, role = Role.Checkbox) { toggle() }
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val box = RoundedCornerShape(6.dp)
        Box(
            Modifier.size(20.dp)
                .background(if (on) c.accent.copy(alpha = if (already) 0.6f else 1f) else Color.Transparent, box)
                .border(1.dp, if (on) c.accent.copy(alpha = if (already) 0.6f else 1f) else c.inkHi.copy(alpha = 0.30f), box),
            contentAlignment = Alignment.Center,
        ) { if (on) LucideIcon("Check", 14.dp, c.onPrimary) }
        Column(Modifier.weight(1f)) {
            FitText(p.name, TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 21.sp))
            val n = p.tracks.size
            BasicText(
                if (already) "Already added" else "$n ${if (n == 1) "song" else "songs"}",
                style = TextStyle(color = c.inkDim, fontSize = 12.sp, lineHeight = 18.sp),
            )
        }
    }
}
