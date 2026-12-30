package com.blutheist.music.ui.library

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.MenuItem
import com.blutheist.music.data.SpotifyPlaylistInfo
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.components.CoverStack
import com.blutheist.music.ui.components.SpotifyIcon
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.Format
import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.launch

private const val LIKED_ID = "liked"
private val GREEN = Color(0xFF1ED760)

/** One Spotify playlist as a stack of covers; the Library page shows the same ones. */
internal fun spotifyEntry(
    container: AppContainer, p: SpotifyPlaylistInfo, owner: String?, density: Float,
    /** shown on Your Library, where a list can be removed */
    inLibrary: Boolean = false,
    openOnSpotify: (String?) -> Unit,
) = Entry("sp:${p.id}") { modifier ->
    val isLiked = p.id == LIKED_ID
    var at by remember { mutableStateOf(Offset.Zero) }
    fun menu(x: Float, y: Float) = container.ui.openContextMenu(x, y, listOfNotNull(
        MenuItem("Open in Spotify", icon = "ExternalLink", action = { openOnSpotify(p.id) }),
        if (!inLibrary) null else MenuItem("Remove from Library", icon = "Trash2", danger = true, separatorBefore = true, action = {
            container.hiddenLists.hide("sp:${p.id}")
            container.ui.toast("Removed from your library")
        }),
    ))
    CoverStack(
        covers = listOf(if (isLiked) null else p.thumb),
        title = p.name,
        subtitle = when {
            isLiked -> "Liked on Spotify"
            p.owner.isNullOrEmpty() -> "Playlist"
            p.owner == owner -> "By you"
            else -> "By ${p.owner}"
        },
        fallback = "ListMusic",
        onOpen = { container.ui.navigate(View(ViewName.SPOTIFY, p.id)) },
        modifier = modifier.onGloballyPositioned { at = it.positionInWindow() },
        onMenu = { menu(at.x / density, at.y / density) },
        sleeveArt = if (isLiked) ({ LikedSleeve() }) else null,
    )
}

