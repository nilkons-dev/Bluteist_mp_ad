package com.blutheist.music.ui.shell

import com.blutheist.music.util.runQuietly
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.blutheist.music.AppContainer
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.MenuSubject
import com.blutheist.music.ui.MenuEntry
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.menuEntries
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Artwork as ArtworkUrl

private val MenuEase = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)
private val Sheet = Color(24, 24, 27)
private val LightSheet = Color(255, 253, 248)
private val LightDrop = Color(58, 44, 18)
private val DangerInk = Color(0xFFFF8589)
private val DangerInkLight = Color(0xFFC62828)
private val DangerLight = Color(229, 72, 77)

/** Cover lights already read, by thumb (main thread only). */
private val Lights = HashMap<String, ImageBitmap>()

/** Where the open sheets are, in window pixels: a press anywhere else dismisses the menu. */
class MenuBounds {
    var main: Rect = Rect.Zero
    var sub: Rect = Rect.Zero
    /** buttons that toggle their own menu: a press on one is left to its click (CreateMenu's stopPropagation) */
    val anchors = HashMap<String, Rect>()
}

val LocalMenuBounds = staticCompositionLocalOf<MenuBounds?> { null }

/**
 * components/ContextMenu.tsx as the phone shows it (mobile.css `.menu.fixed`): a solid sheet at the
 * bottom of the screen, whatever x/y the opener gave; a row's own menu is a second sheet over it.
 * It rises from below over a dimmed scrim that takes every outside tap (the shell blurs what is behind).
 */
