package com.blutheist.music.backend

import kotlinx.serialization.Serializable

/** A song as every list, queue and player in the app carries it (src/types.ts `Track`). */
@Serializable
data class Track(
    /** YouTube video id */
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    /** seconds, 0 = unknown */
    val duration: Int = 0,
    /** best available thumbnail url */
    val thumb: String = "",
    /** catalogue explicit-content flag (YouTube Music) */
    val explicit: Boolean? = null,
    /** the artist's own photo, off the artist page (≠ song artwork) */
    val artistImage: String? = null,
    /** set for local-library tracks (playback resolves via the id) */
    val localPath: String? = null,
    /** a podcast episode — kept out of Replay, recommendations and AutoPlay */
    val episode: Boolean? = null,
)
