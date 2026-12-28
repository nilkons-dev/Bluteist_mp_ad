package com.blutheist.music.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.ui.cssShadow
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val TabPop = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** `.m-nav` (mobile.css): 56 px of tabs plus the gesture-bar inset. */
@Composable
fun BottomNav(
    tab: Tab,
    drawerOpen: Boolean,
    lyricsCenter: Boolean,
    onSettings: Boolean,
    onTab: (Tab) -> Unit,
    onMenu: () -> Unit,
) {
    val c = LocalColors.current
    val dark = LocalAppearance.current.dark
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    fun on(t: Tab) = !drawerOpen && !lyricsCenter && tab == t && !onSettings
    // light theme: 0 -6px 18px -8px rgb(58 44 18 / .14) under a 1px edge
    val lift = if (dark) Modifier else Modifier.cssShadow(Color(58, 44, 18, 36), 18.dp, (-6).dp, 0.dp, (-8).dp)
    Column(lift.fillMaxWidth().height(56.dp + bottom).background(c.shell).padding(bottom = bottom)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(if (dark) c.tint.copy(alpha = 0.07f) else Color(58, 44, 18, 20)))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.Start) {
            fun Modifier.slot() = weight(1f).fillMaxHeight()
            TabItem(Modifier.slot(), "Home", "Home", on(Tab.HOME)) { onTab(Tab.HOME) }
            TabItem(Modifier.slot(), "Local", "HardDrive", on(Tab.LOCAL)) { onTab(Tab.LOCAL) }
            TabItem(Modifier.slot(), "Search", "Search", on(Tab.SEARCH)) { onTab(Tab.SEARCH) }
            TabItem(Modifier.slot(), "Library", "Library", on(Tab.LIBRARY)) { onTab(Tab.LIBRARY) }
            TabItem(Modifier.slot(), "Menu", "Menu", drawerOpen, onMenu)
        }
    }
}

@Composable
private fun TabItem(modifier: Modifier, label: String, icon: String, active: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val color by animateColorAsState(if (active) c.inkHi else c.tint.copy(alpha = 0.5f), tween(200, easing = CssEase), label = "tab-color")
    // 0 → 1 drives translateY(-1px) scale(1.12); the curve overshoots like the original
    val pop by animateFloatAsState(if (active) 1f else 0f, tween(250, easing = TabPop), label = "tab-pop")
    Column(
        modifier
            .graphicsLayer {
                val s = if (pressed) 0.97f else 1f // .m-tap:active, no transition
                scaleX = s
                scaleY = s
            }
            .selectable(selected = active, interactionSource = source, indication = null, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.height(24.dp).graphicsLayer {
                translationY = -1.dp.toPx() * pop
                scaleX = 1f + 0.12f * pop
                scaleY = 1f + 0.12f * pop
            },
            contentAlignment = Alignment.Center,
        ) { LucideIcon(icon, 22.dp, color) }
        BasicText(
            label,
            style = TextStyle(color = color, fontSize = 11.sp, lineHeight = 16.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.01.em),
            maxLines = 1,
        )
    }
}
