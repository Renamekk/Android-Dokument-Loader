package com.renamekk.convertor.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * All raster processing for the scanner: EXIF-aware decoding, perspective
 * correction, rotation and the enhancement filters.
 *
 * Everything here is pure Android graphics — no native libraries — so it works
 * identically on every ABI and adds nothing to the APK.
 */
object ImageOps {

    /** Decodes [file] honouring EXIF orientation, capped at [maxDim] on the long side. */
    fun decode(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val oriented = applyExif(raw, file)

        val long = max(oriented.width, oriented.height)
        if (long <= maxDim) return oriented
        val scale = maxDim.toFloat() / long
        val scaled = Bitmap.createScaledBitmap(
            oriented,
            (oriented.width * scale).roundToInt().coerceAtLeast(1),
            (oriented.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun applyExif(bitmap: Bitmap, file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val out = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (out !== bitmap) bitmap.recycle()
        return out
    }

    /**
     * Cuts the [quad] out of [source] and flattens it to a rectangle, removing
     * perspective distortion. Output size follows the average of the quad's opposite
     * side lengths so proportions stay natural.
     */
    fun perspectiveCorrect(source: Bitmap, quad: Quad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val src = floatArrayOf(
            quad.x0 * w, quad.y0 * h,
            quad.x1 * w, quad.y1 * h,
            quad.x2 * w, quad.y2 * h,
            quad.x3 * w, quad.y3 * h,
        )
        fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax
            val dy = by - ay
            return sqrt(dx * dx + dy * dy)
        }
        val outW = ((dist(src[0], src[1], src[2], src[3]) + dist(src[6], src[7], src[4], src[5])) / 2f)
            .roundToInt().coerceIn(16, 4096)
        val outH = ((dist(src[0], src[1], src[6], src[7]) + dist(src[2], src[3], src[4], src[5])) / 2f)
            .roundToInt().coerceIn(16, 4096)

        val dst = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat(),
        )
        val matrix = Matrix()
        if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    fun rotate(source: Bitmap, degrees: Int): Bitmap {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return source
        val matrix = Matrix().apply { postRotate(d.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    // ------------------------------------------------------------------ filters

    /**
     * Runs the full page recipe: perspective crop, rotation, filter, brightness
     * and contrast. [maxDim] bounds the working resolution — pass a small value for
     * live previews and a large one for the final export.
     */
    fun processPage(page: ScanPage, maxDim: Int): Bitmap? {
        val source = decode(page.original, maxDim) ?: return null
        val cropped = perspectiveCorrect(source, page.quad)
        if (cropped !== source) source.recycle()
        val rotated = rotate(cropped, page.rotationDegrees)
        if (rotated !== cropped) cropped.recycle()
        val filtered = applyFilter(rotated, page.filter)
        if (filtered !== rotated) rotated.recycle()
        return applyBrightnessContrast(filtered, page.brightness, page.contrast)
    }

    /**
     * The enhancement filters.
     *
     * Every non-trivial filter starts by flattening the lighting rather than by cranking
     * up contrast. That ordering is the whole difference between a readable scan and the
     * over-inked look the old pipeline produced: a global contrast stretch has to be
     * violent enough to whiten the darkest corner of an unevenly lit photo, and by the
     * time it is, the text everywhere else has been crushed into fat black blobs.
     * Dividing out the illumination first makes the paper uniformly white on its own, so
     * only a gentle stretch is left to apply and the letters keep their real weight.
     */
    fun applyFilter(source: Bitmap, filter: ScanFilter): Bitmap = when (filter) {
        ScanFilter.ORIGINAL -> source

        ScanFilter.COLOR -> {
            val flat = normalizeIllumination(source, keepColor = true)
            stretchHistogram(flat, saturationBoost = 1.18f, gentle = true)
                .also { if (it !== flat) flat.recycle() }
        }

        ScanFilter.AUTO -> {
            val flat = normalizeIllumination(source, keepColor = true)
            stretchHistogram(flat, saturationBoost = 1f, gentle = true)
                .also { if (it !== flat) flat.recycle() }
        }

        ScanFilter.GRAY -> {
            val flat = normalizeIllumination(source, keepColor = false)
            stretchHistogram(flat, saturationBoost = 1f, gentle = true)
                .also { if (it !== flat) flat.recycle() }
        }

        ScanFilter.BLACK_WHITE -> {
            val flat = normalizeIllumination(source, keepColor = false)
            adaptiveThreshold(flat).also { if (it !== flat) flat.recycle() }
        }
    }

    /**
     * Divides the picture by its own smooth background.
     *
     * The background is estimated on a heavily reduced copy — by definition it varies
     * slowly, so a 96-pixel version carries all of it — and then stretched back up. That
     * keeps the memory cost to a few hundred kilobytes instead of the tens of megabytes a
     * full-resolution blur of a 12-megapixel photo would need.
     *
     * Ink is far darker than the local paper level, so it survives the division; a shadow
     * across the page, a warm desk lamp or a phone's own shadow do not.
     */
    fun normalizeIllumination(source: Bitmap, keepColor: Boolean): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 8 || h < 8) return source

        val bgDim = 96
        val bw = max(8, w * bgDim / max(w, h))
        val bh = max(8, h * bgDim / max(w, h))
        val small = Bitmap.createScaledBitmap(source, bw, bh, true)
        val smallPixels = IntArray(bw * bh)
        small.getPixels(smallPixels, 0, bw, 0, 0, bw, bh)
        if (small !== source) small.recycle()

        // A max-filter followed by a blur: the paper level is the *bright* end of a
        // neighbourhood, not its average, otherwise dense text would drag the estimate
        // down and come back out grey.
        val lum = IntArray(bw * bh) { i ->
            val p = smallPixels[i]
            (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }
        val radius = max(2, min(bw, bh) / 10)
        val bright = IntArray(bw * bh)
        for (y in 0 until bh) {
            for (x in 0 until bw) {
                var best = 0
                for (dy in -radius..radius step 2) {
                    val yy = (y + dy).coerceIn(0, bh - 1)
                    for (dx in -radius..radius step 2) {
                        val xx = (x + dx).coerceIn(0, bw - 1)
                        val v = lum[yy * bw + xx]
                        if (v > best) best = v
                    }
                }
                bright[y * bw + x] = best
            }
        }
        val background = boxBlur(bright, bw, bh, radius)

        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val sy = (y * bh / h).coerceIn(0, bh - 1)
            for (x in 0 until w) {
                val sx = (x * bw / w).coerceIn(0, bw - 1)
                val level = background[sy * bw + sx].coerceAtLeast(24)
                val i = y * w + x
                val p = pixels[i]
                // 242 rather than 255: leaving a little headroom stops light grey paper
                // texture from clipping to a flat, plasticky white.
                val gain = 242f / level
                val r = (Color.red(p) * gain).toInt().coerceIn(0, 255)
                val g = (Color.green(p) * gain).toInt().coerceIn(0, 255)
                val b = (Color.blue(p) * gain).toInt().coerceIn(0, 255)
                pixels[i] = if (keepColor) {
                    Color.rgb(r, g, b)
                } else {
                    val v = (r * 299 + g * 587 + b * 114) / 1000
                    Color.rgb(v, v, v)
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun boxBlur(values: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val horizontal = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (dx in -radius..radius) {
                    val xx = (x + dx).coerceIn(0, w - 1)
                    sum += values[y * w + xx]
                    count++
                }
                horizontal[y * w + x] = sum / count
            }
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (dy in -radius..radius) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    sum += horizontal[yy * w + x]
                    count++
                }
                out[y * w + x] = sum / count
            }
        }
        return out
    }

    private fun grayscale(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint()
        paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /**
     * Contrast stretch.
     *
     * [gentle] is used after illumination normalisation, where the paper is already
     * white: it clips far less of the histogram and, crucially, caps the gain. An
     * uncapped stretch on an already-flat image is exactly what turned mid-grey strokes
     * into solid black.
     */
    private fun stretchHistogram(
        source: Bitmap,
        saturationBoost: Float,
        gentle: Boolean = false,
    ): Bitmap {
        val sampled = if (max(source.width, source.height) > 400) {
            Bitmap.createScaledBitmap(source, source.width * 400 / max(source.width, source.height), source.height * 400 / max(source.width, source.height), false)
        } else {
            source
        }
        val histogram = IntArray(256)
        val pixels = IntArray(sampled.width * sampled.height)
        sampled.getPixels(pixels, 0, sampled.width, 0, 0, sampled.width, sampled.height)
        for (p in pixels) {
            val lum = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
            histogram[lum]++
        }
        if (sampled !== source) sampled.recycle()

        val total = pixels.size
        // The dark clip stays tiny: printed text *is* the dark tail of the histogram, and
        // clipping several per cent of it is what welds neighbouring letters together.
        val lowClip = if (gentle) total / 400 else total * 3 / 100
        val highClip = if (gentle) total / 200 else total * 3 / 100
        var lo = 0
        var acc = 0
        while (lo < 255 && acc < lowClip) { acc += histogram[lo]; lo++ }
        var hi = 255
        acc = 0
        while (hi > 0 && acc < highClip) { acc += histogram[hi]; hi-- }
        if (hi - lo < 24) return source // flat image; stretching would just blow up noise

        val maxGain = if (gentle) 1.45f else 4f
        val scale = (255f / (hi - lo)).coerceAtMost(maxGain)
        val offset = -lo * scale
        val matrix = ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, offset,
                0f, scale, 0f, 0f, offset,
                0f, 0f, scale, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        if (saturationBoost != 1f) {
            matrix.postConcat(ColorMatrix().apply { setSaturation(saturationBoost) })
        }
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint()
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /**
     * Sauvola-style adaptive threshold: each pixel is compared against the mean *and the
     * spread* of its neighbourhood. This is the "Чёрно-белый" scan filter.
     *
     * Two things keep the letters thin. The threshold sits a fixed distance below the
     * local mean rather than at a percentage of it, so a pixel has to be genuinely darker
     * than its surroundings to become ink — a proportional rule blackens far too much on
     * a bright page. And a neighbourhood with almost no spread is declared blank: without
     * that test, sensor noise in an empty margin has nothing to be compared against
     * except itself and comes out as grey speckle.
     *
     * The statistics are gathered on a quarter-scale copy. They describe a slowly varying
     * neighbourhood, so nothing is lost, and it avoids allocating a pair of
     * full-resolution integral images — around 70 MB on an export-sized page.
     */
    private fun adaptiveThreshold(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val sw = max(8, (w + 3) / 4)
        val sh = max(8, (h + 3) / 4)
        val smallBitmap = Bitmap.createScaledBitmap(source, sw, sh, true)
        val smallPixels = IntArray(sw * sh)
        smallBitmap.getPixels(smallPixels, 0, sw, 0, 0, sw, sh)
        if (smallBitmap !== source) smallBitmap.recycle()

        val gray = IntArray(sw * sh) { i ->
            val p = smallPixels[i]
            (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }

        val stride = sw + 1
        val sum = LongArray(stride * (sh + 1))
        val sumSq = LongArray(stride * (sh + 1))
        for (y in 0 until sh) {
            var rowSum = 0L
            var rowSqSum = 0L
            for (x in 0 until sw) {
                val v = gray[y * sw + x].toLong()
                rowSum += v
                rowSqSum += v * v
                sum[(y + 1) * stride + (x + 1)] = sum[y * stride + (x + 1)] + rowSum
                sumSq[(y + 1) * stride + (x + 1)] = sumSq[y * stride + (x + 1)] + rowSqSum
            }
        }

        // A window a little wider than a line of text: big enough to contain paper on
        // both sides of a stroke, small enough to follow a gradient across the page.
        val half = (max(sw, sh) / 22).coerceAtLeast(4)
        val out = IntArray(w * h)

        for (y in 0 until h) {
            val sy = (y / 4).coerceIn(0, sh - 1)
            val y0 = max(0, sy - half)
            val y1 = min(sh - 1, sy + half)
            for (x in 0 until w) {
                val sx = (x / 4).coerceIn(0, sw - 1)
                val x0 = max(0, sx - half)
                val x1 = min(sw - 1, sx + half)
                val count = ((x1 - x0 + 1) * (y1 - y0 + 1)).toLong()
                val s = sum[(y1 + 1) * stride + (x1 + 1)] - sum[y0 * stride + (x1 + 1)] -
                    sum[(y1 + 1) * stride + x0] + sum[y0 * stride + x0]
                val sq = sumSq[(y1 + 1) * stride + (x1 + 1)] - sumSq[y0 * stride + (x1 + 1)] -
                    sumSq[(y1 + 1) * stride + x0] + sumSq[y0 * stride + x0]
                val mean = s.toDouble() / count
                val variance = (sq.toDouble() / count - mean * mean).coerceAtLeast(0.0)
                val deviation = sqrt(variance)

                val p = pixels[y * w + x]
                val value = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000

                val ink = if (deviation < 7.0) {
                    // Nothing but paper here.
                    false
                } else {
                    value < mean - max(11.0, deviation * 0.42)
                }
                out[y * w + x] = if (ink) Color.BLACK else Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(out, 0, w, 0, 0, w, h)
        return bitmap
    }

    fun applyBrightnessContrast(source: Bitmap, brightness: Int, contrast: Int): Bitmap {
        if (brightness == 0 && contrast == 0) return source
        val b = brightness * 1.27f // -127..127
        val c = 1f + contrast / 100f // 0..2
        val t = 128f * (1 - c) + b
        val matrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint()
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        source.recycle()
        return out
    }

    /** Mean luminance 0..255 of a small decode; used for the "недостаточно света" hint. */
    fun meanLuminance(bitmap: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bitmap, 32, 32, false)
        val pixels = IntArray(32 * 32)
        small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        if (small !== bitmap) small.recycle()
        var sum = 0L
        for (p in pixels) {
            sum += (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }
        return (sum / pixels.size).toInt()
    }
}
