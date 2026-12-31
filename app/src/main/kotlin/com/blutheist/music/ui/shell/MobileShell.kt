package com.blutheist.music.ui.shell

import androidx.compose.runtime.rememberCoroutineScope
import com.blutheist.music.ui.MorphMath
import com.blutheist.music.ui.player.LocalPlayerMorph
import com.blutheist.music.ui.player.PlayerMorph
import com.blutheist.music.ui.theme.LocalAppearance
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import com.blutheist.music.ui.replay.ReplayView
import com.blutheist.music.ui.library.MatchedPlaylistView
import com.blutheist.music.ui.library.SpotifyView
import com.blutheist.music.ui.library.YtMusicPlaylistView
import com.blutheist.music.ui.library.YtMusicView
import com.blutheist.music.ui.settings.SettingsView
import com.blutheist.music.ui.explore.ExploreView
import com.blutheist.music.ui.collection.PodcastView
import com.blutheist.music.ui.collection.PodcastsView
import com.blutheist.music.ui.explore.MoodView
import com.blutheist.music.ui.components.CoverGlow
import com.blutheist.music.ui.player.PlayerScreen
import com.blutheist.music.ui.home.HomeView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.blutheist.music.ui.components.LocalPointerTrail
import com.blutheist.music.ui.components.PointerTrail
import com.blutheist.music.ui.components.trackPointer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.data.RightPanel
import com.blutheist.music.data.View
import com.blutheist.music.data.ViewName
import com.blutheist.music.ui.collection.AlbumView
import com.blutheist.music.ui.collection.ArtistView
import com.blutheist.music.ui.collection.RemotePlaylistView
import com.blutheist.music.ui.library.LibraryRoute
import com.blutheist.music.ui.search.SearchView
import com.blutheist.music.ui.theme.LocalColors

/**
 * mobile/MobileShell.tsx. Done: frame, page area, mini player, bottom tabs, Back, drawer and queue-sheet frames. TopBar frame (brand, profile),
 * the search row and chips and the screens come in later steps (see HANDOFF); their places are marked.
 */
