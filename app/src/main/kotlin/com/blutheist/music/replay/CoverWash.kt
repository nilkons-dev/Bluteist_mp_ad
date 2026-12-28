package com.blutheist.music.replay

/** `.rp-wash` as pixels: [pixels] is a square of [side] ARGB pixels. */
class Wash(val pixels: IntArray, val side: Int)

/**
 * `filter: blur() saturate(1.7) brightness(1.25); opacity: 0.85` of a small cover. The blur (three box passes of
 * [radius]) spreads into a transparent margin of 3 × [radius], as a CSS blur does, and needs no Android version.
 */
fun coverWash(cover: IntArray, size: Int, radius: Int): Wash {
    val pad = radius * 3
    val side = size + pad * 2
    // premultiplied a, r, g, b
    val planes = Array(4) { FloatArray(side * side) }
    for (y in 0 until size) {
        for (x in 0 until size) {
            val argb = cover[y * size + x]
            val at = (y + pad) * side + x + pad
            planes[0][at] = 1f
            planes[1][at] = ((argb shr 16) and 0xFF) / 255f
            planes[2][at] = ((argb shr 8) and 0xFF) / 255f
            planes[3][at] = (argb and 0xFF) / 255f
        }
    }
    val line = FloatArray(side)
    fun pass(plane: FloatArray, start: Int, step: Int) {
        for (i in 0 until side) line[i] = plane[start + i * step]
        var sum = 0f
        for (i in -radius..radius) if (i in 0 until side) sum += line[i]
        for (i in 0 until side) {
            plane[start + i * step] = sum / (radius * 2 + 1)
            if (i + radius + 1 < side) sum += line[i + radius + 1]
            if (i - radius >= 0) sum -= line[i - radius]
        }
    }
    for (plane in planes) {
        repeat(3) {
            for (y in 0 until side) pass(plane, y * side, 1)
            for (x in 0 until side) pass(plane, x, side)
        }
    }
    val s = 1.7f
    fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    val out = IntArray(side * side) { at ->
        val a = planes[0][at]
        if (a <= 0.001f) return@IntArray 0
        val r = planes[1][at] / a
        val g = planes[2][at] / a
        val b = planes[3][at] / a
        val outR = (0.213f + 0.787f * s) * r + (0.715f - 0.715f * s) * g + (0.072f - 0.072f * s) * b
        val outG = (0.213f - 0.213f * s) * r + (0.715f + 0.285f * s) * g + (0.072f - 0.072f * s) * b
        val outB = (0.213f - 0.213f * s) * r + (0.715f - 0.715f * s) * g + (0.072f + 0.928f * s) * b
        (byte(a * 0.85f) shl 24) or (byte(outR.coerceIn(0f, 1f) * 1.25f) shl 16) or
            (byte(outG.coerceIn(0f, 1f) * 1.25f) shl 8) or byte(outB.coerceIn(0f, 1f) * 1.25f)
    }
    return Wash(out, side)
}
