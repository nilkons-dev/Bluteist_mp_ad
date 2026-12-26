package com.blutheist.music.audio

/** The queue logic the media session buttons call. Stage 4 (player store) installs the real implementation. */
interface Transport {
    fun next()
    fun previous()
}

object NoopTransport : Transport {
    override fun next() {}
    override fun previous() {}
}
