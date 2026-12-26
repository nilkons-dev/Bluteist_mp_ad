package com.blutheist.music.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.blutheist.music.nativebridge.NativeBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Collects the most recent mono PCM of both decks so the live spectrum can be computed from exactly what is being
 * played (through a crossfade too) without Android's Visualizer, i.e. without the RECORD_AUDIO permission.
 * Writers run on the players' audio threads; the reader on the UI thread. A torn read only blurs one frame.
 */
class SpectrumHub {
    private val size = 4096
    private class Ring(size: Int) {
        val buf = FloatArray(size)
        @Volatile var pos = 0
        @Volatile var rate = 44100f
        @Volatile var lastWriteNs = 0L
    }
    private val rings = arrayOf(Ring(size), Ring(size))
    /** Deck volumes (so a fading-out deck counts for less). Written by the engine on the main thread. */
    @Volatile var volume0 = 1f
    @Volatile var volume1 = 1f

    internal fun write(deck: Int, mono: FloatArray, count: Int, sampleRate: Int) {
        val r = rings[deck]
        var p = r.pos
        for (i in 0 until count) { r.buf[p] = mono[i]; p = if (p + 1 == size) 0 else p + 1 }
        r.pos = p
        r.rate = sampleRate.toFloat()
        r.lastWriteNs = System.nanoTime()
    }

    private val window = 2048
    private val mix = FloatArray(window)

    /** 30 band levels, 0..100, or null when nothing has played for a moment. Call from one thread (the UI's frame loop). */
    fun levels(bands: Int): FloatArray? {
        val now = System.nanoTime()
        var any = false
        java.util.Arrays.fill(mix, 0f)
        var rate = 44100f
        for (d in 0..1) {
            val r = rings[d]
            if (now - r.lastWriteNs > 300_000_000L) continue
            any = true
            rate = r.rate
            val g = if (d == 0) volume0 else volume1
            var p = (r.pos - window + size) % size
            for (i in 0 until window) { mix[i] += r.buf[p] * g; p = if (p + 1 == size) 0 else p + 1 }
        }
        if (!any) return null
        return NativeBridge.spectrum(mix, rate, bands)
    }
}

/** Pass-through audio processor that copies a mono mix of the PCM into the hub. Does not alter the sound. */
class SpectrumTap(private val hub: SpectrumHub, private val deck: Int) : BaseAudioProcessor() {
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var rate = 44100
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET   // inactive for formats we do not read; sound is untouched
        }
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        encoding = inputAudioFormat.encoding
        rate = inputAudioFormat.sampleRate
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        // read a copy, then hand the untouched bytes on
        val view = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val bytesPer = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frames = remaining / (bytesPer * channels)
        // keep only the tail of a large buffer: the spectrum needs the latest ~2048 frames
        val keep = minOf(frames, 2048)
        view.position(view.position() + (frames - keep) * bytesPer * channels)
        if (scratch.size < keep) scratch = FloatArray(keep)
        for (f in 0 until keep) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += if (encoding == C.ENCODING_PCM_FLOAT) view.float else view.short / 32768f
            }
            scratch[f] = sum / channels
        }
        hub.write(deck, scratch, keep, rate)
        val out = replaceOutputBuffer(remaining)
        out.put(inputBuffer)
        out.flip()
    }
}
