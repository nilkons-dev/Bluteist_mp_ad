package com.blutheist.music.covers

/** lib/coverDrum.ts: the onboarding's drum of covers as data; the CoverDrum UI draws it. */
data class DrumCover(val title: String, val artist: String, val kind: String, val art: String)

object CoverDrum {
    /** Places round one ring. */
    const val PER_RING = 12
    /** Degrees between neighbouring places. */
    const val STEP = 360.0 / PER_RING

    /** Top ring first; place 0 faces the viewer at the start. */
    val drum: List<List<DrumCover>> get() = DRUM_DATA
    val rings: Int get() = DRUM_DATA.size

    private val SIZE = Regex("=w\\d+-h\\d+-l\\d+-rj\\z")

    /** Which place on a ring faces the viewer when the ring is turned [angle] degrees. */
    fun frontTile(angle: Double, count: Int = PER_RING): Int {
        // JS Math.round: half goes up
        val turns = kotlin.math.floor(-angle / (360.0 / count) + 0.5).toLong()
        return (((turns % count) + count) % count).toInt()
    }

    /** The size a drum tile needs; the wall and the warm-up use the same URL. */
    fun drumArt(art: String): String = art.replace(SIZE, "=w240-h240-l80-rj")

    /** `warmDrum`'s fetch order (middle rows first, each cover once); the UI prefetches six at a time. */
    fun warmOrder(): List<String> =
        listOf(2, 1, 3, 0, 4).flatMap { DRUM_DATA.getOrElse(it) { emptyList() } }.map { it.art }.distinct().map(::drumArt)
}
