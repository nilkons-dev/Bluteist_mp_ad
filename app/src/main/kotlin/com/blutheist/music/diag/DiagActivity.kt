package com.blutheist.music.diag

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.blutheist.music.BlutheistApp
import java.io.File
import kotlin.concurrent.thread

private const val LIMIT = 90_000

/** DIAG (temporary): keeps the last crash on disk, so the next launch can report it. */
fun installDiag(app: Application) {
    val before = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
        try {
            File(app.filesDir, "diag_crash.txt")
                .writeText(DiagLog.clean("${java.util.Date()} [${t.name}]\n${e.stackTraceToString().take(8000)}\n--- events ---\n${DiagLog.dump().takeLast(6000)}"))
        } catch (_: Throwable) {
        }
        before?.uncaughtException(t, e)
    }
    DiagLog.log("app", "process start")
}

private fun section(name: String, body: () -> String): String =
    "\n===== $name =====\n" + try { body() } catch (e: Throwable) { "unavailable: $e" }

private fun report(app: BlutheistApp): String {
    val head = section("device") {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val grants = listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_EXTERNAL_STORAGE)
            .joinToString { "${it.substringAfterLast('.')}=${app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED}" }
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}\n" +
            "app ${info.versionName}, debug=${app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0}\n" +
            "free RAM ${memory.availMem shr 20} MB, low=${memory.lowMemory}, free disk ${app.filesDir.usableSpace shr 20} MB\n$grants"
    }
    val library = section("library") {
        val s = app.container.library.state.value
        "liked=${s.liked.size} playlists=${s.playlists.size} folders=${s.folders.size} downloads=" +
            s.downloads.values.groupingBy { it.status }.eachCount()
    }
    val exits = section("past exits") {
        if (Build.VERSION.SDK_INT < 30) "needs Android 11" else
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 8)
                .joinToString("\n") { "${java.util.Date(it.timestamp)} reason=${it.reason} status=${it.status} ${it.description.orEmpty()}" }
    }
    val crash = section("last crash") { File(app.filesDir, "diag_crash.txt").let { if (it.exists()) it.readText() else "none" } }
    val events = section("events") { DiagLog.dump().takeLast(30_000) }
    val fixed = head + library + exits + crash + events
    val log = section("logcat") {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "2000"))
        p.inputStream.bufferedReader().readLines().joinToString("\n") { DiagLog.clean(it.take(400)) }
    }
    return fixed + log.takeLast((LIMIT - fixed.length).coerceAtLeast(5_000))
}

class DiagActivity : ComponentActivity() {
    private var text by mutableStateOf("Collecting…")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refresh()
        setContent {
            Column(Modifier.fillMaxSize().background(Color(0xFF101014)).safeDrawingPadding().padding(12.dp)) {
                Text("Debug report", color = Color.White, fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = ::copy) { Text("Copy") }
                    Button(onClick = ::share) { Text("Share file") }
                    Button(onClick = ::refresh) { Text("Refresh") }
                    Button(onClick = ::reset) { Text("Clear") }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    // only the start and the end are drawn: the whole text is too long to lay out smoothly
                    val shown = if (text.length > 12_000) text.take(4_000) + "\n\n…\n\n" + text.takeLast(8_000) else text
                    Text(shown, color = Color(0xFFCCCCCC), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    private fun refresh() {
        text = "Collecting…"
        val app = application as BlutheistApp
        thread {
            val out = report(app)
            runOnUiThread { text = out }
        }
    }

    private fun copy() {
        try {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("debug", text))
            Toast.makeText(this, "Copied ${text.length} characters", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Copy failed, use Share file", Toast.LENGTH_LONG).show()
        }
    }

    private fun share() {
        try {
            val file = File(cacheDir, "exports/blutheist-debug.txt").apply { parentFile?.mkdirs(); writeText(text) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Debug report"))
        } catch (e: Exception) {
            Toast.makeText(this, "Share failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun reset() {
        DiagLog.clear()
        File(filesDir, "diag_crash.txt").delete()
        Runtime.getRuntime().exec(arrayOf("logcat", "-c"))
        refresh()
    }
}

/** DIAG: opened from the drawer menu. */
fun openDiag(context: Context) = context.startActivity(Intent(context, DiagActivity::class.java))
