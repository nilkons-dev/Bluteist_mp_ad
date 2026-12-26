package com.blutheist.music.nativebridge

/** Thin JNI surface to the Rust core (native/). Keep every function pure and allocation-light. */
object NativeBridge {
    init { System.loadLibrary("blutheist_native") }

    /** 30-band live spectrum from mono PCM; levels 0..100. */
    external fun spectrum(pcm: FloatArray, sampleRate: Float, bands: Int): FloatArray

    /** mode 0 = LRC, 1 = enhanced LRC, 2 = karaoke (QRC/YRC) -> JSON lines; mode 3 -> "true"/"false". */
    external fun parseLyrics(raw: String, mode: Int): String

    /** op 0 cleanTitle, 1 queryTitle, 2 searchTitle, 3 searchArtist, 4 plainWords, 5 creditForms (JSON array). */
    external fun titleOp(op: Int, text: String): String

    /** Does a catalogue entry name the playing recording? qDuration / length in seconds, 0 or NaN when unknown. */
    external fun namesRecording(
        name: String, artist: String, qTitle: String, qArtist: String,
        qDuration: Double, length: Double, plainText: Boolean,
    ): Boolean

    /** op 0 search page (arg "videos" or ""), 1 suggestions (arg = query), 2 browse item, 3 continuation token. */
    external fun ytmParse(op: Int, json: String, arg: String): String

    /** op 0 TTML, 1 provider payload, 2 provider result (arg = source), 3 instrumental gaps; JSON out. */
    external fun lyricsOp(op: Int, input: String, arg: String): String

    /** Pure provider logic: op 0 LyricsPlus, 1 PaxSenix, 2 KuGou file, 3 LRCLIB search hits, 4 LRCLIB record; JSON out. */
    external fun providerOp(op: Int, input: String, arg: String): String

    /** Track matching and radio picking (electron/track-match.ts, src/lib/radio-filter.ts); JSON in/out. See `matching::match_op`. */
    external fun matchOp(op: Int, input: String, arg: String): String

    /** Artwork URL rewritten to a `target`-px rendition (electron/artwork.ts `upgradeThumb`). */
    external fun upgradeThumb(url: String, target: Int): String

    /** The M4A file with title/artist/album/cover written into it (electron/m4a-tags.ts); null when it is not a tag-able MP4. */
    external fun m4aTag(file: ByteArray, title: String, artist: String, album: String?, cover: ByteArray?, coverIsPng: Boolean): ByteArray?

    /** Local-library pure logic (electron/local-library.ts): op 0 seed (JSON), 1 normalize folder path, 2 track base for a path, 3 non-music; JSON out. */
    external fun localOp(op: Int, input: String, arg: String): String

    /** The file's ReplayGain track gain in dB (ID3v2/APEv2/FLAC/Ogg/Opus/MP4 tags), NaN when it has none. */
    external fun gainFromFile(path: String): Double

    /** The file's lyrics tags (ID3 USLT, Vorbis LYRICS, MP4 ©lyr, APE Lyrics) as a JSON array of strings, LRC-rebuilt like the original. */
    external fun lyricsTagsFromFile(path: String): String

    /** One play-queue reducer (native/src/queue.rs, golden-tested against the original player store): `{"state":…,"result":…}`. */
    external fun queueOp(op: String, stateJson: String, argsJson: String): String

    /** Recommendation-engine pure logic (native/src/recs.rs, golden-tested against taste.ts/sides.ts/region.ts): JSON in, JSON out. */
    external fun recsOp(op: String, argsJson: String): String

    /**
     * Song analysis (native/src/analysis.rs, golden-tested against analysis.ts). [left]/[right] are DIRECT native-order float32
     * buffers of [frames] samples ([right] null for mono). Returns [head, tail, lufs, onset, introBpm, introAt, outroBpm, outroAt],
     * NaN = none; null on bad input.
     */
    external fun analyse(left: java.nio.ByteBuffer, right: java.nio.ByteBuffer?, frames: Int, sampleRate: Int): DoubleArray?

    /** coverColor.ts `readCover` on `Bitmap.getPixels` output; layout in native/src/color.rs `pack`. null = nothing to read. */
    external fun coverRead(argb: IntArray, width: Int, height: Int): DoubleArray?

    /** palette.ts `toPalette`: nine ARGB colours; [read] null gives the neutral palette. */
    external fun artworkPalette(read: DoubleArray?, light: Boolean): IntArray

    /** ambient.ts `extractPalette`: [primary, secondary] as ARGB, or null. */
    external fun ambientPalette(argb: IntArray): IntArray?

    /** lib/artwork.ts; see `util/Artwork`. */
    external fun artworkOp(op: Int, url: String, arg: Int): String

    /** lib/romanize.ts: the line in Latin letters, or null. Call once per line and remember it, never per frame. */
    external fun romanize(line: String): String?
}