@Composable
fun ContextMenuHost(container: AppContainer, bounds: MenuBounds) {
    val state = container.ui.state.collectAsStateWithLifecycle()
    val current by remember { derivedStateOf { state.value.contextMenu } }
    val menu = current ?: return
    val focusManager = LocalFocusManager.current
    // A fresh sheet for every menu opened, so it fades in again even when one was already up.
    key(System.identityHashCode(menu)) {
        var sub by remember { mutableStateOf<Int?>(null) }
        val children = sub?.let { menu.items.getOrNull(it)?.children }
        LaunchedEffect(Unit) { focusManager.clearFocus() }
        if (children == null) bounds.sub = Rect.Zero
        val close = container.ui::closeContextMenu
        val still = LocalAppearance.current.reduceMotion
        val dim = remember { Animatable(if (still) 1f else 0f) }
        LaunchedEffect(Unit) { dim.animateTo(1f, tween(220)) }
        // nothing under the menu can be touched; a tap (on release) closes it
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = 0.38f * dim.value) }
                .pointerInput(Unit) { detectTapGestures { close() } },
        )
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
            MenuSheet(container, menu.items, sub, { sub = it }, false, close, { bounds.main = it }, Modifier.align(Alignment.BottomCenter))
            if (children != null) {
                key(sub) {
                    MenuSheet(container, children, null, { sub = null }, true, close, { bounds.sub = it }, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

@Composable
private fun MenuSheet(
    container: AppContainer,
    items: List<MenuItem>,
    openIndex: Int?,
    setSub: (Int?) -> Unit,
    isSub: Boolean,
    close: () -> Unit,
    place: (Rect) -> Unit,
    modifier: Modifier,
) {
    val c = LocalColors.current
    val look = LocalAppearance.current
    val dark = look.dark
    val reduce = look.reduceMotion
    val subject = remember(items) { items.firstNotNullOfOrNull { it.subject } }
    val thumb = subject?.thumb?.takeIf { it.isNotEmpty() }
    var light by remember(thumb) { mutableStateOf(thumb?.let { Lights[it] }) }
    val rise = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (thumb != null && light == null) {
            val load = launch {
                val px = container.artworkLoader.pixels(ArtworkUrl.upgrade(thumb), 8) ?: return@launch
                val bitmap = android.graphics.Bitmap.createBitmap(px, 8, 8, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                if (Lights.size >= 64) Lights.clear()
                Lights[thumb] = bitmap
                light = bitmap
            }
            // the sheet rises already in the cover's colour; a slow cover holds it back only briefly
            withTimeoutOrNull(250) { load.join() }
        }
        rise.animateTo(1f, tween(260, easing = MenuEase))
    }
    val entries = remember(items) {
        menuEntries(items, { it.subject != null }, { it.separatorBefore }, { it.header }, subject != null)
    }
    val firstRow = remember(entries) { entries.firstOrNull { it is MenuEntry.Row && !items[it.index].disabled }?.index }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (firstRow != null) runQuietly { first.requestFocus() } }

    // The one light under the rows: the pressed row, else the row whose menu is open, else the keyboard's.
    val spots = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    var pressed by remember { mutableStateOf<Int?>(null) }
    var keyed by remember { mutableStateOf<Int?>(null) }
    val lit = pressed ?: openIndex ?: keyed
    val target = lit?.takeIf { !items[it].disabled }
    val spot = target?.let { spots[it] }
    val y = remember { Animatable(0f) }
    val h = remember { Animatable(0f) }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(spot) {
        if (spot != null && (glow.value == 0f || reduce)) { // from off it appears on its row
            y.snapTo(spot.first)
            h.snapTo(spot.second)
        } else if (spot != null) {
            kotlinx.coroutines.coroutineScope {
                launch { y.animateTo(spot.first, tween(190, easing = MenuEase)) }
                launch { h.animateTo(spot.second, tween(190, easing = MenuEase)) }
            }
        }
    }
    LaunchedEffect(spot != null) { glow.animateTo(if (spot != null) 1f else 0f, tween(if (reduce) 0 else 150)) }
    val danger = target?.let { items[it].danger } == true
    val lightColor by animateColorAsState(
        if (danger) DangerLight.copy(alpha = 0.15f) else c.tint.copy(alpha = 0.085f),
        tween(if (reduce) 0 else 150),
        label = "menu-light",
    )

    val shape = RoundedCornerShape(20.dp)
    val surface = if (dark) {
        Modifier
            .cssShadow(Color.Black.copy(alpha = 0.78f), 50.dp, 22.dp, 20.dp, (-14).dp)
            .cssShadow(Color.Black.copy(alpha = 0.35f), 10.dp, 3.dp, 20.dp)
            .background(Sheet, shape)
            .drawBehind {
                val to = 72.dp.toPx()
                drawRoundRect(
                    Brush.verticalGradient(0f to c.tint.copy(alpha = 0.035f), 1f to c.tint.copy(alpha = 0f), startY = 0f, endY = to),
                    cornerRadius = CornerRadius(20.dp.toPx()),
                )
            }
            .border(1.dp, Brush.verticalGradient(0f to c.tint.copy(alpha = 0.12f), 0.06f to c.tint.copy(alpha = 0.075f)), shape)
    } else {
        Modifier
            .cssShadow(LightDrop.copy(alpha = 0.30f), 44.dp, 18.dp, 20.dp, (-10).dp)
            .cssShadow(LightDrop.copy(alpha = 0.10f), 8.dp, 4.dp, 20.dp)
            .background(LightSheet, shape)
            .border(1.dp, LightDrop.copy(alpha = 0.10f), shape)
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.68f).dp

    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = if (rise.value > 0f) 1f else 0f
                translationY = (1f - rise.value) * (size.height + 8.dp.toPx())
                compositingStrategy = CompositingStrategy.ModulateAlpha // keeps the shadow unclipped
            }
            .onGloballyPositioned { place(it.boundsInWindow()) }
            .then(surface)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = subject?.title ?: "Menu" }
            .onPreviewKeyEvent { e ->
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.Escape -> { if (isSub || openIndex != null) setSub(null) else close(); true }
                    e.key == Key.DirectionLeft && isSub -> { setSub(null); true }
                    e.key == Key.DirectionRight && !isSub && keyed?.let { items[it].children?.isNotEmpty() } == true -> { setSub(keyed); true }
                    e.key == Key.Tab -> { close(); true }
                    else -> false
                }
            }
            .heightIn(max = maxHeight),
    ) {
        Box(Modifier.fillMaxWidth().clip(shape).verticalScroll(rememberScrollState()).padding(6.dp)) {
            Column(
                Modifier.fillMaxWidth().drawBehind {
                    if (glow.value > 0f) drawRoundRect(
                        lightColor.copy(alpha = lightColor.alpha * glow.value),
                        topLeft = Offset(0f, y.value),
                        size = Size(size.width, h.value),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                    )
                },
            ) {
                if (subject != null) {
                    Subject(subject, light)
                    Separator()
                }
                entries.forEach { entry ->
                    val i = entry.index
                    val item = items[i]
                    when (entry) {
                        is MenuEntry.Line -> Separator()
                        is MenuEntry.Caption -> BasicText(
                            item.label.orEmpty(),
                            Modifier.padding(start = 12.dp, end = 12.dp, top = 9.dp, bottom = 5.dp),
                            style = TextStyle(color = c.inkHi.copy(alpha = 0.45f), fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
                        )
                        is MenuEntry.Row -> MenuLine(
                            item,
                            open = openIndex == i,
                            modifier = Modifier
                                .onGloballyPositioned { spots[i] = it.positionInParent().y to it.size.height.toFloat() }
                                .then(if (i == firstRow) Modifier.focusRequester(first) else Modifier),
                            onPressed = { down -> if (down) pressed = i else if (pressed == i) pressed = null },
                            onKeyFocus = { on -> if (on) keyed = i else if (keyed == i) keyed = null },
                        ) {
                            if (!item.children.isNullOrEmpty()) {
                                setSub(if (openIndex == i) null else i)
                            } else {
                                item.action?.invoke()
                                close()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Separator() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(1.dp).background(LocalColors.current.tint.copy(alpha = 0.07f)))
}

@Composable
private fun MenuLine(
    item: MenuItem,
    open: Boolean,
    modifier: Modifier,
    onPressed: (Boolean) -> Unit,
    onKeyFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val report = rememberUpdatedState(onPressed)
    LaunchedEffect(down) { report.value(down) }
    val inputMode = LocalInputModeManager.current
    val rich = item.note != null
    val more = !item.children.isNullOrEmpty()
    val ink = when {
        item.danger -> if (dark) DangerInk else DangerInkLight
        down || open || item.checked == true || rich -> c.inkHi
        else -> c.inkHi.copy(alpha = 0.84f)
    }
    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (item.disabled) 0.38f else 1f }
            .onFocusChanged { onKeyFocus(it.isFocused && inputMode.inputMode == InputMode.Keyboard) }
            .semantics { if (item.checked != null) selected = item.checked }
            .clickable(source, indication = null, enabled = !item.disabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = if (rich) 10.dp else 12.dp, vertical = if (rich) 7.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = item.icon
        if (icon != null) {
            if (rich) {
                Box(
                    Modifier.size(34.dp)
                        .background(c.tint.copy(alpha = if (down) 0.11f else 0.07f), RoundedCornerShape(10.dp))
                        .border(1.dp, c.tint.copy(alpha = 0.05f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) { LucideIcon(icon, 18.dp, c.inkHi) }
            } else {
                val strength = if (item.danger) 0.9f else if (down || open) 1f else 0.66f
                LucideIcon(icon, 16.dp, ink.copy(alpha = ink.alpha * strength))
            }
        }
        Column(Modifier.weight(1f)) {
            BasicText(
                item.label.orEmpty(),
                style = TextStyle(
                    color = ink,
                    fontSize = if (rich) 14.sp else 13.5.sp,
                    lineHeight = if (rich) 21.sp else 20.25.sp,
                    fontWeight = if (rich) FontWeight.SemiBold else FontWeight.Medium,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.note?.let {
                BasicText(
                    it,
                    Modifier.padding(top = 1.dp),
                    style = TextStyle(color = c.inkHi.copy(alpha = 0.5f), fontSize = 12.sp, lineHeight = 18.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item.checked == true) LucideIcon("Check", 16.dp, c.inkHi, strokeWidth = 2.5f)
        if (more) LucideIcon("ChevronRight", 14.dp, ink.copy(alpha = ink.alpha * 0.45f))
    }
}

/** `.menu-subject`: cover, name and kind, lit by the cover (an 8×8 copy stretched stands in for blur(30px)). */
@Composable
private fun Subject(subject: MenuSubject, light: ImageBitmap?) {
    val c = LocalColors.current
    val saturate = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.6f) }) }
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val bitmap = light ?: return@drawBehind
                val out = 6.dp.toPx()
                val area = Rect(-out, -out, size.width + out, -out + 128.dp.toPx())
                val at = IntOffset(area.left.toInt(), area.top.toInt())
                val wide = IntSize(area.width.toInt(), area.height.toInt())
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(area, Paint())
                    drawImage(bitmap, dstOffset = at, dstSize = wide, alpha = 0.32f, colorFilter = saturate)
                    drawRect(
                        Brush.verticalGradient(0.2f to Color.Black, 1f to Color.Transparent, startY = area.top, endY = area.bottom),
                        topLeft = area.topLeft,
                        size = area.size,
                        blendMode = BlendMode.DstIn,
                    )
                    canvas.restore()
                }
            }
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(subject.thumb.orEmpty(), Modifier.size(40.dp), radius = if (subject.round) 20.dp else 8.dp)
        Column(Modifier.weight(1f)) {
            BasicText(
                subject.title,
                style = TextStyle(color = c.inkHi, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subject.subtitle?.takeIf { it.isNotEmpty() }?.let {
                BasicText(
                    it,
                    Modifier.padding(top = 1.dp),
                    style = TextStyle(color = c.inkHi.copy(alpha = 0.55f), fontSize = 12.5.sp, lineHeight = 18.75.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
