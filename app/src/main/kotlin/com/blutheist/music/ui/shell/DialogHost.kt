package com.blutheist.music.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.press
import com.blutheist.music.ui.glassStrong
import com.blutheist.music.ui.theme.Easing
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.ui.theme.Motion
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val DangerTitle = Color(0xFFFCA5A5) // red-300
private val DangerFill = Color(0xFFEF4444)  // red-500
private val HtmlSpace = Regex("[ \\t\\n\\r\\u000C]+") // a <p> collapses these

/** components/primitives.tsx `Dialog`: replaces prompt()/confirm(). Backdrop tap, Back and Escape cancel. */
@Composable
fun DialogHost(container: AppContainer) {
    val state = container.ui.state.collectAsStateWithLifecycle()
    val request by remember { derivedStateOf { state.value.dialog } }
    val req = request ?: return
    val close = container.ui::closeDialog
    ModalFrame(if (req.multiline) 560.dp else 420.dp, close) { DialogPanel(req, it, close) }
}

/** The dimmed, centred, popping-in frame shared by the dialog and the playlist picker. */
@Composable
fun ModalFrame(maxWidth: Dp, close: () -> Unit, panel: @Composable (Modifier) -> Unit) {
    val reduce = LocalAppearance.current.reduceMotion
    // Lives as long as a dialog is up: one dialog replacing another does not animate again.
    val fade = remember { Animatable(if (reduce) 1f else 0f) }
    val pop = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { fade.animateTo(1f, tween(Motion.FADE_IN, easing = EaseOut)) }
            launch { pop.animateTo(1f, tween(Motion.POP_IN, easing = Easing.popIn)) }
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }) {
        // bg-black/55 (the 3 px backdrop blur is not drawn, see HANDOFF)
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                .pointerInput(Unit) { detectTapGestures { close() } },
        )
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            panel(
                Modifier.padding(24.dp).widthIn(max = maxWidth).fillMaxWidth().graphicsLayer {
                    val p = pop.value
                    alpha = p
                    translationY = (1f - p) * 10.dp.toPx()
                    scaleX = 0.97f + 0.03f * p
                    scaleY = 0.97f + 0.03f * p
                    compositingStrategy = CompositingStrategy.ModulateAlpha // keeps the shadow unclipped
                },
            )
        }
    }
}

@Composable
private fun DialogPanel(req: DialogRequest, modifier: Modifier, close: () -> Unit) {
    val c = LocalColors.current
    val hasInput = req.initialValue != null
    var field by remember(req) {
        val v = req.initialValue.orEmpty()
        mutableStateOf(TextFieldValue(v, TextRange(0, v.length))) // opens selected
    }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(req) {
        if (!hasInput) focusManager.clearFocus() // drops the keyboard of whatever is behind
        delay(30)
        runQuietly { focus.requestFocus() }
    }
    val confirm = {
        req.onConfirm(if (hasInput) field.text else "")
        close()
    }
    Column(
        modifier
            .glassStrong(16.dp)
            .pointerInput(Unit) { detectTapGestures { } } // taps on the panel stay here
            .semantics { paneTitle = req.title }
            .onPreviewKeyEvent { e ->
                val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.Escape -> { close(); true }
                    enter && (!req.multiline || e.isCtrlPressed || e.isMetaPressed) -> { confirm(); true }
                    else -> false
                }
            }
            .then(if (hasInput) Modifier else Modifier.focusRequester(focus).focusable())
            .padding(24.dp),
    ) {
        BasicText(
            req.title,
            style = TextStyle(
                color = if (req.danger) DangerTitle else c.inkHi,
                fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.45).sp,
            ),
        )
        val body = req.body
        if (!body.isNullOrEmpty()) {
            BasicText(
                body.replace(HtmlSpace, " "),
                Modifier.padding(top = 6.dp),
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 21.125.sp),
            )
        }
        if (hasInput) DialogField(req, field, { field = it }, focus, confirm)
        Row(
            Modifier.fillMaxWidth().padding(top = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!req.notice) Btn(req.cancelLabel ?: "Cancel", close, variant = BtnVariant.GHOST)
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.press(0.98f, onClick = confirm)
                    .background(if (req.danger) DangerFill else c.accent, shape)
                    .height(36.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    req.confirmLabel ?: if (req.danger) "Delete" else "Confirm",
                    style = TextStyle(
                        color = if (req.danger) c.inkHi else c.onPrimary,
                        fontSize = 13.sp, lineHeight = 19.5.sp, fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DialogField(
    req: DialogRequest,
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    focus: FocusRequester,
    confirm: () -> Unit,
) {
    val c = LocalColors.current
    var focused by remember { mutableStateOf(false) }
    val reduce = LocalAppearance.current.reduceMotion
    val line by animateColorAsState(
        if (focused) c.accent.copy(alpha = 0.6f) else c.inkHi.copy(alpha = 0.10f),
        tween(if (reduce) 0 else 150),
        label = "line",
    )
    val shape = RoundedCornerShape(12.dp)
    val lineHeight = if (req.multiline) 22.75.sp else 20.sp
    val style = TextStyle(color = c.ink, fontSize = 14.sp, lineHeight = lineHeight)
    CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(c.accent, c.accent.copy(alpha = 0.35f))) {
        BasicTextField(
            value,
            onValueChange = onChange,
            modifier = Modifier.padding(top = 16.dp).fillMaxWidth()
                .focusRequester(focus).onFocusChanged { focused = it.isFocused },
            textStyle = style,
            singleLine = !req.multiline,
            keyboardOptions = if (req.multiline) KeyboardOptions(autoCorrectEnabled = false) // spellCheck={false}
            else KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { confirm() }),
            cursorBrush = SolidColor(c.ink),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth()
                        // h-10, or rows={7} + py-2.5 + the border
                        .height(if (req.multiline) 181.25.dp else 40.dp)
                        .background(c.inkHi.copy(alpha = 0.06f), shape)
                        .border(1.dp, line, shape)
                        .padding(horizontal = 14.dp, vertical = if (req.multiline) 11.dp else 0.dp),
                    contentAlignment = if (req.multiline) Alignment.TopStart else Alignment.CenterStart,
                ) {
                    if (value.text.isEmpty() && !req.placeholder.isNullOrEmpty()) {
                        BasicText(req.placeholder, style = style.copy(color = c.inkGhost))
                    }
                    inner()
                }
            },
        )
    }
}
