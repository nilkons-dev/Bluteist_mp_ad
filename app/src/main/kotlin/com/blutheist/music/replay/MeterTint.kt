package com.blutheist.music.replay

/** `filter: brightness(1.6) saturate(1.2)` of `.rp-meter > i`, on an 0xRRGGBB colour; the result is opaque ARGB. */
fun meterTint(rgb: Int): Int {
    fun lift(shift: Int) = (((rgb shr shift) and 0xFF) / 255f * 1.6f).coerceAtMost(1f)
    val r = lift(16)
    val g = lift(8)
    val b = lift(0)
    val s = 1.2f
    fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    val outR = (0.213f + 0.787f * s) * r + (0.715f - 0.715f * s) * g + (0.072f - 0.072f * s) * b
    val outG = (0.213f - 0.213f * s) * r + (0.715f + 0.285f * s) * g + (0.072f - 0.072f * s) * b
    val outB = (0.213f - 0.213f * s) * r + (0.715f - 0.715f * s) * g + (0.072f + 0.928f * s) * b
    return (0xFF shl 24) or (byte(outR) shl 16) or (byte(outG) shl 8) or byte(outB)
}
