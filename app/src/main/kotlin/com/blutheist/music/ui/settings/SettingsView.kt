package com.blutheist.music.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

/**
 * views/SettingsView.tsx, phone layout: the title, the search, the categories as a swipeable row of chips, then one
 * category. The category lives in the view's param, swapped in place, so Back leaves Settings in one step.
 */
@Composable
fun SettingsView(container: AppContainer) {
    val c = LocalColors.current
    val uiState = container.ui.state.collectAsStateWithLifecycle()
    val param by remember { derivedStateOf { uiState.value.view.param } }
    val active = SettingsModel.indexOf(param)
    val category = SettingsModel.CATEGORIES[active]
    var filter by rememberSaveable { mutableStateOf("") }
    val q = filter.trim()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val density = LocalDensity.current.density
    val scroll = rememberScrollState()
    val pickers = rememberDataPickers(container)
    val library = rememberLibraryActions(container)
    val plays = remember { mutableStateMapOf<String, Int>() }
    // which way the step went, for the pane's entrance: down the list rises, up the list drops
    val previous = remember { intArrayOf(active) }
    val up = remember(active) { (active < previous[0]).also { previous[0] = active } }

    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 20.dp, bottom = 32.dp)) {
        BasicText(
            "Settings", Modifier.padding(start = 16.dp),
            style = TextStyle(color = c.inkHi, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
        )
        SearchBox(filter) { filter = it }
        Categories(active, searching = q.isNotEmpty(), plays = plays) { id ->
            filter = ""
            plays[id] = (plays[id] ?: 0) + 1
            container.ui.replaceView(View(ViewName.SETTINGS, id))
        }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
            if (q.isEmpty()) {
                key(category.id) {
                    Entrance(0, up) {
                        Column(Modifier.padding(bottom = 28.dp)) {
                            BasicText(
                                category.label,
                                style = TextStyle(color = c.inkHi, fontSize = 34.sp, lineHeight = 37.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
                            )
                            BasicText(category.lede, Modifier.padding(top = 6.dp), style = TextStyle(color = c.inkDim, fontSize = 15.sp, lineHeight = 22.sp))
                        }
                    }
                    if (category.id == "account") Entrance(1, up) { Box(Modifier.padding(bottom = 28.dp)) { IdentityCard(container) } }
                    if (category.id == "about") Entrance(1, up) { AboutPane() }
                    settingGroups(container, category.id, settings, density, pickers, library).forEachIndexed { i, group ->
                        Entrance(minOf(5, i + 1), up) {
                            GroupCard(group, group.rows, hairlines = true, modifier = Modifier.padding(top = if (i > 0) 28.dp else 0.dp))
                        }
                    }
                }
            } else {
                var any = false
                for (cat in SettingsModel.CATEGORIES) {
                    val found = settingGroups(container, cat.id, settings, density, pickers, library).mapNotNull { group ->
                        val shown = SettingsModel.shown(q, cat.label, group.title, group.rows.map { it.search })
                        if (shown.isEmpty()) null else group to shown.map { group.rows[it] }
                    }
                    val about = cat.id == "about" && SettingsModel.shown(q, cat.label, null, listOf(AboutText.SEARCH)).isNotEmpty()
                    val card = cat.id == "account" && SettingsModel.shown(q, cat.label, null, listOf("Change picture Edit name Add name Guest")).isNotEmpty()
                    if (found.isNotEmpty() || about || card) any = true
                    if (found.isNotEmpty() || about || card) key(cat.id) {
                        Column(Modifier.padding(bottom = 36.dp)) {
                            BasicText(
                                cat.label, Modifier.padding(start = 4.dp, bottom = 14.dp),
                                style = TextStyle(color = c.inkHi, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                            )
                            if (about) AboutPane()
                            if (card) Box(Modifier.padding(bottom = 28.dp)) { IdentityCard(container) }
                            found.forEachIndexed { i, (group, rows) ->
                                key(group.title) {
                                    GroupCard(group, rows, hairlines = false, modifier = Modifier.padding(top = if (i > 0) 28.dp else 0.dp))
                                }
                            }
                        }
                    }
                }
                if (!any) BasicText("No settings match “$q”", Modifier.padding(4.dp), style = TextStyle(color = c.inkDim, fontSize = 14.sp))
            }
        }
    }
}

/** .st-pane's `st-in`: 12 dp of rise (or drop) and fade, 45 ms after the piece above. */
@Composable
private fun Entrance(step: Int, up: Boolean, content: @Composable () -> Unit) {
    val still = LocalAppearance.current.reduceMotion
    val t = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(500, delayMillis = step * 45, easing = StEase)) }
    Box(
        Modifier.graphicsLayer {
            alpha = t.value
            translationY = (if (up) -12 else 12).dp.toPx() * (1f - t.value)
        },
    ) { content() }
}

@Composable
private fun SearchBox(value: String, onChange: (String) -> Unit) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp).fillMaxWidth().height(40.dp)
            .background(c.inkHi.copy(alpha = if (focused) 0.08f else 0.06f), shape)
            .border(1.dp, c.inkHi.copy(alpha = if (focused) 0.34f else 0.06f), shape)
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon("Search", 16.dp, c.inkDim)
        BasicTextField(
            value, onChange,
            Modifier.weight(1f).padding(start = 8.dp).semantics { contentDescription = "Search settings" },
            singleLine = true,
            textStyle = TextStyle(color = c.inkHi, fontSize = 14.sp),
            cursorBrush = SolidColor(c.inkHi),
            interactionSource = source,
            decorationBox = { field ->
                Box {
                    if (value.isEmpty()) BasicText("Search settings", style = TextStyle(color = c.inkDim, fontSize = 14.sp))
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(28.dp)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { onChange("") }
                    .semantics { contentDescription = "Clear search" },
                Alignment.Center,
            ) { LucideIcon("X", 16.dp, c.inkDim) }
        }
    }
}

@Composable
private fun Categories(active: Int, searching: Boolean, plays: Map<String, Int>, pick: (String) -> Unit) {
    val c = LocalColors.current
    val scroll = rememberScrollState()
    val spots = remember { mutableStateMapOf<Int, IntRange>() }
    // keep the current one in view
    val spot = spots[active]
    LaunchedEffect(active, spot) {
        if (spot == null) return@LaunchedEffect
        if (spot.first < scroll.value) scroll.scrollTo(spot.first)
        else if (spot.last > scroll.value + scroll.viewportSize) scroll.scrollTo(spot.last - scroll.viewportSize)
    }
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    Row(
        Modifier.padding(top = 14.dp).fillMaxWidth().horizontalScroll(scroll).padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SettingsModel.CATEGORIES.forEachIndexed { i, cat ->
            val on = !searching && i == active
            val ink = if (on) c.onPrimary else c.inkHi.copy(alpha = 0.62f)
            Row(
                Modifier.onGloballyPositioned {
                    val x = it.positionInParent().x.toInt()
                    val range = maxOf(0, x - margin)..(x + it.size.width + margin)
                    if (spots[i] != range) spots[i] = range
                }
                    .height(38.dp)
                    .background(if (on) c.inkHi else c.inkHi.copy(alpha = 0.06f), CircleShape)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { pick(cat.id) }
                    .semantics { selected = on }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsIcon(cat.id, plays[cat.id] ?: 0, if (on) c.onPrimary else c.inkHi.copy(alpha = 0.45f))
                BasicText(cat.label, style = TextStyle(color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            }
        }
    }
}
