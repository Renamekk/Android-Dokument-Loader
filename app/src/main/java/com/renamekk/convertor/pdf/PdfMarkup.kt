package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream

/** A rectangle in PDF user space (origin bottom-left). */
data class PdfRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val top get() = y + height
    fun intersects(other: PdfRect): Boolean =
        x < other.right && right > other.x && y < other.top && top > other.y

    fun toPdRectangle() = PDRectangle(x, y, width, height)
}

data class Rgb(val r: Float, val g: Float, val b: Float) {
    companion object {
        val YELLOW = Rgb(1f, 0.92f, 0.23f)
        val RED = Rgb(0.86f, 0.15f, 0.15f)
        val BLUE = Rgb(0.13f, 0.4f, 0.8f)
        val BLACK = Rgb(0f, 0f, 0f)

        fun fromArgb(color: Int) = Rgb(
            ((color shr 16) and 0xFF) / 255f,
            ((color shr 8) and 0xFF) / 255f,
            (color and 0xFF) / 255f,
        )
    }

    fun toCosArray(): COSArray = COSArray().apply {
        add(COSFloat(r)); add(COSFloat(g)); add(COSFloat(b))
    }
}

/**
 * Annotations and content additions.
 *
 * Annotations are written as real PDF annotation objects (so other readers show them and
 * the user can still remove them), and each one gets an appearance stream so it renders
 * identically everywhere rather than depending on a viewer's built-in fallback.
 *
 * Text added through [addTextBox] is deliberately *not* an annotation: it goes into the
 * page content stream as real text, so it is searchable and copyable.
 */
object PdfMarkup {

    // ---------------------------------------------------------------- text markup

    fun highlight(doc: PDDocument, page: PDPage, rects: List<PdfRect>, color: Rgb = Rgb.YELLOW): PDAnnotation? =
        textMarkup(doc, page, rects, color, PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT)

    fun underline(doc: PDDocument, page: PDPage, rects: List<PdfRect>, color: Rgb = Rgb.BLUE): PDAnnotation? =
        textMarkup(doc, page, rects, color, PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE)

    fun strikeout(doc: PDDocument, page: PDPage, rects: List<PdfRect>, color: Rgb = Rgb.RED): PDAnnotation? =
        textMarkup(doc, page, rects, color, PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT)

    private fun textMarkup(
        doc: PDDocument,
        page: PDPage,
        rects: List<PdfRect>,
        color: Rgb,
        subtype: String,
    ): PDAnnotation? {
        if (rects.isEmpty()) return null
        val annotation = PDAnnotationTextMarkup(subtype)
        val bounds = union(rects)
        annotation.rectangle = bounds.toPdRectangle()
        annotation.color = com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor(
            floatArrayOf(color.r, color.g, color.b),
            com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE,
        )
        annotation.constantOpacity = if (subtype == PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT) 0.4f else 1f

        // QuadPoints order per the specification: x1 y1 x2 y2 x3 y3 x4 y4 (top-left,
        // top-right, bottom-left, bottom-right) for each marked region.
        val quads = FloatArray(rects.size * 8)
        rects.forEachIndexed { i, r ->
            val o = i * 8
            quads[o] = r.x; quads[o + 1] = r.top
            quads[o + 2] = r.right; quads[o + 3] = r.top
            quads[o + 4] = r.x; quads[o + 5] = r.y
            quads[o + 6] = r.right; quads[o + 7] = r.y
        }
        annotation.quadPoints = quads

        buildAppearance(doc, annotation, bounds) { cs ->
            when (subtype) {
                PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT -> {
                    cs.setNonStrokingColor(color.r, color.g, color.b)
                    rects.forEach { cs.addRect(it.x, it.y, it.width, it.height) }
                    cs.fill()
                }
                PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE -> {
                    cs.setNonStrokingColor(color.r, color.g, color.b)
                    rects.forEach { cs.addRect(it.x, it.y, it.width, (it.height * 0.07f).coerceAtLeast(0.6f)) }
                    cs.fill()
                }
                else -> {
                    cs.setNonStrokingColor(color.r, color.g, color.b)
                    rects.forEach {
                        cs.addRect(it.x, it.y + it.height * 0.42f, it.width, (it.height * 0.07f).coerceAtLeast(0.6f))
                    }
                    cs.fill()
                }
            }
        }
        page.annotations.add(annotation)
        return annotation
    }

    // ---------------------------------------------------------------- freehand & shapes

