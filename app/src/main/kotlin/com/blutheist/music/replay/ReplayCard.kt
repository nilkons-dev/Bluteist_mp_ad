package com.blutheist.music.replay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import com.blutheist.music.R
import com.blutheist.music.backend.ArtworkLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.NumberFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class CardSong(val title: String, val artist: String, val thumb: String)
data class CardArtist(val name: String, val thumb: String, val detail: String)

data class ReplayCardInput(
    /** "November 2026", "This week", "All time" */
    val periodLabel: String,
    val minutes: Long,
    val plays: Long,
    val activeDays: Int,
    val streak: Int,
    val songs: List<CardSong>,
    val artists: List<CardArtist>,
    /** the top album's cover; null draws the record alone */
    val sleeve: String?,
    /** the top song's cover, the record's label */
    val label: String?,
    /** the top song's colours, "R G B" */
    val colors: Pair<String, String>,
)

private const val W = 1080
private const val H = 1920
private const val PAD = 84f
private const val COVER_TIMEOUT_MS = 8000L

/** Replay's 1080×1920 share card (src/lib/replayCard.ts) on android.graphics.Canvas. */
class ReplayCard(
    private val app: Context,
    private val loader: ArtworkLoader,
) {
    /** The card as PNG bytes. */
    suspend fun render(input: ReplayCardInput): ByteArray = withContext(Dispatchers.Default) {
        coroutineScope {
            val label = async { cover(input.label) }
            val sleeve = async { cover(input.sleeve) }
            val songs = input.songs.take(5).map { async { cover(it.thumb) } }
            val artists = input.artists.take(5).map { async { cover(it.thumb) } }
            draw(input, label.await(), sleeve.await(), songs.awaitAll(), artists.awaitAll())
        }
    }

    /** Writes the card where the share sheet can offer it (cacheDir/exports). */
    suspend fun export(png: ByteArray, name: String): File = withContext(Dispatchers.IO) {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), " ").trim().take(100).ifEmpty { "Blutheist Replay" }
        File(app.cacheDir, "exports").apply { mkdirs() }.resolve("$safe.png").apply { writeBytes(png) }
    }

    private suspend fun cover(url: String?): Bitmap? {
        if (url.isNullOrEmpty()) return null
        return withTimeoutOrNull(COVER_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                try {
                    loader.bytes(url)?.let { decode(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1200) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun draw(input: ReplayCardInput, label: Bitmap?, sleeve: Bitmap?, songCovers: List<Bitmap?>, artistPhotos: List<Bitmap?>): ByteArray {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val a = triplet(input.colors.first)
        val b = triplet(input.colors.second)

        // ---- the wash ----
        c.drawColor(Color.rgb(11, 11, 13))
        if (label != null) blurredWash(c, label)
        rect(c, LinearGradient(0f, 0f, 0f, H.toFloat(), intArrayOf(rgb(a, .78f), rgb(a, .3f), Color.argb(0, 11, 11, 13)), floatArrayOf(0f, .42f, .78f), Shader.TileMode.CLAMP))
        rect(c, RadialGradient(W * .88f, H * .1f, W.toFloat(), rgb(b, .55f), rgb(b, 0f), Shader.TileMode.CLAMP))
        rect(c, LinearGradient(0f, H * .4f, 0f, H.toFloat(), intArrayOf(Color.argb(0, 8, 8, 10), rgb(intArrayOf(8, 8, 10), .72f), rgb(intArrayOf(8, 8, 10), .94f)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP))
        grain(c)

        // ---- header ----
        logo(c, PAD, 92f, 56f)
        BitmapFactory.decodeResource(app.resources, R.drawable.blutheist_wordmark, BitmapFactory.Options().apply { inScaled = false })?.let {
            c.drawBitmap(it, null, RectF(PAD + 84, 104f, PAD + 84 + 32f * (1346f / 274f), 136f), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        // Android splits letter spacing around each glyph, the web puts it after: shift by half.
        text(800, 30f, Color.WHITE, 8f, Paint.Align.RIGHT).let { c.drawText("ENCORE", W - PAD + 4, 118f, it) }
        text(500, 30f, white(.72f), 0f, Paint.Align.RIGHT).let { c.drawText(fit(it, input.periodLabel, 420f), W - PAD, 160f, it) }

        // ---- the record slides out of the sleeve ----
        val sleeveImg = sleeve ?: label
        val labelImg = if (sleeve != null) label else (artistPhotos.firstOrNull() ?: label)
        val rx = if (sleeveImg != null) PAD + 560 else W / 2f
        val ry = 500f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        var radius = 300
        var i = 0
        while (radius < 1600) {
            val alpha = max(0f, .055f - i * .0016f)
            if (alpha > 0f) c.drawCircle(rx, ry, radius.toFloat(), ring.apply { color = white(alpha) })
            radius += 34
            i++
        }
        if (sleeveImg != null) {
            record(c, rx, ry, 252f, labelImg, a)
            c.save()
            c.translate(PAD + 250, 500f)
            c.rotate(Math.toDegrees(-.05).toFloat())
            val box = RectF(-250f, -250f, 250f, 250f)
            c.drawRoundRect(box, 14f, 14f, shadowed(Color.rgb(17, 17, 17), 80f, 34f, .6f))
            tile(c, sleeveImg, -250f, -250f, 500f, 14f)
            c.restore()
        } else {
            record(c, rx, ry, 280f, labelImg, a)
        }

        // ---- your minutes ----
        val numbers = NumberFormat.getIntegerInstance()
        val big = text(800, 196f, Color.WHITE, -6f)
        c.drawText(fit(big, numbers.format(input.minutes), W - PAD * 2), PAD - 6 + 3, 1000f, big)
        val lifted = Color.rgb(min(255, b[0] + 80), min(255, b[1] + 80), min(255, b[2] + 80))
        c.drawText("MINUTES LISTENED", PAD - 3.5f, 1050f, text(700, 28f, lifted, 7f))
        val facts = buildList {
            add("${numbers.format(input.plays)} ${if (input.plays == 1L) "play" else "plays"}")
            add("${input.activeDays} ${if (input.activeDays == 1) "day" else "days"}")
            if (input.streak > 1) add("${input.streak}-day streak")
        }.joinToString("  ·  ")
        text(500, 34f, white(.88f)).let { c.drawText(fit(it, facts, W - PAD * 2), PAD, 1108f, it) }

        // ---- top five songs and artists ----
        val colW = (W - PAD * 2 - 44) / 2
        column(c, PAD, colW, "TOP SONGS", false, input.songs.take(5).mapIndexed { n, s -> Triple(songCovers.getOrNull(n), s.title, s.artist) })
        column(c, PAD + colW + 44, colW, "TOP ARTISTS", true, input.artists.take(5).mapIndexed { n, s -> Triple(artistPhotos.getOrNull(n), s.name, s.detail) })

        // ---- footer ----
        c.drawRect(PAD, 1792f, W - PAD, 1794f, Paint().apply { color = white(.12f) })
        c.drawText("Your listening, counted by Blutheist", PAD, 1850f, text(500, 26f, white(.6f)))
        logo(c, W - PAD - 36, 1822f, 36f * (1040f / 1254f))

        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "The card couldn't be drawn" }
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun column(c: Canvas, x: Float, colW: Float, title: String, round: Boolean, rows: List<Triple<Bitmap?, String, String>>) {
        if (rows.isEmpty()) return
        c.drawText(title, x - 3f, 1196f, text(700, 25f, white(.6f), 6f))
        rows.forEachIndexed { i, (img, main, sub) ->
            val y = 1228f + i * 106
            c.drawText((i + 1).toString(), x, y + 50, text(800, 30f, if (i == 0) Color.WHITE else white(.45f)))
            val imgX = x + 40
            tile(c, img, imgX, y + 4, 76f, if (round) 38f else 10f)
            val textX = imgX + 94
            val textW = colW - (textX - x)
            text(700, 29f, Color.WHITE).let { c.drawText(fit(it, main, textW), textX, y + 38, it) }
            text(500, 24f, white(.6f)).let { c.drawText(fit(it, sub, textW), textX, y + 72, it) }
        }
    }

    // ---- helpers ----

    private fun triplet(s: String): IntArray {
        val parts = s.trim().split(Regex("\\s+")).map { it.toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: 0 }
        return IntArray(3) { parts.getOrElse(it) { 0 } }
    }

    private fun rgb(c: IntArray, alpha: Float) = Color.argb((alpha * 255).roundToInt(), c[0], c[1], c[2])
    private fun white(alpha: Float) = Color.argb((alpha * 255).roundToInt(), 255, 255, 255)
    private fun black(alpha: Float) = Color.argb((alpha * 255).roundToInt(), 0, 0, 0)

    private fun rect(c: Canvas, shader: Shader) {
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint(Paint.DITHER_FLAG).apply { this.shader = shader })
    }

    /** The app's fonts fall back to the system sans on Android, as they did in the WebView. */
    private fun text(weight: Int, size: Float, color: Int, spacing: Float = 0f, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.SANS_SERIF, weight, false)
            else Typeface.create(Typeface.SANS_SERIF, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
            textSize = size
            this.color = color
            letterSpacing = spacing / size
            textAlign = align
        }

    private fun fit(paint: Paint, text: String, max: Float): String {
        if (paint.measureText(text) <= max) return text
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) shr 1
            if (paint.measureText(text.substring(0, mid).trimEnd() + "…") <= max) lo = mid else hi = mid - 1
        }
        return text.substring(0, lo).trimEnd() + "…"
    }

    /** A canvas shadowBlur is twice the Gaussian sigma; Android's radius maps to sigma = 0.57735r + 0.5. */
    private fun shadowed(color: Int, blur: Float, dy: Float, alpha: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        setShadowLayer((blur / 2 - .5f) / .57735f, 0f, dy, black(alpha))
    }

    /** A centre-cropped, antialiased image shader for the box at (x, y, w, h). */
    private fun cropPaint(source: Bitmap, x: Float, y: Float, w: Float, h: Float): Paint {
        var img = source
        // Halve large covers first so small tiles don't alias.
        while (img.width / 2 >= w && img.height / 2 >= h) img = Bitmap.createScaledBitmap(img, img.width / 2, img.height / 2, true)
        val s = max(w / img.width, h / img.height)
        val shader = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(x + (w - img.width * s) / 2, y + (h - img.height * s) / 2) })
        return Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
    }

    private fun tile(c: Canvas, img: Bitmap?, x: Float, y: Float, size: Float, radius: Float) {
        val paint = if (img != null) cropPaint(img, x, y, size, size) else Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white(.08f) }
        c.drawRoundRect(RectF(x, y, x + size, y + size), radius, radius, paint)
    }

    private fun record(c: Canvas, cx: Float, cy: Float, r: Float, label: Bitmap?, tint: IntArray) {
        c.drawCircle(cx, cy, r, shadowed(Color.rgb(14, 14, 16), 70f, 30f, .55f))
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawCircle(cx, cy, r, fill.apply { color = rgb(tint, .1f) })
        val groove = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f }
        var rr = r * .36f
        var i = 0
        while (rr < r * .97f) {
            c.drawCircle(cx, cy, rr, groove.apply { color = if (i % 2 == 1) white(.035f) else black(.3f) })
            rr += 3.2f
            i++
        }
        val sheen = SweepGradient(cx, cy, intArrayOf(white(.16f), white(0f), white(0f), white(.1f), white(0f), white(.16f)), floatArrayOf(0f, .13f, .5f, .63f, .78f, 1f))
        sheen.setLocalMatrix(Matrix().apply { setRotate(Math.toDegrees(-.5).toFloat(), cx, cy) })
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = sheen })

        val lr = r * .34f
        if (label != null) {
            c.save()
            c.translate(cx, cy)
            c.rotate(Math.toDegrees(-.22).toFloat())
            c.drawCircle(0f, 0f, lr, cropPaint(label, -lr, -lr, lr * 2, lr * 2))
            c.restore()
        } else {
            c.drawCircle(cx, cy, lr, fill.apply { color = rgb(tint, .9f) })
        }
        c.drawCircle(cx, cy, lr, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = black(.4f) })
        c.drawCircle(cx, cy, r * .03f, fill.apply { color = Color.rgb(5, 5, 5) })
    }

    /** ctx.filter = "blur(90px) saturate(1.3)" at 42%: blurred at 1/6 size (sigma 15 ≈ three box blurs of radius 14). */
    private fun blurredWash(c: Canvas, img: Bitmap) {
        val f = 6f
        val origin = -530f // the drawn box starts at -260; 270 more lets the blur fade out
        val w = (2140 / f).roundToInt()
        val h = (1780 / f).roundToInt()
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val x = (-260 - origin) / f
        val boxW = (W + 520) / f
        val boxH = 1240 / f
        Canvas(small).drawRect(x, x, x + boxW, x + boxH, cropPaint(img, x, x, boxW, boxH))
        var src = IntArray(w * h)
        small.getPixels(src, 0, w, 0, 0, w, h)
        var dst = IntArray(w * h)
        repeat(3) {
            box(src, dst, w, h, 14, true)
            box(dst, src, w, h, 14, false)
        }
        // Outside the picture is transparent black, so the sums are premultiplied; setPixels wants straight alpha.
        for (n in src.indices) {
            val p = src[n]
            val al = p ushr 24
            if (al in 1..254) {
                src[n] = (al shl 24) or (min(255, (p shr 16 and 255) * 255 / al) shl 16) or
                    (min(255, (p shr 8 and 255) * 255 / al) shl 8) or min(255, (p and 255) * 255 / al)
            }
        }
        small.setPixels(src, 0, w, 0, 0, w, h)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            alpha = (.42f * 255).roundToInt()
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.3f) })
        }
        c.drawBitmap(small, null, RectF(origin, origin, origin + w * f, origin + h * f), paint)
    }

    /** One box-blur pass along rows or columns; samples outside count as transparent. */
    private fun box(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val step = if (horizontal) 1 else w
        val size = r * 2 + 1
        for (line in 0 until lines) {
            val base = if (horizontal) line * w else line
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r until len + r) {
                val add = i + r
                if (add in 0 until len) {
                    val p = src[base + add * step]
                    sa += p ushr 24; sr += p shr 16 and 255; sg += p shr 8 and 255; sb += p and 255
                }
                val drop = i - r - 1
                if (drop in 0 until len) {
                    val p = src[base + drop * step]
                    sa -= p ushr 24; sr -= p shr 16 and 255; sg -= p shr 8 and 255; sb -= p and 255
                }
                if (i in 0 until len) dst[base + i * step] = (sa / size shl 24) or (sr / size shl 16) or (sg / size shl 8) or (sb / size)
            }
        }
    }

    /** Fine film grain. */
    private fun grain(c: Canvas) {
        val random = java.util.Random()
        val noise = IntArray(180 * 180) { val v = random.nextInt(256); Color.rgb(v, v, v) }
        val tile = Bitmap.createBitmap(noise, 180, 180, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = (.05f * 255).roundToInt()
        }
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), paint)
    }

    /** brand/blutheist-logo.svg (viewBox 0 80 1254 1040) as paths, [height] tall. */
    private fun logo(c: Canvas, x: Float, y: Float, height: Float) {
        val star = Path().apply {
            moveTo(627f, 100f)
            cubicTo(627f, 250f, 650f, 310f, 740f, 360f); cubicTo(880f, 435f, 1010f, 490f, 1100f, 555f)
            cubicTo(1150f, 590f, 1190f, 596f, 1240f, 596f); cubicTo(1190f, 596f, 1150f, 604f, 1100f, 640f)
            cubicTo(1010f, 705f, 880f, 760f, 740f, 835f); cubicTo(650f, 885f, 627f, 945f, 627f, 1100f)
            cubicTo(627f, 945f, 604f, 885f, 514f, 835f); cubicTo(374f, 760f, 244f, 705f, 154f, 640f)
            cubicTo(104f, 604f, 64f, 596f, 15f, 596f); cubicTo(64f, 596f, 104f, 590f, 154f, 555f)
            cubicTo(244f, 490f, 374f, 435f, 514f, 360f); cubicTo(604f, 310f, 627f, 250f, 627f, 100f)
            close()
        }
        val eye = Path().apply {
            moveTo(268f, 600f)
            cubicTo(420f, 494f, 540f, 466f, 627f, 466f); cubicTo(714f, 466f, 834f, 494f, 985f, 600f)
            cubicTo(834f, 706f, 714f, 734f, 627f, 734f); cubicTo(540f, 734f, 420f, 706f, 268f, 600f)
            close()
        }
        val pupil = Path().apply {
            moveTo(627f, 466f)
            cubicTo(627f, 540f, 680f, 595f, 750f, 600f); cubicTo(680f, 605f, 627f, 660f, 627f, 735f)
            cubicTo(627f, 660f, 574f, 605f, 505f, 600f); cubicTo(574f, 595f, 627f, 540f, 627f, 466f)
            close()
        }
        val iris = Path().apply { addCircle(627f, 600f, 155f, Path.Direction.CW) }
        iris.op(pupil, Path.Op.DIFFERENCE)
        iris.op(eye, Path.Op.INTERSECT)
        star.op(eye, Path.Op.DIFFERENCE)
        star.op(iris, Path.Op.UNION)
        val s = height / 1040f
        star.transform(Matrix().apply { setTranslate(0f, -80f); postScale(s, s); postTranslate(x, y) })
        c.drawPath(star, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }
}
