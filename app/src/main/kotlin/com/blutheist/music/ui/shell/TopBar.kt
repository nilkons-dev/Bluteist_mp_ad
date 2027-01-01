package com.blutheist.music.ui.shell

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.blutheist.music.ui.intro.LocalIntroTargets
import com.blutheist.music.ui.theme.LocalAppearance
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.R
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.EyeLogo
import com.blutheist.music.ui.components.ProfileAvatar
import com.blutheist.music.ui.theme.LocalColors

private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/** MobileShell.tsx SEARCH_VIEWS: the pages that show the search field under the brand row (`.m-has-search`). */
val SEARCH_VIEWS = setOf(ViewName.HOME, ViewName.SEARCH, ViewName.EXPLORE)

/**
 * components/TopBar.tsx as mobile.css lays it out (`.platform-android .m-shell > .chrome-glass.app-drag`): a row with the
 * brand on the left and the profile (and, later, the update and streak chips) on the right; on the pages in [SEARCH_VIEWS]
 * the search row sits under it. The history chevrons, refresh, Home button and the caption buttons are hidden on the phone.
 * No backdrop blur here: the phone's header is a plain `base / 0.97` fill (mobile.css), in every theme and appearance.
 *
 * [chips] are the update and streak chips (step 5-2c-2c); [search] is the search row (step 5-2c-2c). Without one the
 * row is not there at all, as when the original hides it.
 */
@Composable
fun TopBar(
    container: AppContainer,
    showSearch: Boolean,
    chips: @Composable RowScope.() -> Unit = {},
    search: (@Composable () -> Unit)? = null,
) {
    val c = LocalColors.current
    val withSearch = showSearch && search != null
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.base.copy(alpha = 0.97f))
            // padding 8px 12px 6px; without the search row the bottom is 8px (round 3)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (showSearch) 6.dp else 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { Brand(container) }
            RightCluster(container, chips)
        }
        if (withSearch) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) { search() }
        }
    }
}

/** The brand button: the living eye and the wordmark; a tap goes Home, always clean (no search left in the field). */
@Composable
private fun Brand(container: AppContainer) {
    val focus = LocalFocusManager.current
    val ui = container.ui
    val settings = container.settings
    Row(
        Modifier
            .height(40.dp)
            .semantics { contentDescription = "Meuesta" }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                // goHome(): clear the query, drop the dropdown and the focus, then Home
                ui.setSearchQuery("")
                focus.clearFocus()
                ui.navigate(View(ViewName.HOME))
            }
            .padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val intro = LocalIntroTargets.current
        val light = !LocalAppearance.current.dark
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EyeLogo(
                height = 28.dp,
                reduce = { settings.state.value.reduceAnimation },
                modifier = Modifier
                    .onGloballyPositioned { intro?.mark = it.boundsInWindow() }
                    .graphicsLayer { alpha = if (intro?.hidden == true) 0f else 1f }
                    .invert(light),
            )
            Image(
                painterResource(R.drawable.blutheist_wordmark),
                contentDescription = null,
                Modifier.height(23.6.dp)
                    // the picture has 2.3 dp of air under the letters: this puts their baseline on the mark's foot
                    .offset(y = 2.3.dp)
                    .onGloballyPositioned { intro?.word = it.boundsInWindow() }
                    .invert(light),
            )
        }
    }
}

/** The light theme's `filter: invert(1)` on the white brand artwork. */
private fun Modifier.invert(on: Boolean): Modifier = if (!on) this else drawWithCache {
    val paint = Paint().apply {
        colorFilter = ColorFilter.colorMatrix(
            ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)),
        )
    }
    onDrawWithContent {
        drawIntoCanvas {
            it.saveLayer(Rect(Offset.Zero, size), paint)
            drawContent()
            it.restore()
        }
    }
}

/** Right cluster: the chips, then the profile button with `ml-1 mr-2`. (The `gap` of 8 counts the chips' box even when it is empty, as in the original.) */
@Composable
private fun RightCluster(container: AppContainer, chips: @Composable RowScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = chips)
        Box(Modifier.padding(start = 4.dp, end = 8.dp)) { ProfileButton(container) }
    }
}

/** `.av-who`: the picture in a 44 px pill; opens Settings, and closes it again while it is showing (the name is hidden on the phone). */
@Composable
private fun ProfileButton(container: AppContainer) {
    val c = LocalColors.current
    val ui = container.ui
    val uiState = ui.state.collectAsStateWithLifecycle()
    val active by remember { derivedStateOf { uiState.value.view.name == ViewName.SETTINGS && !uiState.value.lyricsCenter } }
    val bg by animateColorAsState(c.inkHi.copy(alpha = if (active) 0.16f else 0.10f), tween(200, easing = CssEase), label = "av-who")
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(bg)
            .semantics { contentDescription = if (active) "Close settings" else "Settings" }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) { ui.toggleSettings() }
            .padding(6.dp),
    ) { ProfileAvatar(container, 32.dp) }
}
