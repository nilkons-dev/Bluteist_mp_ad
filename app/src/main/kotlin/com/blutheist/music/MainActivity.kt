package com.blutheist.music

import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.ui.onboarding.OnboardingScreen
import com.blutheist.music.ui.onboarding.TourScreen
import androidx.compose.foundation.background
import android.content.ComponentName
import android.os.Bundle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.blutheist.music.ui.intro.IntroScreen
import com.blutheist.music.ui.intro.IntroTargets
import com.blutheist.music.ui.intro.LocalIntroTargets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.data.ThemeMode
import com.blutheist.music.ui.components.LocalCoverUri
import com.blutheist.music.ui.shell.MobileShell
import com.blutheist.music.ui.theme.Appearance
import com.blutheist.music.ui.theme.BlutheistTheme
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.blutheist.music.audio.PlaybackService
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null
    private val container get() = (application as BlutheistApp).container

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let { container.onDeepLink(it) }
        container.openedFiles.onIntent(intent)
    }

    /** Asks for the screen's fastest mode at its current size: some phones hold apps at 60 Hz. */
    private fun preferHighRefresh() {
        @Suppress("DEPRECATION")
        val screen = (if (android.os.Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay) ?: return
        val now = screen.mode
        val best = screen.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        preferHighRefresh()
        // cold start through blutheist://oauth/callback (the browser handed Google's answer back)
        // A rebuilt activity still carries its old intent: don't reopen the Room panel for an invite already shown.
        intent?.dataString
            ?.takeUnless { savedInstanceState != null && it.startsWith("blutheist://room/", ignoreCase = true) }
            ?.let { container.onDeepLink(it) }
        intent?.let { container.openedFiles.onIntent(it) }
        // A rebuilt activity (rotation, theme change) doesn't replay the launch show.
        val intro = savedInstanceState == null || !container.recs.introDone.isCompleted
        if (!intro) container.recs.introDone.complete(Unit)
        setContent { App(intro) }
    }

    @Composable
    private fun App(withIntro: Boolean) {
        val settings by container.settings.state.collectAsStateWithLifecycle()
        val dark = when (settings.themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
        }
        val prefs = remember { getSharedPreferences(AppContainer.PREFS, MODE_PRIVATE) }
        // remembered for the next launch's first frame
        LaunchedEffect(settings.themeMode) {
            container.ready.await()
            prefs.edit().putString(AppContainer.KEY_INTRO_THEME, container.settings.state.value.themeMode.name).apply()
        }
        val systemDark = isSystemInDarkTheme()
        val introLight = remember {
            when (prefs.getString(AppContainer.KEY_INTRO_THEME, null)) {
                ThemeMode.LIGHT.name -> true
                ThemeMode.SYSTEM.name -> !systemDark
                else -> false
            }
        }
        // dark bar icons on the light theme, whatever the system theme says
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        val coverUri: (String) -> String? = remember { { container.localArt.artUri(it) } }
        BlutheistTheme(Appearance(dark, settings.reduceAnimation, settings.reduceDynamicBlur, settings.liquidGlass)) {
            CompositionLocalProvider(LocalCoverUri provides coverUri) {
                var introUp by remember { mutableStateOf(withIntro) }
                var appUp by remember { mutableStateOf(!withIntro) }
                val targets = remember { IntroTargets() }
                Box(Modifier.fillMaxSize()) {
                    if (appUp) {
                        CompositionLocalProvider(LocalIntroTargets provides targets) {
                            // App.tsx's first-run gate: no shell until a mode is chosen
                            val loaded by container.session.loaded.collectAsStateWithLifecycle()
                            val session by container.session.info.collectAsStateWithLifecycle()
                            val resume = session.mode == "guest" && session.freshInstall
                            // set by the sign-in screen, cleared when the feature tour is finished
                            var tour by remember { mutableStateOf(prefs.getBoolean(AppContainer.KEY_TOUR, false)) }
                            when {
                                !loaded -> Box(Modifier.fillMaxSize().background(LocalColors.current.base))
                                session.mode == null || resume || (session.mode == "account" && session.needsUsername) ->
                                    {
                                        LaunchedEffect(Unit) {
                                            prefs.edit().putBoolean(AppContainer.KEY_TOUR, true).apply()
                                            tour = true
                                        }
                                        OnboardingScreen(container, resume)
                                    }
                                else -> Box(Modifier.fillMaxSize()) {
                                    // the tour's closing circle shows the app through it, so both are drawn then
                                    var leavingTour by remember { mutableStateOf(false) }
                                    if (!tour || leavingTour) MobileShell(container) { moveTaskToBack(true) }
                                    if (tour) {
                                        TourScreen(onExit = { leavingTour = true }) {
                                            prefs.edit().putBoolean(AppContainer.KEY_TOUR, false).apply()
                                            tour = false
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (introUp) {
                        IntroScreen(container, introLight, targets, showApp = { appUp = true }) {
                            introUp = false
                            container.recs.introDone.complete(Unit)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.onForeground()
        // Binding a controller keeps the media session service alive and lets Android promote it to a foreground service.
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controller = MediaController.Builder(this, token).buildAsync()
    }

    override fun onStop() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        container.flushOnStop()
        super.onStop()
    }
}
