package com.renamekk.convertor.scan

import java.io.File

/**
 * A normalised quadrilateral: four corners in the order top-left, top-right,
 * bottom-right, bottom-left, each coordinate in 0..1 relative to the source image.
 *
 * Keeping corners relative lets the same quad drive the low-resolution live preview,
 * the mid-resolution crop editor and the full-resolution final warp.
 */
data class Quad(
    val x0: Float, val y0: Float, // top-left
    val x1: Float, val y1: Float, // top-right
    val x2: Float, val y2: Float, // bottom-right
    val x3: Float, val y3: Float, // bottom-left
) {
    fun points(): FloatArray = floatArrayOf(x0, y0, x1, y1, x2, y2, x3, y3)

    /** Largest corner displacement between two quads, for frame-stability tracking. */
    fun maxDelta(other: Quad): Float {
        val a = points()
        val b = other.points()
        var max = 0f
        for (i in 0 until 8 step 2) {
            val dx = a[i] - b[i]
            val dy = a[i + 1] - b[i + 1]
            val d = kotlin.math.sqrt(dx * dx + dy * dy)
            if (d > max) max = d
        }
        return max
    }

    /** Corner-by-corner blend, used to damp camera shake in the live preview. */
    fun blend(other: Quad, weight: Float): Quad {
        val w = weight.coerceIn(0f, 1f)
        val inv = 1f - w
        return Quad(
            x0 * inv + other.x0 * w, y0 * inv + other.y0 * w,
            x1 * inv + other.x1 * w, y1 * inv + other.y1 * w,
            x2 * inv + other.x2 * w, y2 * inv + other.y2 * w,
            x3 * inv + other.x3 * w, y3 * inv + other.y3 * w,
        )
    }

    /** Fraction of the frame the quad covers, 0..1. */
    val area: Float
        get() = 0.5f * kotlin.math.abs(
            x0 * y1 - x1 * y0 + x1 * y2 - x2 * y1 + x2 * y3 - x3 * y2 + x3 * y0 - x0 * y3,
        )

    val isDegenerate: Boolean
        get() {
            // Shoelace area; a usable document quad covers a meaningful share of the frame.
            val area = 0.5f * kotlin.math.abs(
                x0 * y1 - x1 * y0 + x1 * y2 - x2 * y1 + x2 * y3 - x3 * y2 + x3 * y0 - x0 * y3,
            )
            return area < 0.05f
        }

    companion object {
        val FULL = Quad(0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f)
    }
}

enum class ScanFilter { ORIGINAL, AUTO, COLOR, GRAY, BLACK_WHITE }

/**
 * One captured page. [original] is the untouched capture (camera JPEG or imported
 * image); everything else is a recipe applied on demand, so any step can be redone
 * without quality loss.
 */
data class ScanPage(
    val id: Long,
    val original: File,
    val quad: Quad = Quad.FULL,
    val rotationDegrees: Int = 0,
    val filter: ScanFilter = ScanFilter.AUTO,
    /** -100..100 */
    val brightness: Int = 0,
    /** -100..100 */
    val contrast: Int = 0,
    /** Recognised text; null until OCR ran for this page. */
    val ocrText: String? = null,
)
