package com.blutheist.music.audio

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener

/**
 * The "everything else" source of the player: `blutheist-yt://` goes to the YouTube stream source, any other URL (http/https)
 * to a plain HTTP source. (file/content/asset are handled before this by the default source.)
 */
@UnstableApi
class SchemeRoutingFactory(private val yt: DataSource.Factory?) : DataSource.Factory {
    override fun createDataSource(): DataSource = Router(yt, DefaultHttpDataSource.Factory())

    private class Router(private val ytFactory: DataSource.Factory?, private val http: DataSource.Factory) : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) { listeners.add(transferListener) }

        override fun open(dataSpec: DataSpec): Long {
            val target = if (dataSpec.uri.scheme == YtStreamDataSource.SCHEME) {
                (ytFactory ?: throw java.io.IOException("stream source not ready")).createDataSource()
            } else http.createDataSource()
            listeners.forEach { target.addTransferListener(it) }
            active = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active!!.read(buffer, offset, length)
        override fun getUri(): Uri? = active?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
        override fun close() { try { active?.close() } finally { active = null } }
    }
}
