package com.renamekk.convertor.scan

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the outline of a sheet of paper in a photo.
 *
 * The approach is classical rather than ML: the image is shrunk, converted to a gradient
 * map, and each of the four borders is located as the straight line (allowing tilt) with
 * the strongest accumulated edge response in its search zone. Intersecting the four lines
 * yields a candidate quad.
 *
 * Finding four strong lines is the easy part — *any* scene has four strongest lines,
 * which is why an early version happily "detected" a document when the phone was pointed
 * at the ceiling. The candidate is therefore scored on three independent properties
 * before it is believed at all:
 *
 * * **Edge strength** — how much of a real border the four lines actually sit on.
 * * **Rectangularity** — corners near 90°, opposite sides of similar length. A sheet seen
 *   at an angle is still a projected rectangle; a random arrangement of edges is not.
 * * **Surface contrast** — the inside differs from the outside, and the inside is fairly
 *   uniform. Paper is a flat, evenly lit patch sitting on something else.
 *
 * A candidate that fails the combined score is reported as "no document", so the scanner
 * shows no frame and refuses to shoot.
 */
object DocDetector {

    /**
     * @param quality 0..1 combined confidence that this really is a sheet of paper.
     * @param sharpness 0..1 estimate of focus, from the strength of the strongest edges.
     *   A hand-held shot that is merely moving still has crisp edges; a genuinely smeared
     *   one does not, which is what lets auto-capture reject blur without demanding that
     *   the phone be held perfectly still.
     */
    data class Detection(
        val quad: Quad,
        val confidence: Float,
        val sharpness: Float,
        val quality: Float,
    )

    private const val LIVE_DIM = 256
    private const val STILL_DIM = 480
    private const val MAX_TILT = 0.30f // how far a border may slant, as a fraction of size

    /** Score a live camera frame must reach before the outline is even drawn. */
    const val LIVE_THRESHOLD = 0.46f

    /** A still photo is analysed more carefully, so a slightly lower bar is safe. */
    const val STILL_THRESHOLD = 0.34f

    /**
     * @param thorough true for an imported photo or a captured still, where a larger
     *   working image and a finer line search are affordable and worth it.
     */
    fun detect(bitmap: Bitmap, thorough: Boolean = false): Detection? {
        val workDim = if (thorough) STILL_DIM else LIVE_DIM
        val scale = workDim.toFloat() / max(bitmap.width, bitmap.height)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(32)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(32)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)

