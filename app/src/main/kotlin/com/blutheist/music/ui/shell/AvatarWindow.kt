package com.blutheist.music.ui.shell

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.ToastKind
import com.blutheist.music.ui.components.ProfileAvatar
import com.blutheist.music.ui.components.builtInRes
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.AvatarChoices
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PICTURE_SIZE = 320

/** lib/coverImage.ts: the middle square of the picked picture, as a small JPEG data URL; null if it is not a picture. */
private fun squarePicture(resolver: ContentResolver, uri: Uri): String? = try {
    val source: Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
        // ImageDecoder turns a camera photo the right way up
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / PICTURE_SIZE))
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val small = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / PICTURE_SIZE) }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, small) }
    }
    source?.let {
        val side = minOf(it.width, it.height)
        val square = Bitmap.createBitmap(PICTURE_SIZE, PICTURE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        canvas.drawColor(android.graphics.Color.BLACK)
        val x = (it.width - side) / 2
        val y = (it.height - side) / 2
        canvas.drawBitmap(it, Rect(x, y, x + side, y + side), Rect(0, 0, PICTURE_SIZE, PICTURE_SIZE), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        val out = ByteArrayOutputStream()
        square.compress(Bitmap.CompressFormat.JPEG, 86, out)
        "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
} catch (_: Throwable) { // a huge picture can run out of memory
    null
}

/** components/FloatingWindows.tsx AvatarWindow: the ten pictures, one of your own, or a surprise. */
@OptIn(ExperimentalLayoutApi::class) // FlowRow
@Composable
internal fun AvatarWindow(container: AppContainer) {
    val c = LocalColors.current
    val resolver = LocalContext.current.applicationContext.contentResolver
    val scope = rememberCoroutineScope()
    val session by container.session.info.collectAsStateWithLifecycle()
    val choices by container.avatars.choices.collectAsStateWithLifecycle()
    val key = AvatarChoices.key(session.mode, session.username)
    val choice = key?.let { choices[it] }
    val own = choice?.startsWith("c:") == true
    var busy by remember { mutableStateOf(false) }
    fun change(next: String) {
        if (key != null) container.avatars.set(key, next)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) {
            busy = false
        } else {
            scope.launch {
                val picture = withContext(Dispatchers.IO) { squarePicture(resolver, uri) }
                if (picture != null) change(AvatarChoices.custom(picture)) else container.ui.toast("Couldn't use that picture", ToastKind.ERROR)
                busy = false
            }
        }
    }
    Shell(container, "Profile picture", 420.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ProfileAvatar(container, 96.dp)
            BasicText(
                "Pick one of these, or use a picture from your device. It is kept on this device.",
                Modifier.padding(vertical = 14.dp),
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center),
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AvatarChoices.ALL.chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { a ->
                            val on = choice == AvatarChoices.builtIn(a.id)
                            val res = builtInRes(a.id)
                            Box(
                                Modifier.weight(1f).aspectRatio(1f)
                                    .graphicsLayer { alpha = if (on) 1f else 0.85f }
                                    .border(2.dp, if (on) c.inkHi else Color.Transparent, CircleShape)
                                    .padding(2.dp).clip(CircleShape).background(c.inkHi.copy(alpha = 0.08f))
                                    .clickable(remember { MutableInteractionSource() }, indication = null) { change(AvatarChoices.builtIn(a.id)) }
                                    .semantics {
                                        contentDescription = a.name
                                        selected = on
                                    },
                            ) {
                                if (res != null) Image(painterResource(res), null, Modifier.fillMaxWidth(), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
            FlowRow(
                Modifier.padding(top = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WindowButton(if (own) "Choose another file\u2026" else "Choose from files\u2026", solid = own, enabled = !busy) {
                    busy = true
                    pick.launch("image/*")
                }
                WindowButton("Surprise me", solid = false, enabled = true) { change(AvatarChoices.random()) }
                WindowButton("Done", solid = false, enabled = true) { container.ui.closeFloating() }
            }
        }
    }
}