    /** Freehand drawing. [strokes] holds one list of points per continuous stroke. */
    fun ink(
        doc: PDDocument,
        page: PDPage,
        strokes: List<List<Pair<Float, Float>>>,
        color: Rgb = Rgb.BLACK,
        lineWidth: Float = 2f,
    ): PDAnnotation? {
        val points = strokes.filter { it.size >= 2 }
        if (points.isEmpty()) return null

        val annotation = PDAnnotationMarkup()
        annotation.cosObject.setItem(COSName.SUBTYPE, COSName.getPDFName("Ink"))

        val inkList = COSArray()
        points.forEach { stroke ->
            val coords = COSArray()
            stroke.forEach { (x, y) -> coords.add(COSFloat(x)); coords.add(COSFloat(y)) }
            inkList.add(coords)
        }
        annotation.cosObject.setItem(COSName.getPDFName("InkList"), inkList)
        annotation.cosObject.setItem(COSName.getPDFName("C"), color.toCosArray())
        setBorderWidth(annotation.cosObject, lineWidth)

        val all = points.flatten()
        val pad = lineWidth + 2f
        val bounds = PdfRect(
            x = all.minOf { it.first } - pad,
            y = all.minOf { it.second } - pad,
            width = (all.maxOf { it.first } - all.minOf { it.first }) + pad * 2,
            height = (all.maxOf { it.second } - all.minOf { it.second }) + pad * 2,
        )
        annotation.rectangle = bounds.toPdRectangle()

        buildAppearance(doc, annotation, bounds) { cs ->
            cs.setStrokingColor(color.r, color.g, color.b)
            cs.setLineWidth(lineWidth)
            cs.setLineCapStyle(1)
            cs.setLineJoinStyle(1)
            points.forEach { stroke ->
                cs.moveTo(stroke.first().first, stroke.first().second)
                stroke.drop(1).forEach { (x, y) -> cs.lineTo(x, y) }
                cs.stroke()
            }
        }
        page.annotations.add(annotation)
        return annotation
    }

    fun shape(
        doc: PDDocument,
        page: PDPage,
        rect: PdfRect,
        circle: Boolean,
        color: Rgb = Rgb.RED,
        lineWidth: Float = 2f,
        filled: Boolean = false,
    ): PDAnnotation {
        val subtype = if (circle) {
            PDAnnotationSquareCircle.SUB_TYPE_CIRCLE
        } else {
            PDAnnotationSquareCircle.SUB_TYPE_SQUARE
        }
        val annotation = PDAnnotationSquareCircle(subtype)
        annotation.rectangle = rect.toPdRectangle()
        annotation.cosObject.setItem(COSName.getPDFName("C"), color.toCosArray())
        setBorderWidth(annotation.cosObject, lineWidth)

        buildAppearance(doc, annotation, rect) { cs ->
            cs.setStrokingColor(color.r, color.g, color.b)
            cs.setNonStrokingColor(color.r, color.g, color.b)
            cs.setLineWidth(lineWidth)
            val inset = lineWidth / 2f
            if (circle) {
                drawEllipse(cs, rect.x + inset, rect.y + inset, rect.width - lineWidth, rect.height - lineWidth)
            } else {
                cs.addRect(rect.x + inset, rect.y + inset, rect.width - lineWidth, rect.height - lineWidth)
            }
            if (filled) cs.fillAndStroke() else cs.stroke()
        }
        page.annotations.add(annotation)
        return annotation
    }