        val gray = IntArray(w * h)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }

        // Directional Sobel responses: gy finds horizontal borders, gx vertical ones.
        val gx = FloatArray(w * h)
        val gy = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val a = gray[i - w - 1]; val b = gray[i - w]; val c = gray[i - w + 1]
                val d = gray[i - 1]; val f = gray[i + 1]
                val g = gray[i + w - 1]; val hh = gray[i + w]; val k = gray[i + w + 1]
                gx[i] = abs((c + 2 * f + k) - (a + 2 * d + g)).toFloat()
                gy[i] = abs((g + 2 * hh + k) - (a + 2 * b + c)).toFloat()
            }
        }

        val tiltY = (h * MAX_TILT).toInt()
        val tiltX = (w * MAX_TILT).toInt()
        val steps = if (thorough) 64 else 40

        val top = bestHorizontal(gy, w, h, 0, h * 45 / 100, tiltY, steps) ?: return null
        val bottom = bestHorizontal(gy, w, h, h * 55 / 100, h - 1, tiltY, steps) ?: return null
        val left = bestVertical(gx, w, h, 0, w * 45 / 100, tiltX, steps) ?: return null
        val right = bestVertical(gx, w, h, w * 55 / 100, w - 1, tiltX, steps) ?: return null

        val p0 = intersect(left, top, w, h) ?: return null
        val p1 = intersect(right, top, w, h) ?: return null
        val p2 = intersect(right, bottom, w, h) ?: return null
        val p3 = intersect(left, bottom, w, h) ?: return null

        val quad = Quad(
            (p0.first / w).coerceIn(0f, 1f), (p0.second / h).coerceIn(0f, 1f),
            (p1.first / w).coerceIn(0f, 1f), (p1.second / h).coerceIn(0f, 1f),
            (p2.first / w).coerceIn(0f, 1f), (p2.second / h).coerceIn(0f, 1f),
            (p3.first / w).coerceIn(0f, 1f), (p3.second / h).coerceIn(0f, 1f),
        )
        if (quad.isDegenerate) return null

        // Confidence: mean per-pixel edge strength along the found borders (0..~255),
        // squashed into 0..1. Weak lines mean we probably latched onto texture noise.
        val strength = (top.score + bottom.score + left.score + right.score) / 4f
        val confidence = (strength / 90f).coerceIn(0f, 1f)

        val rectangularity = rectangularity(quad, w.toFloat(), h.toFloat())
        val surface = surfaceScore(gray, w, h, quad)
        val area = quad.area
        // A sheet worth scanning fills a decent part of the frame but is not the frame.
        val areaScore = when {
            area < 0.10f -> 0f
            area > 0.985f -> 0.2f
            else -> 1f
        }

        val quality = (0.40f * confidence + 0.34f * rectangularity + 0.26f * surface) * areaScore
        val threshold = if (thorough) STILL_THRESHOLD else LIVE_THRESHOLD
        if (quality < threshold) return null

        return Detection(quad, confidence, sharpness(gx, gy, w, h), quality)
    }

    // ---------------------------------------------------------------- scoring

    /**
     * How much the quad looks like a rectangle seen in perspective: corners near right
     * angles and opposite sides of comparable length.
     */
    private fun rectangularity(quad: Quad, w: Float, h: Float): Float {
        val p = quad.points()
        val xs = FloatArray(4) { p[it * 2] * w }
        val ys = FloatArray(4) { p[it * 2 + 1] * h }

        var angleScore = 0f
        for (i in 0 until 4) {
            val prev = (i + 3) % 4
            val next = (i + 1) % 4
            val ax = xs[prev] - xs[i]; val ay = ys[prev] - ys[i]
            val bx = xs[next] - xs[i]; val by = ys[next] - ys[i]
            val la = hypot(ax, ay)
            val lb = hypot(bx, by)
            if (la < 1f || lb < 1f) return 0f
            val cos = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
            // cos == 0 at a right angle; allow a generous perspective tilt.
            angleScore += (1f - (abs(cos) / 0.55f)).coerceIn(0f, 1f)
        }
        angleScore /= 4f

        fun side(i: Int, j: Int) = hypot(xs[j] - xs[i], ys[j] - ys[i])
        val topLen = side(0, 1)
        val bottomLen = side(3, 2)
        val leftLen = side(0, 3)
        val rightLen = side(1, 2)
        val horizontalBalance = min(topLen, bottomLen) / max(topLen, bottomLen).coerceAtLeast(1f)
        val verticalBalance = min(leftLen, rightLen) / max(leftLen, rightLen).coerceAtLeast(1f)

        // A page is not a sliver; reject extreme aspect ratios outright.
        val aspect = ((topLen + bottomLen) / 2f) / ((leftLen + rightLen) / 2f).coerceAtLeast(1f)
        if (aspect < 0.25f || aspect > 4f) return 0f

        return (0.5f * angleScore + 0.25f * horizontalBalance + 0.25f * verticalBalance)
            .coerceIn(0f, 1f)
    }

    /**
     * Does the inside look like a separate, evenly lit surface?
     *
     * Two signals, either of which is enough on its own: the inside differs in brightness
     * from what surrounds it, or the inside is markedly more uniform than the frame as a
     * whole. Together they separate a sheet on a desk from a wall, a ceiling or a carpet.
     */
    private fun surfaceScore(gray: IntArray, w: Int, h: Int, quad: Quad): Float {
        val p = quad.points()
        val cx = (p[0] + p[2] + p[4] + p[6]) / 4f
        val cy = (p[1] + p[3] + p[5] + p[7]) / 4f

        var insideSum = 0.0
        var insideSqSum = 0.0
        var insideCount = 0
        // Sample a grid well inside the quad, pulled 22 % towards the centre so the
        // border itself never contaminates the measurement.
        for (gyi in 1..8) {
            for (gxi in 1..8) {
                val u = gxi / 9f
                val v = gyi / 9f
                val bx = lerp(lerp(p[0], p[2], u), lerp(p[6], p[4], u), v)
                val by = lerp(lerp(p[1], p[3], u), lerp(p[7], p[5], u), v)
                val sx = ((bx + (cx - bx) * 0.22f) * w).toInt().coerceIn(0, w - 1)
                val sy = ((by + (cy - by) * 0.22f) * h).toInt().coerceIn(0, h - 1)
                val value = gray[sy * w + sx]
                insideSum += value
                insideSqSum += value.toDouble() * value
                insideCount++
            }
        }
        if (insideCount == 0) return 0f
        val insideMean = insideSum / insideCount
        val insideVar = (insideSqSum / insideCount - insideMean * insideMean).coerceAtLeast(0.0)

        var outsideSum = 0.0
        var outsideCount = 0
        val band = max(2, min(w, h) / 12)
        for (y in 0 until h) {
            val edgeRow = y < band || y >= h - band
            for (x in 0 until w) {
                if (!edgeRow && x >= band && x < w - band) continue
                if (contains(quad, x.toFloat() / w, y.toFloat() / h)) continue
                outsideSum += gray[y * w + x]
                outsideCount++
            }
        }

        val contrast = if (outsideCount < 32) {
            // The quad reaches the frame edges, so there is nothing to compare against.
            0.35f
        } else {
            (abs(insideMean - outsideSum / outsideCount) / 70.0).coerceIn(0.0, 1.0).toFloat()
        }
        // Standard deviation of a printed page stays low; textured scenes run much higher.
        val uniformity = (1.0 - Math.sqrt(insideVar) / 70.0).coerceIn(0.0, 1.0).toFloat()

        return max(contrast, uniformity * 0.85f)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Winding test against the quad, used to exclude its interior from the outside band. */
    private fun contains(quad: Quad, x: Float, y: Float): Boolean {
        val p = quad.points()
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = p[i * 2]; val yi = p[i * 2 + 1]
            val xj = p[j * 2]; val yj = p[j * 2 + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /**
     * Focus estimate: the mean of the strongest few per cent of gradient magnitudes.
     *
     * A mean over the whole frame is dominated by flat paper and barely moves when the
     * shot goes soft; the top percentile tracks exactly the thin, high-contrast strokes
     * that smear first.
     */
    private fun sharpness(gx: FloatArray, gy: FloatArray, w: Int, h: Int): Float {
        val magnitudes = FloatArray((w - 2) * (h - 2))
        var n = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                magnitudes[n++] = gx[i] + gy[i]
            }
        }
        if (n == 0) return 0f
        java.util.Arrays.sort(magnitudes, 0, n)
        val from = (n * 0.97f).toInt().coerceIn(0, n - 1)
        var sum = 0f
        for (i in from until n) sum += magnitudes[i]
        val mean = sum / (n - from).coerceAtLeast(1)
        // ~700 is a crisp printed edge on this working resolution.
        return (mean / 700f).coerceIn(0f, 1f)
    }

    private class Line(val offsetStart: Float, val offsetEnd: Float, val score: Float)

    /** Strongest near-horizontal line whose end offsets stay within [from, to]. */
    private fun bestHorizontal(
        gy: FloatArray, w: Int, h: Int, from: Int, to: Int, tilt: Int, steps: Int,
    ): Line? {
        var best: Line? = null
        val step = max(1, (to - from) / steps)
        for (y0 in from..to step step) {
            var y1 = max(from, y0 - tilt)
            while (y1 <= min(to, y0 + tilt)) {
                var sum = 0f
                var x = 1
                while (x < w - 1) {
                    val y = y0 + (y1 - y0) * x / w
                    if (y in 1 until h - 1) sum += gy[y * w + x]
                    x += 2
                }
                val score = sum / (w / 2f)
                if (best == null || score > best.score) best = Line(y0.toFloat(), y1.toFloat(), score)
                y1 += max(1, tilt / 8)
            }
        }
        return best
    }

    private fun bestVertical(
        gx: FloatArray, w: Int, h: Int, from: Int, to: Int, tilt: Int, steps: Int,
    ): Line? {
        var best: Line? = null
        val step = max(1, (to - from) / steps)
        for (x0 in from..to step step) {
            var x1 = max(from, x0 - tilt)
            while (x1 <= min(to, x0 + tilt)) {
                var sum = 0f
                var y = 1
                while (y < h - 1) {
                    val x = x0 + (x1 - x0) * y / h
                    if (x in 1 until w - 1) sum += gx[y * w + x]
                    y += 2
                }
                val score = sum / (h / 2f)
                if (best == null || score > best.score) best = Line(x0.toFloat(), x1.toFloat(), score)
                x1 += max(1, tilt / 8)
            }
        }
        return best
    }

    /**
     * Intersects a vertical-ish line (offsets are x at y=0 and y=h) with a
     * horizontal-ish line (offsets are y at x=0 and x=w).
     */
    private fun intersect(vLine: Line, hLine: Line, w: Int, h: Int): Pair<Float, Float>? {
        val vx0 = vLine.offsetStart
        val vdx = (vLine.offsetEnd - vLine.offsetStart) / h
        val hy0 = hLine.offsetStart
        val hdy = (hLine.offsetEnd - hLine.offsetStart) / w
        val denom = 1f - vdx * hdy
        if (abs(denom) < 1e-4f) return null
        val x = (vx0 + vdx * hy0) / denom
        val y = hy0 + hdy * x
        return x to y
    }

    /**
     * Smooths detections across frames and decides when the shot is good enough.
     *
     * Three things here are what make hand-held scanning workable:
     *
     * 1. **Smoothing.** The drawn outline is an exponential blend of recent detections, so
     *    normal hand tremor no longer makes the frame jump around.
     * 2. **Tolerance.** Stability is measured against the smoothed quad with a threshold
     *    sized for a hand, not a tripod. Small drift keeps the counter rising instead of
     *    resetting it to zero.
     * 3. **Grace frames.** A couple of frames where detection fails — a hand crossing the
     *    page, a flicker of glare — no longer wipe the outline and the progress towards a
     *    shot; only a sustained loss does.
     */
    class Tracking(
        val quad: Quad?,
        val stableFrames: Int,
        /** 0..1, how far the document moved since the last frame relative to tolerance. */
        val motion: Float,
        val sharpness: Float,
        val confidence: Float,
        val quality: Float,
        val lost: Boolean,
    )

    class StabilityTracker(
        /** Corner drift, as a fraction of the frame, still counted as "held steady". */
        private val stableTolerance: Float = 0.045f,
        private val smoothing: Float = 0.4f,
        private val graceFrames: Int = 4,
    ) {
        private var smoothed: Quad? = null
        private var lastRaw: Quad? = null
        private var stableFrames = 0
        private var missing = 0
        private var lastSharpness = 0f
        private var lastConfidence = 0f
        private var lastQuality = 0f

        fun update(detection: Detection?): Tracking {
            if (detection == null) {
                missing++
                if (missing > graceFrames) {
                    smoothed = null
                    lastRaw = null
                    stableFrames = 0
                    return Tracking(null, 0, 1f, lastSharpness, 0f, 0f, lost = true)
                }
                // Hold the last outline for a moment: a single missed frame is noise.
                return Tracking(
                    smoothed, stableFrames, 1f, lastSharpness, lastConfidence, lastQuality,
                    lost = false,
                )
            }

            missing = 0
            lastSharpness = detection.sharpness
            lastConfidence = detection.confidence
            lastQuality = detection.quality
            val raw = detection.quad
            val previous = lastRaw
            lastRaw = raw

            val current = smoothed
            smoothed = if (current == null) raw else current.blend(raw, smoothing)

            val delta = if (previous == null) Float.MAX_VALUE else raw.maxDelta(previous)
            stableFrames = if (delta < stableTolerance) stableFrames + 1 else 1
            val motion = if (delta == Float.MAX_VALUE) 1f else (delta / stableTolerance).coerceIn(0f, 4f)

            return Tracking(
                quad = smoothed,
                stableFrames = stableFrames,
                motion = motion,
                sharpness = detection.sharpness,
                confidence = detection.confidence,
                quality = detection.quality,
                lost = false,
            )
        }

        fun reset() {
            smoothed = null
            lastRaw = null
            stableFrames = 0
            missing = 0
        }
    }
}
