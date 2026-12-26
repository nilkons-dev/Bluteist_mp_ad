package com.blutheist.music.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** End points (x0, y0, x1, y1) of a CSS `linear-gradient(<deg>deg, …)` over a w×h box (0deg = up, clockwise). */
fun cssGradientEnds(deg: Float, w: Float, h: Float): FloatArray {
    val a = deg * PI.toFloat() / 180f
    val dx = sin(a)
    val dy = -cos(a)
    val half = (abs(w * dx) + abs(h * dy)) / 2f
    return floatArrayOf(w / 2 - dx * half, h / 2 - dy * half, w / 2 + dx * half, h / 2 + dy * half)
}

/**
 * Left edge of the `.skeleton` gradient tile (tile = 2w) at progress [t] in 0..1. `background-position` runs
 * 200% → -200%, and a percentage p offsets an oversized image by (w - 2w)·p = -w·p.
 */
fun shimmerOffset(t: Float, w: Float): Float = -w * (2f - 4f * t)
