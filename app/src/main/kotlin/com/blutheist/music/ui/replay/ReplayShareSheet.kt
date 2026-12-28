package com.blutheist.music.ui.replay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.FileProvider
import com.blutheist.music.AppContainer
import com.blutheist.music.data.ToastKind
import com.blutheist.music.replay.CardArtist
import com.blutheist.music.replay.CardSong
import com.blutheist.music.replay.ReplayCardInput
import com.blutheist.music.replay.ReplayData
import com.blutheist.music.replay.ReplayFormat
import com.blutheist.music.replay.ReplayPeriod
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.DarkColors
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PopEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

private class DrawnCard(val file: File, val image: ImageBitmap)

private fun cardUri(context: Context, file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun shareImage(context: Context, file: File) {
    val uri = cardUri(context, file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Share your Encore"))
}

/** `ShareSheet` of views/ReplayView.tsx: the 1080×1920 card previewed, then copied or saved. Back or the backdrop closes it. */
@Composable
fun ReplayShareSheet(
    container: AppContainer,
    data: ReplayData,
    period: ReplayPeriod,
    label: String,
    photos: Map<String, String>,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = LocalColors.current.accent
    val still = LocalAppearance.current.reduceMotion
    var card by remember { mutableStateOf<DrawnCard?>(null) }
    var failed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val days = ReplayFormat.activityDays(period, data.days, LocalDate.now())
            val long = period == ReplayPeriod.YEAR || period == ReplayPeriod.ALL
            val run = ReplayFormat.streaks(if (long) data.days else days)
            val argb = accent.toArgb()
            val tone = "${(argb shr 16) and 255} ${(argb shr 8) and 255} ${argb and 255}"
            val input = ReplayCardInput(
                periodLabel = label,
                minutes = Math.round(data.totalMs / 60000.0),
                plays = data.plays.toLong(),
                activeDays = run.active,
                streak = run.longest,
                songs = data.tracks.take(5).map { CardSong(it.title, it.artist, it.thumb) },
                artists = data.artists.take(5).map {
                    CardArtist(it.name, it.thumb?.ifEmpty { null } ?: photos[it.name].orEmpty(), ReplayFormat.fmtHours(it.ms))
                },
                sleeve = data.albums.firstOrNull()?.thumb?.ifEmpty { null },
                label = data.tracks.firstOrNull()?.thumb?.ifEmpty { null },
                colors = tone to tone,
            )
            val png = container.replayCard.render(input)
            val file = container.replayCard.export(png, "Blutheist Encore $label")
            val image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(png, 0, png.size).asImageBitmap() }
            card = DrawnCard(file, image)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }

    fun copy() {
        val ready = card ?: return
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Encore", cardUri(context, ready.file)))
            copied = true
            container.ui.toast("Copied — paste it into a story or a chat")
        } catch (e: Exception) {
            container.ui.toast("Couldn't copy the card", ToastKind.ERROR)
        }
    }

    // As the original on Android: saving hands the picture to the system's share sheet.
    fun save() {
        val ready = card ?: return
        scope.launch {
            try {
                shareImage(context, ready.file)
            } catch (e: Exception) {
                container.ui.toast("Couldn't save the card", ToastKind.ERROR)
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // the backdrop below is the only dimming
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val pop = remember { Animatable(if (still) 1f else 0f) }
        LaunchedEffect(Unit) { pop.animateTo(1f, tween(320, easing = PopEase)) }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f))
                .clickable(interactionSource = null, indication = null) { onClose() }
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier.widthIn(max = 352.dp).fillMaxWidth()
                    .graphicsLayer {
                        alpha = pop.value
                        translationY = 12.dp.toPx() * (1f - pop.value)
                        scaleX = 0.98f + 0.02f * pop.value
                        scaleY = scaleX
                    }
                    .clip(shape)
                    .background(Color(0xFF141416))
                    .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
                    // a tap on the card is not a tap on the backdrop
                    .clickable(interactionSource = null, indication = null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(26.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF0B0B0D)),
                ) { card?.let { Image(it.image, "Your Encore card", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                Column(Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BasicText(
                            "Share your Encore",
                            Modifier.weight(1f),
                            style = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                        )
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = "Close") { onClose() },
                            contentAlignment = Alignment.Center,
                        ) { LucideIcon("X", 20.dp, DarkColors.inkDim) }
                    }
                    val note = TextStyle(color = DarkColors.inkDim, fontSize = 14.sp, lineHeight = 22.sp)
                    BasicText("Your minutes, your top songs and artists, and your top song's record — one card, sized for a story.", Modifier.padding(top = 8.dp), style = note)
                    if (failed) BasicText("The card couldn't be drawn. Close this and try again.", Modifier.padding(top = 16.dp), style = note.copy(color = Color(0xFFFCA5A5)))
                    Column(Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SheetButton(if (copied) "Copied" else "Copy image", if (copied) "Check" else "Copy", true, card != null, ::copy)
                        SheetButton("Save image", "Download", false, card != null, ::save)
                    }
                    BasicText(
                        "A 1080 × 1920 picture, sized for a story. Copy it into a chat, or save it and post it from your phone.",
                        Modifier.padding(top = 24.dp),
                        style = note.copy(fontSize = 12.5.sp, lineHeight = 20.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetButton(text: String, icon: String, white: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ink = if (white) Color.Black else Color.White
    Row(
        Modifier.fillMaxWidth().height(44.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(if (white) Color.White else Color.White.copy(alpha = 0.08f))
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, 16.dp, ink)
        BasicText(text, style = TextStyle(color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
    }
}
