package com.blutheist.music.util

import com.blutheist.music.nativebridge.NativeBridge

/** lib/artwork.ts (the logic is native/src/artwork.rs). */
object Artwork {
    /** The cover at [target] px; "" for a URL that must not be shown. */
    fun upgrade(url: String?, target: Int = 544): String = op(0, url, target)
    /** Full-frame artist photo for the About card. */
    fun wide(url: String?): String = op(1, url, 0)
    fun spotifyHiRes(url: String?, includePlaylists: Boolean = false): String = op(2, url, if (includePlaylists) 1 else 0)
    fun urlOk(url: String): Boolean = op(3, url, 0).isNotEmpty()

    private fun op(op: Int, url: String?, arg: Int): String = if (url.isNullOrEmpty()) "" else NativeBridge.artworkOp(op, url, arg)
}
