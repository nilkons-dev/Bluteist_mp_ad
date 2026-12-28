package com.blutheist.music.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.data.DownloadQuality
import com.blutheist.music.data.Settings
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.library.FolderBrowserSheet
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the Library rows need from the screen: the folder count, the folder sheet and the rescan. */
class LibraryActions(val summary: String?, val add: () -> Unit, val rescan: () -> Unit)

@Composable
fun rememberLibraryActions(container: AppContainer): LibraryActions {
    val context = LocalContext.current
    var folders by remember { mutableStateOf<Int?>(null) }
    var changes by remember { mutableIntStateOf(0) }
    var browsing by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(changes) { folders = container.localLibrary.read().folders.size }

    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val next = waiting
        waiting = null
        if (granted) next?.invoke() else container.ui.toast("Allow access to your music first", ToastKind.INFO)
    }
    fun allowed(next: () -> Unit) {
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            next()
        } else {
            waiting = next
            ask.launch(permission)
        }
    }
    // the app's scope: leaving Settings must not stop a scan half way
    fun run(failed: String, work: suspend () -> Unit) {
        container.scope.launch(Dispatchers.IO) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                container.ui.toast(failed, ToastKind.ERROR)
            }
            changes++
        }
    }
    suspend fun scan() {
        container.localLibrary.scan(container.settings.state.value.filterNonMusicAudio)
    }

    if (browsing) FolderBrowserSheet(container) { dir ->
        browsing = false
        if (dir != null) run("Couldn't import that folder") {
            container.ui.toast("Importing folder\u2026", ToastKind.INFO)
            if (container.localLibrary.addFolders(listOf(dir)).added.isEmpty()) {
                container.ui.toast("That folder is already in your library", ToastKind.INFO)
            } else {
                container.settings.setLocalMusicFolder(dir)
                scan()
                container.ui.toast("Local library scanned", ToastKind.SUCCESS)
            }
        }
    }

    val summary = folders?.let { n -> if (n == 0) "No folders imported yet" else "$n folder${if (n == 1) "" else "s"} imported" }
    return LibraryActions(
        summary = summary,
        add = { allowed { browsing = true } },
        rescan = {
            allowed {
                run("Rescan failed") {
                    if (container.localLibrary.read().folders.isEmpty()) {
                        container.ui.toast("Import a local folder first", ToastKind.INFO)
                    } else {
                        container.ui.toast("Rescanning local library\u2026", ToastKind.INFO)
                        scan()
                        container.ui.toast("Local library updated", ToastKind.SUCCESS)
                    }
                }
            }
        },
    )
}

private val QUALITY = mapOf(DownloadQuality.STANDARD to "Standard", DownloadQuality.HIGH to "High", DownloadQuality.LOSSLESS to "Lossless")

/** No "Download folder" row: the original hides it on Android. */
fun libraryGroups(container: AppContainer, s: Settings, actions: LibraryActions): List<SetGroup> {
    val set = container.settings
    val go: @Composable () -> Unit = { LucideIcon("ChevronRight", 18.dp, LocalColors.current.inkDim) }
    val exported: @Composable () -> Unit = {
        BasicText("Music/Blutheist", style = TextStyle(color = LocalColors.current.inkDim, fontSize = 12.sp))
    }
    return listOf(
        SetGroup(
            "Local music",
            rows = listOf(
                SetRow("FolderOpen", "Local music folders", actions.summary ?: "Your imported collections", control = go,
                    onClick = { container.ui.navigate(View(ViewName.LOCAL)) }),
                SetRow("FolderPlus", "Add a folder", "Import music folders. A parent folder brings its music subfolders along",
                    control = go, onClick = { actions.add() }),
                SetRow("RefreshCw", "Rescan library", "Re-read tags and artwork from every imported folder",
                    control = go, onClick = { actions.rescan() }),
                SetRow(
                    "Filter", "Filter non-music audio", "Hide clips, recordings and voice notes (applies on rescan)",
                    toggle = Flip(s.filterNonMusicAudio, { v ->
                        set.setFilterNonMusicAudio(v)
                        actions.rescan()
                    }),
                ),
            ),
        ),
        SetGroup(
            "Downloads",
            rows = listOf(
                SetRow(
                    "Download", "Download quality", "What a saved track costs on disk", words = QUALITY.values.joinToString(" "),
                    body = {
                        Choice("Download quality", s.downloadQuality, DownloadQuality.entries.toList(), { QUALITY.getValue(it) }, set::setDownloadQuality)
                    },
                ),
                SetRow(
                    "FileMusic", "Export compatible downloads",
                    "Also save them into your Music library (Music/Blutheist), so other players can use the files. Otherwise downloads stay inside Blutheist",
                    control = if (s.exportDownloads) exported else null,
                    toggle = Flip(s.exportDownloads, set::setExportDownloads),
                ),
            ),
        ),
    )
}
