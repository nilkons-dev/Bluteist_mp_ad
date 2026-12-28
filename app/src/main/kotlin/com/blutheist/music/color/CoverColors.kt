package com.blutheist.music.color

import com.blutheist.music.backend.ArtworkLoader
import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.util.LogFailures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A cover's reading (lib/coverColor.ts). [data] is the native layout (native/src/color.rs `pack`). */
class CoverRead(val data: DoubleArray) {
    val lightness: Double get() = data[0]
    /** Share of the cover with real colour: 0 for black and white. */
    val colored: Double get() = data[1]
    /** How bright the Home glow of this cover is; a cover that couldn't be read uses 0.62. */
    val glowBrightness: Double get() = data[2]
}

/** The colours a surface wears for a cover (lib/palette.ts `ArtworkPalette`), as ARGB. */
data class ArtworkPalette(
    val background: Int,
    val wash: Int,
    val elevated: Int,
    val accent: Int,
    val onBackground: Int,
    val onBackgroundVariant: Int,
    val divider: Int,
    val glow: Int,
    val end: Int,
)

/**
 * lib/palette.ts without React: the read cache, the retries and the "keep the last palette" rule. In Compose:
 * `produceState(remember(url) { colors.initial(url, light) }, url, light) { colors.palettes(url, light).collect { value = it } }`,
 * keeping the previous value while a new cover is read.
 */
class CoverColors(private val loader: ArtworkLoader) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + LogFailures)

    /* LRU: access order, the oldest goes first. */
    private val cache = object : LinkedHashMap<String, CoverRead>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CoverRead>): Boolean = size > CACHE_ENTRIES
    }

    @Volatile
    private var lastDark: ArtworkPalette? = null

    /** The cached reading, if any (also marks it newest). */
    @Synchronized
    fun peek(url: String): CoverRead? = cache[url]

    @Synchronized
    private fun remember(url: String, read: CoverRead) {
        cache[url] = read
    }

    /** The cover's reading, from the cache or the artwork; null when it can't be read. */
    suspend fun read(url: String): CoverRead? = peek(url) ?: readArtwork(url)?.also { remember(url, it) }

    /** Warms the cache for the next song's cover. */
    fun prewarm(url: String?) {
        if (url.isNullOrEmpty() || peek(url) != null) return
        scope.launch { read(url) }
    }

    fun toPalette(read: CoverRead?, light: Boolean): ArtworkPalette {
        val c = NativeBridge.artworkPalette(read?.data, light)
        return ArtworkPalette(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8])
    }

    private fun neutral(light: Boolean): ArtworkPalette = toPalette(null, light)

    /** The first frame: the cached reading, else neutral (light) or the last dark palette. */
    fun initial(url: String?, light: Boolean): ArtworkPalette {
        val known = url?.let(::peek)
        return when {
            known != null -> toPalette(known, light)
            light -> neutral(true)
            else -> lastDark ?: neutral(false)
        }
    }

    /** What the surface should change to for [url]. A miss is retried: the network may still be waking. */
    fun palettes(url: String?, light: Boolean): Flow<ArtworkPalette> = flow {
        var found: CoverRead? = null
        if (!url.isNullOrEmpty()) {
            for (n in 0..RETRIES) {
                found = read(url)
                if (found != null || n == RETRIES) break
                delay(400L * (n + 1))
            }
        }
        val palette = toPalette(found, light)
        if (!light) lastDark = palette
        emit(palette)
    }

    private suspend fun readArtwork(url: String): CoverRead? = try {
        loader.pixels(url, PALETTE_PX)?.let { px ->
            withContext(Dispatchers.Default) { NativeBridge.coverRead(px, PALETTE_PX, PALETTE_PX)?.let(::CoverRead) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val CACHE_ENTRIES = 128
        const val PALETTE_PX = 64
        const val RETRIES = 4
    }
}