/** views/SpotifyView.tsx: the connected account's playlists as stacks of covers (Liked Songs first). */
@Composable
internal fun SpotifyView(container: AppContainer) {
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    val status = spotify.status
    val problem = status.problem
    val c = LocalColors.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val list = rememberLazyListState()
    val scroll = heroScroll(list)
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var moreAt by remember { mutableStateOf(Offset.Zero) }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try { runQuietly { container.spotifyHub.refresh() } } finally { refreshing = false }
        }
    }
    // opening the page reads the library again
    val covers = spotifyCovers(container)
    LaunchedEffect(Unit) { if (container.spotifyHub.state.value.status.connected) refresh() }

    fun openOnSpotify(id: String?) {
        val url = when (id) {
            null -> "https://open.spotify.com"
            LIKED_ID -> "https://open.spotify.com/collection/tracks"
            else -> "https://open.spotify.com/playlist/" + Uri.encode(id)
        }
        runQuietly { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    val liked = spotify.playlists.find { it.id == LIKED_ID }
    val own = spotify.playlists.filter { it.id != LIKED_ID }

    fun entry(p: SpotifyPlaylistInfo) = spotifyEntry(container, p, status.name, density, openOnSpotify = ::openOnSpotify)

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 64.dp)) {
        item(key = "hero") {
            val off = !status.connected || problem != null
            val kind = when {
                !status.connected -> "Not connected"
                problem != null -> "Needs reconnecting"
                else -> status.name?.let { "Connected as $it" } ?: "Connected"
            }
            val facts = when {
                off -> problem ?: "Sign in to Spotify in a window of its own, and your playlists and Liked Songs show up here, played in Blutheist."
                spotify.playlists.isNotEmpty() -> Format.plural(own.size, "playlist", "playlists") + if (liked != null) " and your Liked Songs" else ""
                refreshing -> "Reading your library"
                else -> "No playlists yet"
            }
            WallHero(
                "ListMusic", kind, "Spotify", if (off) emptyList() else covers, scroll, AnnotatedString(facts),
                mark = { SpotifyIcon(24.dp) }, glow = GREEN,
            ) {
                if (off) {
                    val label = if (spotify.connecting) "Finish signing in in the Spotify window" else if (status.connected) "Reconnect" else "Connect Spotify"
                    Pill(label, null, true, !spotify.connecting, false, container::connectSpotify)
                } else {
                    Pill("Refresh", "RefreshCw", false, !refreshing, refreshing, ::refresh)
                    Box(Modifier.onGloballyPositioned { moreAt = it.positionInWindow() + Offset(0f, it.size.height.toFloat()) }) {
                        HeroRound("MoreHorizontal", "More options", true) {
                            container.ui.openContextMenu(
                                moreAt.x / density, moreAt.y / density,
                                listOf(
                                    MenuItem("Open Spotify", icon = "ExternalLink", action = { openOnSpotify(null) }),
                                    MenuItem("Spotify in Settings", icon = "Settings", action = { container.ui.openSettings("account") }),
                                    MenuItem("Disconnect Spotify", icon = "Unplug", danger = true, separatorBefore = true, action = container::askToDisconnectSpotify),
                                ),
                            )
                        }
                    }
                }
            }
        }
        if (status.connected && problem == null) {
            item(key = "title") {
                BasicText(
                    "Playlists", Modifier.padding(start = 14.dp, end = 14.dp, top = 32.dp, bottom = 16.dp),
                    style = TextStyle(color = c.inkHi, fontSize = 19.sp, fontWeight = FontWeight.Bold),
                )
            }
            if (spotify.playlists.isNotEmpty()) stackRows("sp", (listOfNotNull(liked) + own).map(::entry))
            else if (!refreshing) item(key = "empty") {
                BasicText("This Spotify account has no playlists yet.", Modifier.padding(horizontal = 14.dp), style = TextStyle(color = c.inkDim, fontSize = 14.sp))
            }
        }
        item(key = "note") {
            BasicText(
                "Songs play in Blutheist, matched by title, artist and length. Blutheist reads your playlists the way Spotify's web player does, which isn't an official Spotify feature, so it may stop working.",
                Modifier.padding(start = 14.dp, end = 14.dp, top = 40.dp),
                style = TextStyle(color = c.inkFaint, fontSize = 12.sp, lineHeight = 19.5.sp),
            )
        }
    }
}

/** HERO_PLAY ([solid]) or HERO_PILL, with its own words. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pill(label: String, icon: String?, solid: Boolean, enabled: Boolean, spin: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val fill = if (solid) (if (light) c.inkHi else Color.White) else Color.Black.copy(alpha = if (light) 0.08f else 0.45f)
    val ink = if (solid) (if (light) c.onPrimary else Color.Black) else if (light) c.inkHi else Color.White
    Row(
        Modifier.alpha(if (enabled) 1f else 0.4f).height(if (solid) 48.dp else 44.dp).background(fill, CircleShape)
            .border(1.dp, if (solid) Color.Transparent else ink.copy(alpha = 0.12f), CircleShape)
            .combinedClickable(null, null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            val turn = if (spin) {
                rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "turn")
            } else null
            Box(Modifier.graphicsLayer { rotationZ = turn?.value ?: 0f }) { LucideIcon(icon, 18.dp, ink) }
        }
        BasicText(label, style = TextStyle(color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** Liked Songs has no artwork on Spotify: a white heart in Spotify's green light. */
@Composable
internal fun LikedSleeve(tint: Color = GREEN) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF0C120E)).drawBehind {
            val center = Offset(size.width * 0.5f, size.height * 1.15f)
            drawRect(Brush.radialGradient(0f to tint.copy(alpha = 0.95f), 0.45f to tint.copy(alpha = 0.3f), 1f to tint.copy(alpha = 0f), center = center, radius = size.width))
        },
    ) {
        LucideIcon("Heart", maxWidth * 0.3f, Color.White, Modifier.offset(maxWidth * 0.35f, maxHeight * 0.342f), fill = Color.White)
    }
}
