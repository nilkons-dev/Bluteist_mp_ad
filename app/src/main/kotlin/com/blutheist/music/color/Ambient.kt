package com.blutheist.music.color

import com.blutheist.music.backend.ArtworkLoader
import com.blutheist.music.nativebridge.NativeBridge
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** `--ambient-0` / `--ambient-1` as ARGB. */
data class AmbientColors(val primary: Int, val secondary: Int)

/** lib/ambient.ts: the current artwork's two colours, for the app background, player bar and full-screen player. */
class Ambient(private val loader: ArtworkLoader) {
    private val cache = ConcurrentHashMap<String, AmbientColors>()
    private val current = MutableStateFlow(FALLBACK)
    val colors: StateFlow<AmbientColors> = current.asStateFlow()

    /** `setAmbientFromArtwork`: applies [url]'s colours; neutral (and null) without a readable artwork. */
    suspend fun set(url: String?): AmbientColors? {
        val colors = if (url.isNullOrEmpty()) null else cache[url] ?: extract(url)?.also { cache[url] = it }
        current.value = colors ?: FALLBACK
        return colors
    }

    /** `extractPalette`: uncached, applies nothing. */
    suspend fun extract(url: String): AmbientColors? = try {
        loader.pixels(url, SIZE)?.let { px ->
            withContext(Dispatchers.Default) { NativeBridge.ambientPalette(px)?.let { AmbientColors(it[0], it[1]) } }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val SIZE = 30
        /* No hue of its own, so an unread sleeve stays black. */
        val FALLBACK = AmbientColors(0xFF3C3C40.toInt(), 0xFF28282C.toInt())
    }
}
