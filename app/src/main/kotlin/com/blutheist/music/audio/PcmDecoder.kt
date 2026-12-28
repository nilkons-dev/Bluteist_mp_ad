package com.blutheist.music.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Averaging resampler: each output sample is the mean of the source interval it covers (anti-aliased when shrinking, a held
 * value when growing). The browser's decodeAudioData resamples too; analysis only needs the envelope, not hi-fi audio.
 */
class BoxResampler(sourceRate: Int, targetRate: Int, private val emit: (Float) -> Unit) {
    private val ratio = sourceRate.toDouble() / targetRate
    private var acc = 0.0
    private var filled = 0.0

    fun push(sample: Float) {
        var remaining = 1.0
        while (remaining > 1e-12) {
            val take = Math.min(ratio - filled, remaining)
            acc += sample * take
            filled += take
            remaining -= take
            if (filled >= ratio - 1e-9) {
                emit((acc / ratio).toFloat())
                acc = 0.0
                filled = 0.0
            }
        }
    }
}

/** A growing direct float32 buffer (off the Java heap; handed to Rust without a copy). */
class PcmSink(initialFrames: Int) {
    var bytes: ByteBuffer = alloc(Math.max(1024, initialFrames)); private set
    private var floats: FloatBuffer = bytes.asFloatBuffer()
    var frames = 0; private set

    fun put(v: Float) {
        if (frames == floats.capacity()) grow()
        floats.put(frames++, v)
    }

    private fun grow() {
        val bigger = alloc(floats.capacity() + floats.capacity() / 2 + 1024)
        bytes.clear()
        bigger.put(bytes)
        bytes = bigger
        floats = bytes.asFloatBuffer()
    }

    private companion object {
        fun alloc(frames: Int): ByteBuffer = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
    }
}

class Pcm(val left: PcmSink, val right: PcmSink?, val rate: Int) {
    val frames get() = left.frames
}

/** MediaExtractor + MediaCodec decode of a whole song to 1–2 channels of float32 at [targetRate]. Blocking: call off the main thread. */
object PcmDecoder {
    private const val TIMEOUT_US = 10_000L

    /** [path] is an absolute file path, or a content:// / file:// uri (needs [context]). Null when the file can't be decoded. */
    fun decode(context: Context, path: String, targetRate: Int, durationHintSec: Int): Pcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (path.startsWith("/")) extractor.setDataSource(path) else extractor.setDataSource(context, Uri.parse(path), null)
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            extractor.selectTrack(index)
            val inFormat = extractor.getTrackFormat(index)
            val mime = inFormat.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime).also { it.configure(inFormat, null, null, 0); it.start() }

            val capacity = Math.max(1, durationHintSec) * targetRate + targetRate
            val left = PcmSink(capacity)
            var right: PcmSink? = null
            var resL: BoxResampler? = null
            var resR: BoxResampler? = null
            var channels = 0
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idle = 0

            while (!outputDone) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        resL = BoxResampler(rate, targetRate) { left.put(it) }
                        if (channels >= 2) {
                            val r = right ?: PcmSink(capacity).also { right = it }
                            resR = BoxResampler(rate, targetRate) { r.put(it) }
                        }
                    }
                    o >= 0 -> {
                        idle = 0
                        if (info.size > 0 && channels > 0) {
                            val out = codec.getOutputBuffer(o)!!
                            out.position(info.offset); out.limit(info.offset + info.size)
                            out.order(ByteOrder.nativeOrder())
                            if (floatPcm) {
                                val fb = out.asFloatBuffer()
                                val frames = fb.remaining() / channels
                                for (k in 0 until frames) {
                                    resL?.push(fb.get(k * channels))
                                    resR?.push(fb.get(k * channels + 1))
                                }
                            } else {
                                val sb = out.asShortBuffer()
                                val frames = sb.remaining() / channels
                                for (k in 0 until frames) {
                                    resL?.push(sb.get(k * channels) / 32768f)
                                    resR?.push(sb.get(k * channels + 1) / 32768f)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    else -> if (inputDone && ++idle > 300) return null // a decoder that never finishes
                }
            }
            if (left.frames == 0) return null
            return Pcm(left, right?.takeIf { it.frames == left.frames }, targetRate)
        } catch (_: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }
}
