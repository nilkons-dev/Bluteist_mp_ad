package com.blutheist.music.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.blutheist.music.AppContainer
import com.blutheist.music.data.Backup
import com.blutheist.music.data.BackupException
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** The system file pickers behind Export and Import; the work runs in the app scope, so leaving Settings keeps it going. */
class DataPickers(val export: () -> Unit, val import: () -> Unit)

@Composable
fun rememberDataPickers(container: AppContainer): DataPickers {
    val resolver = LocalContext.current.applicationContext.contentResolver
    fun run(failed: String, work: suspend () -> Unit) {
        container.scope.launch(Dispatchers.IO) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                container.ui.toast(e.message ?: failed, ToastKind.ERROR)
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) run("Export failed") {
            container.writer.flushAll()
            val bytes = container.backup.exportText().toByteArray()
            val out = resolver.openOutputStream(uri, "wt") ?: throw BackupException("Export failed")
            out.use { it.write(bytes) }
            container.ui.toast("Backup saved", ToastKind.SUCCESS)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run("Import failed") {
            val input = resolver.openInputStream(uri) ?: throw BackupException("Import failed")
            val bytes = input.use { stream ->
                val all = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (all.size() <= Backup.MAX_BACKUP_BYTES) {
                    val n = stream.read(chunk)
                    if (n < 0) break
                    all.write(chunk, 0, n)
                }
                all.toByteArray()
            }
            container.writer.flushAll()
            val months = container.backup.import(bytes.decodeToString(), bytes.size.toLong())
            val history = if (months > 0) " ($months months of history)" else ""
            container.ui.toast("Backup restored$history", ToastKind.SUCCESS)
        }
    }
    return DataPickers(
        export = { save.launch(container.backup.suggestedName()) },
        import = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
    )
}

private fun reset(container: AppContainer) {
    container.scope.launch {
        try {
            withContext(Dispatchers.Main.immediate) { container.flows.resetData() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            container.ui.toast("Couldn't reset app data", ToastKind.ERROR)
        }
    }
}

/** A guest has no cloud copy, so that case says so before anything is erased. */
private fun askReset(container: AppContainer) {
    val guest = container.accounts.sessionInfo().mode == "guest"
    container.ui.openDialog(
        DialogRequest(
            title = if (guest) "You're using Blutheist as a guest" else "Reset local data?",
            body = if (guest) {
                "Your data lives only on this device. Deleting it now can't be undone. There's no cloud backup."
            } else {
                "Your local Blutheist data will be removed from this device. Your account and cloud backup won't be deleted. " +
                    "Sign in again and everything restores. Downloaded audio files are not touched."
            },
            confirmLabel = if (guest) "Delete anyway" else "Reset local data",
            cancelLabel = if (guest) "Keep my data" else null,
            danger = true,
            onConfirm = { reset(container) },
        ),
    )
}

/** .st-btn.danger: the original's Reset button; the whole row presses it. */
@Composable
private fun ResetPill() {
    BasicText(
        "Reset",
        Modifier.background(Color(0x24F87171), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
        style = TextStyle(color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    )
}

fun dataGroups(container: AppContainer, pickers: DataPickers): List<SetGroup> {
    val go: @Composable () -> Unit = { LucideIcon("ChevronRight", 18.dp, LocalColors.current.inkDim) }
    return listOf(
        SetGroup(
            "Listening",
            rows = listOf(
                SetRow("BarChart3", "Encore", "Your listening, replayed over time", control = go,
                    onClick = { container.ui.navigate(View(ViewName.REPLAY)) }),
            ),
        ),
        SetGroup(
            "Backups",
            rows = listOf(
                SetRow("FileUp", "Export data", "Write a backup of your library and history", control = go,
                    onClick = { pickers.export() }),
                SetRow("FileDown", "Import data", "Restore a backup, replacing what's here", control = go,
                    onClick = {
                        container.ui.openDialog(
                            DialogRequest(
                                title = "Import a backup?",
                                body = "Your current library, playlists and history will be replaced by the backup's.",
                                confirmLabel = "Choose file",
                                danger = true,
                                onConfirm = { pickers.import() },
                            ),
                        )
                    }),
            ),
        ),
        SetGroup(
            "Start over",
            rows = listOf(
                SetRow("Trash2", "Reset app data", "Erase library, playlists, history and settings on this device",
                    words = "Reset", danger = true, control = { ResetPill() }, onClick = { askReset(container) }),
            ),
        ),
    )
}