@Composable
fun MobileShell(container: AppContainer, minimize: () -> Unit) {
    val ui = container.ui
    val nav = container.shellNav
    // Only what the frame needs: toasts, typing and the like must not recompose the shell.
    val uiState = ui.state.collectAsStateWithLifecycle()
    val lyricsCenter by remember { derivedStateOf { uiState.value.lyricsCenter } }
    val onSettings by remember { derivedStateOf { uiState.value.view.name == ViewName.SETTINGS } }
    val showSearch by remember { derivedStateOf { uiState.value.view.name in SEARCH_VIEWS } }
    val tab by nav.tab.collectAsStateWithLifecycle()
    val mobile by nav.mobile.state.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current

    // Opened with no connection: straight to the music on the phone (once per process).
    LaunchedEffect(Unit) {
        if (nav.takeFirstOpen() && !container.online.isOnline() && ui.state.value.view.name == ViewName.HOME) {
            ui.navigate(View(ViewName.LOCAL))
        }
    }

    BackHandler {
        val s = ui.state.value
        val m = nav.mobile.state.value
        when (backStep(
            folderBrowser = false, // step 5-14
            dialog = s.dialog != null,
            contextMenu = s.contextMenu != null,
            picker = s.playlistPicker != null,
            floating = s.floating != null,
            drawer = m.drawerOpen,
            rightPanel = s.rightPanel != RightPanel.DETAILS,
            nowPlaying = s.nowPlayingOpen,
            lyrics = s.lyricsCenter,
            input = m.searchFocused,
            history = s.navPast.isNotEmpty(),
        )) {
            BackStep.FOLDER_BROWSER -> Unit
            BackStep.DIALOG -> ui.closeDialog()
            BackStep.CONTEXT_MENU -> ui.closeContextMenu()
            BackStep.PLAYLIST_PICKER -> ui.closePlaylistPicker()
            BackStep.FLOATING -> ui.closeFloating()
            BackStep.DRAWER -> nav.mobile.setDrawer(false)
            BackStep.RIGHT_PANEL -> ui.closeRightPanel()
            BackStep.NOW_PLAYING -> ui.toggleNowPlaying()
            BackStep.LYRICS -> ui.closeLyrics()
            BackStep.INPUT -> focus.clearFocus()
            BackStep.HISTORY -> ui.goBack()
            BackStep.TAB_ROOT -> if (!nav.memory.backToHomeTab()) minimize()
        }
    }

    // .kb-open: the keyboard took more than 22% of the height
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val screenDp = LocalConfiguration.current.screenHeightDp
    val keyboard by remember(density, ime, screenDp) {
        derivedStateOf { ime.getBottom(density) > with(density) { screenDp.dp.toPx() } * 0.22f }
    }

    WarmUpcomingCovers(container)
    // warm the lyrics cache as soon as a track starts
    val playerState = container.player.state.collectAsStateWithLifecycle()
    val current by remember { derivedStateOf { playerState.value.queue.getOrNull(playerState.value.index) } }
    LaunchedEffect(current?.id) { current?.let { container.lyricsRequests.request(it) } }
    val c = LocalColors.current
    // the menu bar steps aside while a page scrolls; a new page or the drawer brings it back
    val bar = remember { BarState() }
    // not on opening the player: the mini player must stay where the card started
    val page by remember { derivedStateOf { uiState.value.view to uiState.value.lyricsCenter } }
    val morphScope = rememberCoroutineScope()
    val morph = remember { PlayerMorph(morphScope, ui.state.value.nowPlayingOpen) }
    LaunchedEffect(page, tab, mobile.drawerOpen) { bar.show() }
    val trail = remember { PointerTrail() }
    val menuBounds = remember { MenuBounds() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // while the three-dot menu is up, everything behind it is softly blurred (Android 12+; older only dims)
    val menuOpen by remember { derivedStateOf { uiState.value.contextMenu != null } }
    val still = LocalAppearance.current.reduceMotion
    val blur = animateFloatAsState(if (menuOpen) 1f else 0f, tween(if (still) 0 else 220), label = "menu-blur")
    CompositionLocalProvider(LocalPointerTrail provides trail, LocalMenuBounds provides menuBounds, LocalPlayerMorph provides morph) {
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.trackPointer(trail) { origin }) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val radius = 10.dp.toPx() * blur.value
                renderEffect = if (android.os.Build.VERSION.SDK_INT >= 31 && radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
            },
        ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(c.shell)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding(),
        ) {
            TopBar(container, showSearch, chips = { UpdateChip(container); StreakChip(container) }, search = { SearchRow(container) })
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp).nestedScroll(bar.connection).graphicsLayer {
                    // the page steps back behind the growing player
                    val p = morph.progress
                    alpha = 1f - 0.7f * p
                    scaleX = 1f - 0.04f * p
                    scaleY = 1f - 0.04f * p
                },
            ) {
                // .m-panel: the page the screens (5-6 onwards) draw into
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(c.surface)) {
                    val glow by remember { derivedStateOf { uiState.value.view.name.let { it != ViewName.ARTIST && it != ViewName.SETTINGS } } }
                    if (glow) CoverGlow()
                    val home by remember { derivedStateOf { uiState.value.view.name == ViewName.HOME && !uiState.value.lyricsCenter } }
                    val reload by remember { derivedStateOf { uiState.value.viewReloadNonce } }
                    // a pull rebuilds the open view
                    if (home) PullToRefresh(container, Modifier.fillMaxSize()) { key(reload) { HomeView(container) } }
                    val search by remember { derivedStateOf { uiState.value.view.name == ViewName.SEARCH && !uiState.value.lyricsCenter } }
                    if (search) key(reload) { SearchView(container) }
                    val explore by remember { derivedStateOf { uiState.value.view.name == ViewName.EXPLORE && !uiState.value.lyricsCenter } }
                    if (explore) key(reload) { ExploreView(container) }
                    val mood by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.MOOD && !uiState.value.lyricsCenter }?.param } }
                    mood?.let { id -> key(reload, id) { MoodView(container, id) } }
                    val album by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.ALBUM && !uiState.value.lyricsCenter }?.param } }
                    album?.let { id -> key(reload, id) { AlbumView(container, id) } }
                    val artist by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.ARTIST && !uiState.value.lyricsCenter }?.param } }
                    artist?.let { id -> key(reload, id) { ArtistView(container, id) } }
                    val remote by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.YTPLAYLIST && !uiState.value.lyricsCenter }?.param } }
                    remote?.let { id -> key(reload, id) { RemotePlaylistView(container, id) } }
                    val podcasts by remember { derivedStateOf { uiState.value.view.name == ViewName.PODCASTS && !uiState.value.lyricsCenter } }
                    if (podcasts) key(reload) { PodcastsView(container) }
                    val podcast by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.PODCAST && !uiState.value.lyricsCenter }?.param } }
                    podcast?.let { id -> key(reload, id) { PodcastView(container, id) } }
                    val settingsPage by remember { derivedStateOf { uiState.value.view.name == ViewName.SETTINGS && !uiState.value.lyricsCenter } }
                    if (settingsPage) key(reload) { SettingsView(container) }
                    val replayPage by remember { derivedStateOf { uiState.value.view.name == ViewName.REPLAY && !uiState.value.lyricsCenter } }
                    if (replayPage) key(reload) { ReplayView(container) }
                    val spotifyPage by remember { derivedStateOf { uiState.value.view.name == ViewName.SPOTIFY && uiState.value.view.param == null && !uiState.value.lyricsCenter } }
                    if (spotifyPage) key(reload) { SpotifyView(container) }
                    val ytMusicPage by remember { derivedStateOf { uiState.value.view.name == ViewName.YTMUSIC && uiState.value.view.param == null && !uiState.value.lyricsCenter } }
                    if (ytMusicPage) key(reload) { YtMusicView(container) }
                    val ytMusicList by remember { derivedStateOf { uiState.value.view.takeIf { it.name == ViewName.YTMUSIC && !uiState.value.lyricsCenter }?.param } }
                    ytMusicList?.let { id -> key(reload, id) { YtMusicPlaylistView(container, id) } }
                    val matchedPage by remember { derivedStateOf { uiState.value.view.takeIf { (it.name == ViewName.IMPORT || (it.name == ViewName.SPOTIFY && it.param != null)) && !uiState.value.lyricsCenter } } }
                    matchedPage?.let { v -> key(reload, v.name, v.param) { MatchedPlaylistView(container, v.param.takeIf { v.name == ViewName.SPOTIFY }, v.param.orEmpty()) } }
                    val shelves by remember {
                        derivedStateOf { uiState.value.view.takeIf { (it.name == ViewName.LIBRARY || it.name == ViewName.DOWNLOADS || it.name == ViewName.FOLDER || it.name == ViewName.PLAYLIST || it.name == ViewName.LOCAL) && !uiState.value.lyricsCenter } }
                    }
                    shelves?.let { v -> key(reload, v.name, v.param) { LibraryRoute(container, v) } }
                    if (lyricsCenter) LyricsCenter(container, Modifier.fillMaxSize())
                }
            }
            MiniPlayer(container, keyboard)
            if (!keyboard) HidingBar(bar) {
                Box(
                    Modifier.graphicsLayer {
                        val p = morph.progress
                        translationY = 110.dp.toPx() * p
                        alpha = 1f - MorphMath.smooth(p * 3.5f)
                    },
                ) {
                BottomNav(
                    tab = tab,
                    drawerOpen = mobile.drawerOpen,
                    lyricsCenter = lyricsCenter,
                    onSettings = onSettings,
                    onTab = nav.memory::switchTab,
                    onMenu = { nav.mobile.setDrawer(!nav.mobile.state.value.drawerOpen) },
                )
                }
            }
        }
        PlayerScreen(container) // z 100: under the menu, the dialog and the queue
        // over the frame: the menu (z 115), the dialog (z 120), then the queue sheet (z 160)
        OfflineBar(container)
        Toasts(container)
        Drawer(container)
        FloatingWindows(container) // equalizer / About; under the dialog so "Save as preset" stays usable
        DialogHost(container)
        PlaylistPickerHost(container) // z 120 too, later in the tree
        QueueSheet(container)
        }
        ContextMenuHost(container, menuBounds) // z 300: over everything
    }
    }
}
