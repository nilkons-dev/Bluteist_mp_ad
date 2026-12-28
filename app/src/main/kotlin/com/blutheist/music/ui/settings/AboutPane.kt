package com.blutheist.music.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.BuildConfig
import com.blutheist.music.R
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.ui.components.EyeLogo

/** .st-about: the stacked lockup, the version, then AboutBody, centred on one card. */
@Composable
fun AboutPane(modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val shape = RoundedCornerShape(20.dp)
    val star = remember { PathParser().parsePathString(AboutText.STAR).toPath() }
    val invert = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)),
        )
    }
    val centred = TextStyle(color = c.inkHi, textAlign = TextAlign.Center)
    Column(
        modifier.fillMaxWidth()
            .background(c.inkHi.copy(alpha = 0.045f), shape)
            .border(1.dp, c.inkHi.copy(alpha = 0.07f), shape)
            .padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EyeLogo(51.dp, reduce = { true }, interactive = false)
        Spacer(Modifier.height(13.dp))
        Image(
            painterResource(R.drawable.blutheist_wordmark), "Blutheist", Modifier.height(30.dp),
            contentScale = ContentScale.Fit, colorFilter = if (light) invert else null,
        )
        BasicText(
            "Version ${BuildConfig.VERSION_NAME}",
            Modifier.padding(top = 20.dp).background(c.inkHi.copy(alpha = 0.07f), CircleShape).padding(horizontal = 11.dp, vertical = 4.dp),
            style = TextStyle(color = c.inkHi.copy(alpha = 0.85f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        )
        BasicText(
            AboutText.TAGLINE, Modifier.padding(top = 8.dp),
            style = centred.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.01.em),
        )
        BasicText(
            AboutText.INTRO, Modifier.padding(top = 14.dp),
            style = centred.copy(color = c.inkDim, fontSize = 13.5.sp, lineHeight = 22.3.sp),
        )
        Column(Modifier.fillMaxWidth().padding(top = 20.dp)) {
            AboutText.SECTIONS.forEachIndexed { i, (title, body) ->
                Row(Modifier.padding(top = if (i > 0) 14.dp else 0.dp)) {
                    Canvas(Modifier.padding(top = 3.dp).size(14.dp)) {
                        translate(size.width / 2, size.height / 2) {
                            scale(size.width / 12f, size.height / 12f, pivot = Offset.Zero) {
                                drawPath(star, c.inkHi)
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        BasicText(title, style = TextStyle(color = c.inkHi, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold))
                        BasicText(body, Modifier.padding(top = 2.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 20.sp))
                    }
                }
            }
        }
        BasicText(
            AboutText.CLOSING, Modifier.padding(top = 22.dp, bottom = 4.dp),
            style = centred.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.02.em),
        )
    }
}