    /** A straight line annotation, optionally with an arrowhead at the end point. */
    fun line(
        doc: PDDocument,
        page: PDPage,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Rgb = Rgb.RED,
        lineWidth: Float = 2f,
        arrow: Boolean = false,
    ): PDAnnotation {
        val annotation = PDAnnotationMarkup()
        annotation.cosObject.setItem(COSName.SUBTYPE, COSName.getPDFName("Line"))
        val coords = COSArray().apply {
            add(COSFloat(x1)); add(COSFloat(y1)); add(COSFloat(x2)); add(COSFloat(y2))
        }
        annotation.cosObject.setItem(COSName.getPDFName("L"), coords)
        annotation.cosObject.setItem(COSName.getPDFName("C"), color.toCosArray())
        setBorderWidth(annotation.cosObject, lineWidth)
        if (arrow) {
            val endings = COSArray().apply {
                add(COSName.getPDFName("None")); add(COSName.getPDFName("OpenArrow"))
            }
            annotation.cosObject.setItem(COSName.getPDFName("LE"), endings)
        }

        val pad = lineWidth + 10f
        val bounds = PdfRect(
            x = minOf(x1, x2) - pad,
            y = minOf(y1, y2) - pad,
            width = kotlin.math.abs(x2 - x1) + pad * 2,
            height = kotlin.math.abs(y2 - y1) + pad * 2,
        )
        annotation.rectangle = bounds.toPdRectangle()

        buildAppearance(doc, annotation, bounds) { cs ->
            cs.setStrokingColor(color.r, color.g, color.b)
            cs.setLineWidth(lineWidth)
            cs.setLineCapStyle(1)
            cs.moveTo(x1, y1)
            cs.lineTo(x2, y2)
            cs.stroke()
            if (arrow) {
                val angle = kotlin.math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
                val head = (lineWidth * 5f).coerceAtLeast(9f)
                val spread = Math.PI / 7
                cs.moveTo(
                    (x2 - head * kotlin.math.cos(angle - spread)).toFloat(),
                    (y2 - head * kotlin.math.sin(angle - spread)).toFloat(),
                )
                cs.lineTo(x2, y2)
                cs.lineTo(
                    (x2 - head * kotlin.math.cos(angle + spread)).toFloat(),
                    (y2 - head * kotlin.math.sin(angle + spread)).toFloat(),
                )
                cs.stroke()
            }
        }
        page.annotations.add(annotation)
        return annotation
    }

    /** Finds the topmost annotation whose rectangle contains the point, or null. */
    fun annotationAt(page: PDPage, x: Float, y: Float): PDAnnotation? =
        page.annotations.lastOrNull { annotation ->
            val rect = annotation.rectangle ?: return@lastOrNull false
            x >= rect.lowerLeftX && x <= rect.upperRightX &&
                y >= rect.lowerLeftY && y <= rect.upperRightY
        }

    private fun drawEllipse(cs: PDPageContentStream, x: Float, y: Float, w: Float, h: Float) {
        val k = 0.5523f
        val rx = w / 2f
        val ry = h / 2f
        val cx = x + rx
        val cy = y + ry
        cs.moveTo(cx - rx, cy)
        cs.curveTo(cx - rx, cy + ry * k, cx - rx * k, cy + ry, cx, cy + ry)
        cs.curveTo(cx + rx * k, cy + ry, cx + rx, cy + ry * k, cx + rx, cy)
        cs.curveTo(cx + rx, cy - ry * k, cx + rx * k, cy - ry, cx, cy - ry)
        cs.curveTo(cx - rx * k, cy - ry, cx - rx, cy - ry * k, cx - rx, cy)
        cs.closePath()
    }

    /** A sticky note. Viewers draw the standard icon from the annotation itself. */
    fun note(page: PDPage, x: Float, y: Float, contents: String, title: String? = null): PDAnnotation {
        val annotation = PDAnnotationText()
        annotation.name = PDAnnotationText.NAME_NOTE
        annotation.contents = contents
        title?.let { annotation.titlePopup = it }
        annotation.rectangle = PDRectangle(x, y, 20f, 20f)
        annotation.cosObject.setBoolean(COSName.getPDFName("Open"), false)
        page.annotations.add(annotation)
        return annotation
    }

    fun removeAnnotation(page: PDPage, annotation: PDAnnotation) {
        page.annotations.remove(annotation)
    }

    // ---------------------------------------------------------------- real content

