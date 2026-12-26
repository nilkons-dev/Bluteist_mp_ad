package com.blutheist.music.backend

/** Ported from electron/audio-types.ts: the audio files the app plays, in one table. */
object AudioTypes {
    val PLAYABLE: Map<String, String> = mapOf(
        ".mp3" to "audio/mpeg", ".m4a" to "audio/mp4", ".aac" to "audio/aac", ".flac" to "audio/flac",
        ".ogg" to "audio/ogg", ".oga" to "audio/ogg", ".opus" to "audio/ogg", ".wav" to "audio/wav", ".webm" to "audio/webm",
    )
    private val UNPLAYABLE_BY_EXT = mapOf(".wma" to "WMA", ".aiff" to "AIFF", ".aif" to "AIFF", ".aifc" to "AIFF")

    private fun ext(file: String): String {
        val name = file.substringAfterLast('/').substringAfterLast('\\')
        val i = name.lastIndexOf('.')
        return if (i <= 0) "" else name.substring(i).lowercase()   // like path.extname: ".bashrc" has no extension
    }

    fun isPlayable(file: String) = PLAYABLE.containsKey(ext(file))
    /** A file the scan should look at: one it plays, or one it can name as unplayable. */
    fun isKnown(file: String) = isPlayable(file) || UNPLAYABLE_BY_EXT.containsKey(ext(file))
    fun mime(file: String) = PLAYABLE[ext(file)] ?: "application/octet-stream"
    /** The format name when this file can't play here ("WMA", "AIFF", "ALAC"), else null. */
    fun unplayableFormat(file: String, codec: String? = null): String? =
        if (codec == "alac") "ALAC" else UNPLAYABLE_BY_EXT[ext(file)]
}
