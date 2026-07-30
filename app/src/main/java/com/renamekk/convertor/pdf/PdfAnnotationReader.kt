package com.renamekk.convertor.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDPage

/**
 * Extracts a drawable model of the annotations on a page.
 *
 * The platform `PdfRenderer` used for page bitmaps does not paint annotations at
 * all, so the editor draws them itself from this model. All annotation kinds the
 * app can create (ink, line, square, circle, text markup, notes) are covered;
 * foreign PDFs with the same subtypes render too.
 */
object PdfAnnotationReader {

    sealed interface Shape {
        val color: Int
    }

    data class Ink(
        val strokes: List<List<Pair<Float, Float>>>,
        override val color: Int,
        val width: Float,
    ) : Shape

    data class Line(
        val x1: Float, val y1: Float, val x2: Float, val y2: Float,
        override val color: Int,
        val width: Float,
        val arrow: Boolean,
    ) : Shape

    data class Box(
        val rect: PdfRect,
        val circle: Boolean,
        override val color: Int,
        val width: Float,
    ) : Shape

    enum class MarkupKind { HIGHLIGHT, UNDERLINE, STRIKEOUT }

    data class Markup(
        val quads: List<PdfRect>,
        val kind: MarkupKind,
        override val color: Int,
    ) : Shape

    data class Note(val x: Float, val y: Float, override val color: Int) : Shape

    fun read(page: PDPage): List<Shape> = runCatching {
        page.annotations.mapNotNull { annotation ->
            val dict = annotation.cosObject
            val subtype = dict.getCOSName(COSName.SUBTYPE)?.name ?: return@mapNotNull null
            val color = colorOf(dict)
            val width = borderWidth(dict)
            when (subtype) {
                "Ink" -> {
                    val inkList = dict.getDictionaryObject(COSName.getPDFName("InkList"))
                        as? COSArray ?: return@mapNotNull null
                    val strokes = inkList.mapNotNull { strokeObj ->
                        val coords = strokeObj as? COSArray ?: return@mapNotNull null
                        (0 until coords.size() / 2).map { i ->
                            num(coords, i * 2) to num(coords, i * 2 + 1)
                        }
                    }
                    Ink(strokes, color, width)
                }
                "Line" -> {
                    val l = dict.getDictionaryObject(COSName.getPDFName("L")) as? COSArray
                        ?: return@mapNotNull null
                    if (l.size() < 4) return@mapNotNull null
                    val arrow = (dict.getDictionaryObject(COSName.getPDFName("LE")) as? COSArray)
                        ?.toList()?.any { (it as? COSName)?.name?.contains("Arrow") == true } == true
                    Line(num(l, 0), num(l, 1), num(l, 2), num(l, 3), color, width, arrow)
                }
                "Square", "Circle" -> {
                    val rect = annotation.rectangle ?: return@mapNotNull null
                    Box(
                        PdfRect(rect.lowerLeftX, rect.lowerLeftY, rect.width, rect.height),
                        circle = subtype == "Circle",
                        color = color,
                        width = width,
                    )
                }
                "Highlight", "Underline", "StrikeOut" -> {
                    val quads = dict.getDictionaryObject(COSName.getPDFName("QuadPoints"))
                        as? COSArray ?: return@mapNotNull null
                    val rects = (0 until quads.size() / 8).map { i ->
                        val o = i * 8
                        // Order: TL TR BL BR (x,y pairs).
                        val xs = listOf(num(quads, o), num(quads, o + 2), num(quads, o + 4), num(quads, o + 6))
                        val ys = listOf(num(quads, o + 1), num(quads, o + 3), num(quads, o + 5), num(quads, o + 7))
                        PdfRect(
                            x = xs.min(),
                            y = ys.min(),
                            width = xs.max() - xs.min(),
                            height = ys.max() - ys.min(),
                        )
                    }
                    Markup(
                        rects,
                        when (subtype) {
                            "Highlight" -> MarkupKind.HIGHLIGHT
                            "Underline" -> MarkupKind.UNDERLINE
                            else -> MarkupKind.STRIKEOUT
                        },
                        color,
                    )
                }
                "Text" -> {
                    val rect = annotation.rectangle ?: return@mapNotNull null
                    Note(rect.lowerLeftX, rect.lowerLeftY, color)
                }
                else -> null
            }
        }
    }.getOrDefault(emptyList())

    private fun num(array: COSArray, index: Int): Float =
        (array.getObject(index) as? COSNumber)?.floatValue() ?: 0f

    private fun colorOf(dict: COSDictionary): Int {
        val c = dict.getDictionaryObject(COSName.getPDFName("C")) as? COSArray
            ?: return 0xFFF3C623.toInt()
        return when (c.size()) {
            3 -> {
                val r = (num(c, 0) * 255).toInt().coerceIn(0, 255)
                val g = (num(c, 1) * 255).toInt().coerceIn(0, 255)
                val b = (num(c, 2) * 255).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            1 -> {
                val v = (num(c, 0) * 255).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            else -> 0xFFF3C623.toInt()
        }
    }

    private fun borderWidth(dict: COSDictionary): Float {
        val bs = dict.getDictionaryObject(COSName.getPDFName("BS")) as? COSDictionary
        val w = bs?.getDictionaryObject(COSName.getPDFName("W")) as? COSNumber
        return w?.floatValue()?.takeIf { it > 0 } ?: 2f
    }
}
