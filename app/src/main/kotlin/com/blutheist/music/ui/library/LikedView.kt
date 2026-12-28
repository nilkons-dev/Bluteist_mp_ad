package com.blutheist.music.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Btn
import com.blutheist.music.ui.components.BtnVariant
import com.blutheist.music.ui.components.EmptyState
import com.blutheist.music.ui.components.TrackRow
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors

/** views/LikedView.tsx. */
@Composable
internal fun LikedView(container: AppContainer) {
    val library by container.library.state.collectAsStateWithLifecycle()
    val liked = library.liked
    val player = container.player.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.queue.getOrNull(player.value.index)?.id } }
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val c = LocalColors.current
    val strong = if (LocalAppearance.current.dark) Color.White else c.inkHi
    val facts = remember(liked, strong) {
        val f = CollectionPages.collectionFacts(liked)
        buildAnnotatedString {
            append(listOfNotNull(f.songs, f.length).joinToString(" \u00b7 "))
            f.topArtist?.let {
                append(" \u00b7 Your most liked: ")
                withStyle(SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)) { append(it.name) }
            }
        }
    }
    val covers = remember(liked) { liked.map<_, String?> { it.thumb } }

    fun play(shuffle: Boolean) {
        if (liked.isEmpty()) return
        if (shuffle && !container.player.state.value.shuffle) container.player.toggleShuffle()
        container.player.playQueue(liked, if (shuffle) liked.indices.random() else 0, "__liked__")
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 64.dp)) {
        item(key = "hero") {
            WallHero("Heart", "Liked by you", "Liked Songs", covers, scroll, facts) {
                HeroPlay("Play Liked Songs", liked.isNotEmpty()) { play(false) }
                HeroRound("Shuffle", "Shuffle", liked.isNotEmpty()) { play(true) }
            }
        }
        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
        if (liked.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    "Heart", "Songs you like will show up here",
                    body = "Click the heart on any song, in the player, a playlist or search, and it lands here. Its cover joins the wall above.",
                    action = { Btn("Find something to like", { container.ui.navigate(View(ViewName.SEARCH)) }, variant = BtnVariant.WHITE) },
                )
            }
        }
        itemsIndexed(liked, key = { i, t -> "${t.id}-$i" }) { i, track ->
            Column(Modifier.padding(horizontal = 14.dp)) {
                TrackRow(container, track, track.id == currentId, { container.player.playQueue(liked, i, "__liked__") }) {
                    container.trackActions.trackMenuItems(it)
                }
                if (i < liked.size - 1) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.05f)))
            }
        }
    }
}
