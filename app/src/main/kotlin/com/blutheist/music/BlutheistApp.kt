package com.blutheist.music

import android.app.Application
import androidx.media3.common.util.UnstableApi
import com.blutheist.music.audio.AudioEngine
import com.blutheist.music.audio.NoopTransport
import com.blutheist.music.audio.Transport

class BlutheistApp : Application() {
    /** The object graph (stores, backend services); built here once, used by the UI and the playback service. */
    lateinit var container: AppContainer
        private set

    /** One engine for the whole process: the UI drives it, the media session service mirrors it. */
    lateinit var engine: AudioEngine
        private set

    /** The queue logic behind the notification's next / previous buttons: the player store once the container exists. */
    @Volatile var transport: Transport = NoopTransport

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        com.blutheist.music.diag.installDiag(this) // DIAG
        container = AppContainer(this)
        // the YouTube stream source is read when a deck is built, i.e. at the first play, never at launch
        engine = AudioEngine(this, ytSource = { container.ytSource })
        container.attachEngine(engine)
        transport = container.player
        container.start()
    }
}