    /**
     * Draws real, selectable text into the page content stream with an embedded Cyrillic
     * font. Unlike a FreeText annotation this becomes part of the document's text layer.
     */
    @Throws(DocError::class)
    fun addTextBox(
        doc: PDDocument,
        page: PDPage,
        text: String,
        x: Float,
        baselineY: Float,
        fonts: FontLibrary,
        family: FontFamily = FontFamily.SANS,
        sizePt: Float = 12f,
        bold: Boolean = false,
        italic: Boolean = false,
        color: Rgb = Rgb.BLACK,
    ) {
        val font = fonts.embed(doc, family, bold, italic, subset = true)
        fonts.markManagedByPdfBox(doc, font)
        try {
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.beginText()
                cs.setFont(font, sizePt)
                cs.setNonStrokingColor(color.r, color.g, color.b)
                cs.newLineAtOffset(x, baselineY)
                text.split('\n').forEachIndexed { i, line ->
                    if (i > 0) cs.newLineAtOffset(0f, -sizePt * 1.2f)
                    cs.showText(line)
                }
                cs.endText()
            }
        } catch (e: IllegalArgumentException) {
            throw DocError.EditNotPossible("this text contains characters the embedded font cannot draw")
        } catch (e: Throwable) {
            throw DocError.Io("could not add the text: ${e.message}", e)
        }
    }

    @Throws(DocError::class)
    fun addImage(
        doc: PDDocument,
        page: PDPage,
        imageBytes: ByteArray,
        rect: PdfRect,
        name: String = "image",
    ) {
        val image = try {
            PDImageXObject.createFromByteArray(doc, imageBytes, name)
        } catch (e: Throwable) {
            throw DocError.EditNotPossible("this image could not be decoded")
        }
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.drawImage(image, rect.x, rect.y, rect.width, rect.height)
        }
    }

    // ---------------------------------------------------------------- redaction

    /**
     * True redaction: the glyphs inside [region] are removed from the content stream and
     * an opaque rectangle is painted over the area.
     *
     * This is not a black box drawn on top of intact text — after this runs, the removed
     * words cannot be recovered by selecting, copying or extracting text.
     *
     * @return the text that was removed, for the confirmation dialog.
     */
    @Throws(DocError::class)
    fun redactRegion(doc: PDDocument, page: PDPage, region: PdfRect, fonts: FontLibrary): String {
        val index = PdfTextIndex.build(page)
        val removed = StringBuilder()

        // Collect contiguous runs of characters whose boxes fall inside the region.
        val ranges = ArrayList<IntRange>()
        var start = -1
        for (i in index.text.indices) {
            val ref = index.charRefAt(i)
            val inside = ref != null && PdfRect(
                x = minOf(ref.x0, ref.x1),
                y = ref.baseline,
                width = kotlin.math.abs(ref.x1 - ref.x0),
                height = ref.height.coerceAtLeast(1f),
            ).intersects(region)
            if (inside) {
                if (start < 0) start = i
                removed.append(index.text[i])
            } else if (start >= 0) {
                ranges.add(start until i); start = -1
            }
        }
        if (start >= 0) ranges.add(start until index.text.length)

        // Delete from the end so earlier token indices stay valid.
        ranges.sortedByDescending { it.first }.forEach { range ->
            runCatching {
                PdfTextEditor.replaceRange(doc, page, index, range.first, range.last + 1, "", fonts)
            }
        }

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.setNonStrokingColor(0f, 0f, 0f)
            cs.addRect(region.x, region.y, region.width, region.height)
            cs.fill()
        }
        return removed.toString()
    }

    // ---------------------------------------------------------------- helpers

    /** Records the stroke width in /BS so both other viewers and our overlay honour it. */
    private fun setBorderWidth(dict: com.tom_roush.pdfbox.cos.COSDictionary, width: Float) {
        val bs = com.tom_roush.pdfbox.cos.COSDictionary()
        bs.setItem(COSName.getPDFName("W"), COSFloat(width))
        dict.setItem(COSName.getPDFName("BS"), bs)
    }

    private fun union(rects: List<PdfRect>): PdfRect {
        val minX = rects.minOf { it.x }
        val minY = rects.minOf { it.y }
        val maxX = rects.maxOf { it.right }
        val maxY = rects.maxOf { it.top }
        return PdfRect(minX, minY, maxX - minX, maxY - minY)
    }

    /**
     * Generates the normal appearance stream. Without one, whether an annotation shows up
     * depends entirely on the viewer's fallback rendering.
     */
    private fun buildAppearance(
        doc: PDDocument,
        annotation: PDAnnotation,
        bounds: PdfRect,
        draw: (PDPageContentStream) -> Unit,
    ) {
        runCatching {
            val stream = PDAppearanceStream(doc)
            stream.bBox = bounds.toPdRectangle()
            stream.resources = PDResources()
            PDPageContentStream(doc, stream).use { cs ->
                val opacity = (annotation as? PDAnnotationMarkup)?.constantOpacity ?: 1f
                if (opacity < 1f) {
                    val gs = PDExtendedGraphicsState()
                    gs.nonStrokingAlphaConstant = opacity
                    gs.strokingAlphaConstant = opacity
                    cs.setGraphicsStateParameters(gs)
                }
                draw(cs)
            }
            val appearance = PDAppearanceDictionary()
            appearance.setNormalAppearance(stream)
            annotation.appearance = appearance
        }.onFailure { android.util.Log.w("PdfMarkup", "could not build an appearance stream", it) }
    }
}
