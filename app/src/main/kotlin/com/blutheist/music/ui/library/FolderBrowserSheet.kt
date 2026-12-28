package com.blutheist.music.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.DirListing
import com.blutheist.music.backend.StorageRoot
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** mobile/FolderBrowser.tsx: the phone's "choose folder" sheet. [onDone] gets the folder's path, or null if dismissed. */
@Composable
internal fun FolderBrowserSheet(container: AppContainer, onDone: (String?) -> Unit) {
    var roots by remember { mutableStateOf(emptyList<StorageRoot>()) }
    var listing by remember { mutableStateOf<DirListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    suspend fun load(dir: String) {
        busy = true
        error = null
        try {
            listing = withContext(Dispatchers.IO) { container.folderBrowse.list(dir) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e.message ?: "Couldn't open that folder"
        }
        busy = false
    }
    fun open(dir: String) { scope.launch { load(dir) } }

    // start where music usually is: Internal storage > Music, else the storage root itself
    LaunchedEffect(Unit) {
        roots = withContext(Dispatchers.IO) { container.folderBrowse.roots() }
        val internal = roots.firstOrNull()
        if (internal == null) {
            busy = false
        } else {
            load(internal.path + "/Music")
            if (listing?.readable != true) load(internal.path)
        }
    }

    val c = LocalColors.current
    val still = LocalAppearance.current.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(if (still) 0 else 220, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))) }
    val screen = LocalConfiguration.current.screenHeightDp.dp

    Dialog(onDismissRequest = { onDone(null) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(null, null) { onDone(null) }, Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = screen * 0.55f, max = screen * 0.88f)
                    .graphicsLayer {
                        val t = shown.value
                        alpha = t
                        translationY = (1f - t) * 10.dp.toPx()
                        scaleX = 0.97f + 0.03f * t
                        scaleY = 0.97f + 0.03f * t
                    }
                    .background(c.elevated, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    // taps on the sheet itself don't close it
                    .clickable(null, null) {},
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        BasicText("Choose a folder", style = TextStyle(color = c.inkHi, fontSize = 17.sp, fontWeight = FontWeight.Bold))
                        BasicText(
                            listing?.path ?: "Pick a storage", style = TextStyle(color = c.inkFaint, fontSize = 12.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier.size(40.dp).press(1f) { onDone(null) }.background(c.inkHi.copy(alpha = 0.06f), CircleShape),
                        Alignment.Center,
                    ) { LucideIcon("X", 20.dp, c.ink) }
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (root in roots) SheetChip("HardDrive", root.label) { open(root.path) }
                    listing?.parent?.let { up -> SheetChip("ArrowUp", "Up") { open(up) } }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                    val now = listing
                    val note = TextStyle(color = c.inkFaint, fontSize = 14.sp)
                    val pad = Modifier.padding(horizontal = 16.dp, vertical = 24.dp)
                    if (busy) item { BasicText("Loading\u2026", pad, style = note) }
                    error?.let { item { BasicText(it, pad, style = note) } }
                    if (!busy && now != null && !now.readable) item {
                        BasicText("Blutheist can't read this folder. Allow music access in the system prompt, or pick another folder.", pad, style = note)
                    }
                    if (!busy && now != null) items(now.dirs, key = { it.path }) { d ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(null, null) { open(d.path) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            LucideIcon("Folder", 20.dp, c.inkDim)
                            BasicText(
                                d.name, Modifier.weight(1f), style = TextStyle(color = c.ink, fontSize = 15.sp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (d.audio > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                LucideIcon("Music2", 14.dp, c.inkFaint)
                                BasicText(d.audio.toString(), style = TextStyle(color = c.inkFaint, fontSize = 12.sp))
                            }
                            LucideIcon("ChevronRight", 16.dp, c.inkGhost)
                        }
                    }
                    if (!busy && now != null && now.readable && now.dirs.isEmpty()) item { BasicText("No subfolders here.", pad, style = note) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.10f)))
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BasicText(
                        listing?.let { Format.plural(it.audioCount, "song", "songs") + " in this folder" }.orEmpty(),
                        Modifier.weight(1f), style = TextStyle(color = c.inkDim, fontSize = 13.sp),
                    )
                    val ready = listing != null
                    Row(
                        Modifier.alpha(if (ready) 1f else 0.4f).press(0.95f, enabled = ready) { listing?.let { onDone(it.path) } }
                            .background(c.primary, CircleShape).height(44.dp).padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LucideIcon("Check", 20.dp, c.onPrimary)
                        BasicText("Use this folder", style = TextStyle(color = c.onPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetChip(icon: String, label: String, onClick: () -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.press(1f, onClick = onClick).background(c.inkHi.copy(alpha = 0.07f), CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LucideIcon(icon, 16.dp, c.ink)
        BasicText(label, style = TextStyle(color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
    }
}
