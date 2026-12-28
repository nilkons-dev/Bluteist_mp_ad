package com.blutheist.music.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.R
import com.blutheist.music.data.shownName
import com.blutheist.music.util.AvatarChoices
import com.blutheist.music.util.AvatarLetter
import kotlin.math.roundToInt

internal fun builtInRes(id: String): Int? = when (id) {
    "01_leaping_cat" -> R.drawable.avatar_01_leaping_cat
    "02_big_ears" -> R.drawable.avatar_02_big_ears
    "03_sleepy_cat" -> R.drawable.avatar_03_sleepy_cat
    "04_hypno_cat" -> R.drawable.avatar_04_hypno_cat
    "05_curious_cat" -> R.drawable.avatar_05_curious_cat
    "06_long_legs" -> R.drawable.avatar_06_long_legs
    "07_sly_cat" -> R.drawable.avatar_07_sly_cat
    "08_peeping_cat" -> R.drawable.avatar_08_peeping_cat
    "09_grumpy_cat" -> R.drawable.avatar_09_grumpy_cat
    "10_shy_cat" -> R.drawable.avatar_10_shy_cat
    else -> null
}

private fun decodeCustom(dataUrl: String): ImageBitmap? = try {
    val b = Base64.decode(dataUrl.substringAfter("base64,", ""), Base64.DEFAULT)
    BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
} catch (_: Exception) { null }

/**
 * components/ProfileAvatar.tsx: the round profile picture, the coloured letter until the person has one.
 * The top bar's button and the account card in Settings draw the same one.
 */
@Composable
fun ProfileAvatar(container: AppContainer, size: Dp, modifier: Modifier = Modifier) {
    val session by container.session.info.collectAsStateWithLifecycle()
    val choices by container.avatars.choices.collectAsStateWithLifecycle()
    val key = AvatarChoices.key(session.mode, session.username)
    val choice = key?.let { choices[it] }
    // a profile with no picture yet gets one of the ten, once
    LaunchedEffect(key, choice) { if (key != null && choice == null) container.avatars.ensure(key) }
    val shown = shownName(session)
    val letter = remember(session.mode, session.username, shown) { AvatarLetter.of(session.mode == "account", session.username, shown) }
    val builtIn = AvatarChoices.builtInId(choice)?.let(::builtInRes)
    val custom = remember(choice) { AvatarChoices.customDataUrl(choice)?.let(::decodeCustom) }
    val hasPicture = builtIn != null || custom != null
    Box(
        modifier.size(size).clip(CircleShape).background(if (hasPicture) Color(0xFF151515) else Color(letter.first)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            builtIn != null -> Image(painterResource(builtIn), null, Modifier.size(size), contentScale = ContentScale.Crop)
            custom != null -> Image(custom, null, Modifier.size(size), contentScale = ContentScale.Crop)
            else -> {
                val px = (size.value * 0.46f).roundToInt().sp
                BasicText(letter.second, style = TextStyle(color = Color(0, 0, 0, 217), fontSize = px, fontWeight = FontWeight.SemiBold, lineHeight = px))
            }
        }
    }
}
