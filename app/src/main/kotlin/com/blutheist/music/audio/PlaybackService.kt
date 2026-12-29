package com.blutheist.music.audio

import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.blutheist.music.BlutheistApp

/**
 * Hosts the media session (notification, lock screen, Bluetooth, Android Auto) over the app-wide [AudioEngine].
 * The engine itself lives in the Application so playback state survives the service being recreated.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var deckPlayer: DeckPlayer? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as BlutheistApp
        val engine = app.engine
        val player = DeckPlayer(
            looper = mainLooper,
            engine = engine,
            onNext = { app.transport.next() },
            onPrevious = { app.transport.previous() },
        )
        deckPlayer = player
        engine.onSessionInvalidated = { player.refresh() }
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiped away from recents: keep playing if music is playing, otherwise stop. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val engine = (application as BlutheistApp).engine
        if (!engine.isMainPlaying()) {
            clearDiscordCard()
            stopSelf()
        }
    }

    private fun clearDiscordCard() = (application as BlutheistApp).container.discordPresence.clearOnRemoval()

    override fun onDestroy() {
        clearDiscordCard()
        (application as BlutheistApp).engine.onSessionInvalidated = null
        session?.release()
        session = null
        deckPlayer = null
        super.onDestroy()
    }
}
