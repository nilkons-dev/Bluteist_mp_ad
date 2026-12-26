package com.blutheist.music.ui.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Artwork as ArtworkUrl

/* What the album and artist pages share (views/AlbumView.tsx, ArtistView.tsx). */

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.tap(onClick: () -> Unit): Modifier = combinedClickable(null, null, onClick = onClick)

/**
 * The full-bleed cover with its scrim into the page colour ([stops]: position to alpha), [content] centred over its
 * lower edge, and the page colour fading on behind the first rows below it.
 */
@Composable
internal fun CollectionHero(
    thumb: String,
    pageBg: Color,
    stops: List<Pair<Float, Float>>,
    top: Dp,
    placeholderIcon: String?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalColors.current
    Box(
        Modifier.fillMaxWidth().drawBehind {
            val tail = 360.dp.toPx()
            drawRect(
                Brush.verticalGradient(
                    0f to pageBg, 0.45f to pageBg.copy(alpha = 0.55f), 1f to pageBg.copy(alpha = 0f),
                    startY = size.height, endY = size.height + tail,
                ),
                topLeft = Offset(0f, size.height), size = Size(size.width, tail),
            )
        },
    ) {
        Box(Modifier.matchParentSize()) {
            if (thumb.isNotEmpty()) {
                Artwork(remember(thumb) { ArtworkUrl.upgrade(thumb, 1200) }, Modifier.fillMaxSize(), radius = 0.dp)
            } else {
                Box(Modifier.fillMaxSize().background(c.inkHi.copy(alpha = 0.04f)), Alignment.Center) {
                    if (placeholderIcon != null) LucideIcon(placeholderIcon, 48.dp, c.inkHi.copy(alpha = 0.3f))
                }
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(*stops.map { (at, alpha) -> at to pageBg.copy(alpha = alpha) }.toTypedArray()),
                ),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = top, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

/** Shuffle, Play and ⋯ on the hero; [onMore] gets the menu's place in dp. */
@Composable
internal fun HeroActions(enabled: Boolean, onShuffle: () -> Unit, onPlay: () -> Unit, onMore: (Float, Float) -> Unit) {
    val density = LocalDensity.current.density
    var moreAt by remember { mutableStateOf(Offset.Zero) }
    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HeroButton("Shuffle", "Shuffle", enabled, onShuffle)
        Row(
            Modifier.alpha(if (enabled) 1f else 0.4f).height(44.dp)
                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
                .tap { if (enabled) onPlay() }.padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LucideIcon("Play", 18.dp, Color.White, fill = Color.White)
            BasicText("Play", style = TextStyle(color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold))
        }
        Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
            HeroButton("MoreHorizontal", "More options", true) { onMore(moreAt.x / density, moreAt.y / density) }
        }
    }
}

@Composable
private fun HeroButton(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.alpha(if (enabled) 1f else 0.4f).size(44.dp)
            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
            .semantics { contentDescription = label }
            .tap { if (enabled) onClick() },
        contentAlignment = Alignment.Center,
    ) { LucideIcon(icon, 18.dp, Color.White) }
}

/** "About the …": three lines, then More / Less. */
@Composable
internal fun AboutSection(title: String, text: String, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    var expanded by remember(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        BasicText(
            title, Modifier.padding(bottom = 8.dp),
            style = TextStyle(color = c.inkHi, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        )
        BasicText(
            text,
            if (clipped) Modifier.tap { expanded = !expanded } else Modifier,
            style = TextStyle(color = c.inkDim, fontSize = 14.5.sp, lineHeight = 23.5.sp),
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded && it.hasVisualOverflow) clipped = true },
        )
        if (clipped) BasicText(
            if (expanded) "Less" else "More",
            Modifier.padding(top = 4.dp).tap { expanded = !expanded },
            style = TextStyle(color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}
