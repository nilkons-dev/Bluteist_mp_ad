package com.blutheist.music.audio

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The media session's view of the two-deck engine. The notification, lock screen, Bluetooth and Android Auto talk to
 * this one player; it mirrors whichever deck is main and sends commands to the engine.
 *
 * The timeline is [previous, current, next] with the current song in the middle. That makes Android show and enable
 * the Previous / Next buttons; handleSeek maps a jump to index 0 / 2 onto the app's own queue logic.
 */
class DeckPlayer(
    looper: Looper,
    private val engine: AudioEngine,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
) : SimpleBasePlayer(looper) {

    fun refresh() = invalidateState()

    override fun getState(): SimpleBasePlayer.State {
        val np = engine.nowPlaying
        val hasSong = np != null
        val commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        ).build()

        val meta = MediaMetadata.Builder()
            .setTitle(np?.title).setArtist(np?.artist).setAlbumTitle(np?.album)
            .also { b -> np?.art?.takeIf { it.isNotEmpty() }?.let { b.setArtworkUri(Uri.parse(it)) } }
            .build()
        val durUs = engine.mainDuration().takeIf { it > 0 }?.let { it * 1000 }
            ?: np?.durationMs?.takeIf { it > 0 }?.let { it * 1000 } ?: C.TIME_UNSET
        val current = SimpleBasePlayer.MediaItemData.Builder("current")
            .setMediaItem(MediaItem.Builder().setMediaId("current").setMediaMetadata(meta).build())
            .setMediaMetadata(meta)
            .setDurationUs(durUs)
            .setIsSeekable(true)
            .build()
        val filler = { uid: String -> SimpleBasePlayer.MediaItemData.Builder(uid).setMediaItem(MediaItem.Builder().setMediaId(uid).build()).build() }

        val state = when {
            !hasSong -> Player.STATE_IDLE
            engine.isMainBuffering() -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        return SimpleBasePlayer.State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(engine.isMainPlaying(), Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state)
            .setPlaylist(listOf(filler("prev"), current, filler("next")))
            .setCurrentMediaItemIndex(1)
            .setContentPositionMs { engine.mainPosition() }
            .build()
    }

    private var lastKeyAt = 0L

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // A phone applies the button at once; a second press within 450 ms means "next" (a headset's double press), counted from timestamps.
        val t = android.os.SystemClock.elapsedRealtime()
        if (lastKeyAt != 0L && t - lastKeyAt < 450) {
            lastKeyAt = 0L
            onNext()
            return Futures.immediateVoidFuture()
        }
        lastKeyAt = t
        engine.nativeTransport(playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when {
            mediaItemIndex >= 2 -> onNext()
            mediaItemIndex <= 0 -> onPrevious()
            else -> engine.seek(engine.mainDeck, positionMs)
        }
        return Futures.immediateVoidFuture()
    }
}
