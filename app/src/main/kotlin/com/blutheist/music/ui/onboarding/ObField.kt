package com.blutheist.music.ui.onboarding

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.runQuietly

internal enum class FieldTone { NONE, GOOD, WARN }

/**
 * `.ob-field`: the label sits inside the box and moves up once there's text or focus; the hint shows on the typing
 * line only while focused and empty; what's known about the text sits on the top line, opposite the label.
 */
@Composable
internal fun ObField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "",
    status: String = "",
    tone: FieldTone = FieldTone.NONE,
    enabled: Boolean = true,
    password: Boolean = false,
    autoFocus: Boolean = false,
    ime: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
) {
    val c = LocalColors.current
    var focused by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runQuietly { focus.requestFocus() } }
    val still = LocalAppearance.current.reduceMotion
    val up by animateFloatAsState(if (focused || value.isNotEmpty()) 1f else 0f, tween(if (still) 0 else 200), label = "ob-label")
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.fillMaxWidth().height(56.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .background(c.inkHi.copy(alpha = if (focused) 0.07f else 0.05f), shape)
            .border(1.dp, c.inkHi.copy(alpha = if (focused) 0.45f else 0.1f), shape),
    ) {
        BasicTextField(
            value, onChange,
            Modifier.fillMaxWidth().height(56.dp).focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label },
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(color = c.inkHi, fontSize = 15.sp, lineHeight = 20.sp),
            cursorBrush = SolidColor(c.inkHi),
            visualTransformation = if (password && !show) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
                imeAction = ime,
            ),
            keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(onDone = { onDone() }),
            decorationBox = { field ->
                Box(Modifier.padding(start = 18.dp, end = if (password) 52.dp else 18.dp, top = 24.dp, bottom = 12.dp)) {
                    if (focused && value.isEmpty() && hint.isNotEmpty()) {
                        BasicText(hint, style = TextStyle(color = c.inkHi.copy(alpha = 0.42f), fontSize = 15.sp, lineHeight = 20.sp), maxLines = 1)
                    }
                    field()
                }
            },
        )
        BasicText(
            label,
            Modifier.padding(start = 18.dp, top = 18.dp).graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                translationY = -9.dp.toPx() * up
                scaleX = 1f - 0.2f * up
                scaleY = 1f - 0.2f * up
            },
            style = TextStyle(color = if (focused) c.inkHi.copy(alpha = 0.78f) else c.inkDim, fontSize = 15.sp, lineHeight = 20.sp),
        )
        if (status.isNotEmpty()) {
            val color = when (tone) {
                FieldTone.GOOD -> Color(0xFF4CC38A)
                FieldTone.WARN -> Color(0xFFF0B45A)
                FieldTone.NONE -> c.inkHi.copy(alpha = 0.5f)
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tone == FieldTone.GOOD) LucideIcon("Check", 14.dp, color)
                BasicText(status, style = TextStyle(color = color, fontSize = 12.sp, lineHeight = 16.sp), maxLines = 1)
            }
        }
        if (password) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(40.dp)
                    .semantics { contentDescription = if (show) "Hide password" else "Show password" }
                    .clickable(null, null) { show = !show },
                contentAlignment = Alignment.Center,
            ) { LucideIcon(if (show) "EyeOff" else "Eye", 16.dp, c.inkDim) }
        }
    }
}
