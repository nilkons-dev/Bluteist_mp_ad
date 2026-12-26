package com.blutheist.music.ui

import com.blutheist.music.ui.player.PlayerMath
import com.blutheist.music.ui.player.PlayerMath.Axis
import com.blutheist.music.ui.player.PlayerMath.Release
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected numbers come from running the original's formulas (PlayerScreen.tsx) in Node. */
class PlayerMathTest {
    @Test fun sheetMatchesOriginal() {
        // dy, offset, scale, radius at a height of 800
        val rows = listOf(
            listOf(-60f, -9f, 1.001125f, 0f), listOf(0f, 0f, 1f, 0f), listOf(12f, 12f, 0.9985f, 4f), listOf(40f, 40f, 0.995f, 12f),
            listOf(150f, 150f, 0.98125f, 34f), listOf(300f, 300f, 0.9625f, 34f), listOf(560f, 560f, 0.93f, 34f), listOf(900f, 900f, 0.93f, 34f),
        )
        for ((dy, o, s, r) in rows) {
            val got = PlayerMath.sheetOffset(dy)
            assertEquals(o, got, 1e-4f)
            assertEquals(s, PlayerMath.sheetScale(got, 800f), 1e-5f)
            assertEquals(r, PlayerMath.sheetRadius(got, 800f), 0f)
        }
    }

    @Test fun axisAndRelease() {
        assertEquals(Axis.NONE, PlayerMath.axis(Axis.NONE, 10f, -10f))
        assertEquals(Axis.VERTICAL, PlayerMath.axis(Axis.NONE, 3f, 11f))
        assertEquals(Axis.HORIZONTAL, PlayerMath.axis(Axis.NONE, 11f, 11f))
        assertEquals(Axis.HORIZONTAL, PlayerMath.axis(Axis.HORIZONTAL, 0f, 200f))
        assertEquals(Release.CLOSE, PlayerMath.release(Axis.VERTICAL, 0f, 161f, 1000f, 800f, false))
        assertEquals(Release.SETTLE, PlayerMath.release(Axis.VERTICAL, 0f, 160f, 1000f, 800f, false))
        assertEquals(Release.CLOSE, PlayerMath.release(Axis.VERTICAL, 0f, 61f, 100f, 800f, false))
        assertEquals(Release.NEXT, PlayerMath.release(Axis.HORIZONTAL, -71f, 0f, 100f, 800f, false))
        assertEquals(Release.PREV, PlayerMath.release(Axis.HORIZONTAL, 71f, 0f, 100f, 800f, false))
        assertEquals(Release.SETTLE, PlayerMath.release(Axis.HORIZONTAL, 70f, 0f, 100f, 800f, false))
        assertEquals(Release.SETTLE, PlayerMath.release(Axis.HORIZONTAL, 200f, 0f, 100f, 800f, true))
    }

    @Test fun keyframesFollowOffsets() {
        val at = floatArrayOf(0f, 0.38f, 0.39f, 1f)
        val x = floatArrayOf(0f, 16f, -16f, 0f)
        assertEquals(0f, PlayerMath.keyframes(0f, at, x), 0f)
        assertEquals(8f, PlayerMath.keyframes(0.19f, at, x), 1e-4f)
        assertEquals(0f, PlayerMath.keyframes(0.385f, at, x), 1e-3f)
        assertEquals(-16f, PlayerMath.keyframes(0.39f, at, x), 1e-3f)
        assertEquals(0f, PlayerMath.keyframes(1f, at, x), 1e-4f)
    }

    @Test fun spectrumNumbers() {
        // expected values from the same formulas in Node (MobileSpectrum.tsx)
        assertEquals(0.57091471579488, PlayerMath.synthLevel(0, 1.0), 1e-9)
        assertEquals(0.22077791648644687, PlayerMath.synthLevel(29, 12.5), 1e-9)
        assertEquals(0.35984435603596443, PlayerMath.barStep(0.045, 1.0, 0.016), 1e-9)
        assertEquals(0.9033780960553864, PlayerMath.barStep(1.0, 0.045, 0.016), 1e-9)
        assertEquals(0.4975, PlayerMath.liveRef(0.5, 0.1), 1e-12)
        assertEquals(0.35, PlayerMath.liveRef(0.3, 0.1), 0.0)
        assertEquals(0.98, PlayerMath.liveLevel(0.9, 0.6), 1e-12)
        assertEquals(0.3844462079694078, PlayerMath.liveLevel(0.3, 0.6), 1e-9)
    }

    @Test fun seekAndDownload() {
        assertEquals(0f, PlayerMath.seekRatio(5f, 10f, 100f), 0f)
        assertEquals(0.5f, PlayerMath.seekRatio(60f, 10f, 100f), 0f)
        assertEquals(1f, PlayerMath.seekRatio(500f, 10f, 0f), 0f)
        val cases = listOf(0.0 to 0, 0.004 to 0, 0.005 to 1, 0.5 to 50, 1.0 to 100, 1.5 to 2, 55.5 to 56, 101.0 to 100, -3.0 to 0)
        for ((i, o) in cases) assertEquals(o, PlayerMath.downloadPercent(i))
    }
}
