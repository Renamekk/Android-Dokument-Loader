package com.renamekk.convertor.editor

import android.graphics.Bitmap
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.ocr.OcrEngine
import com.renamekk.convertor.pdf.FontFamily
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.renamekk.convertor.pdf.PdfTextIndex
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * PDF ⇄ [EditorDoc].
 *
 * Import is a genuine conversion, not a viewer: the page's glyphs are read out of the
 * content stream, clustered into lines and then into logical paragraphs, and each
 * paragraph becomes one editable block sitting exactly where it was on the page. A page
 * with no text layer is recognised first, and the recognised word boxes go through the
 * very same grouping, so a scan ends up with the same kind of paragraphs.
 *
 * Export lays the blocks out with the shared [DocLayout] engine and draws them with
 * embedded Cyrillic fonts, so the result is real, searchable text.
 */
object PdfBridge {

    /** Below this many characters a page is treated as an image that needs recognising. */
    private const val SCANNED_PAGE_CHAR_THRESHOLD = 12
    private const val OCR_DPI = 200f

    data class Imported(val doc: EditorDoc, val warnings: List<DocWarning>)

    // ------------------------------------------------------------------ import

    @Throws(DocError::class)
    fun toEditor(
        pdf: PDDocument,
        ocr: OcrEngine? = null,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Imported {
        val warnings = LinkedHashSet<DocWarning>()
        val blocks = ArrayList<EdBlock>()
        val images = LinkedHashMap<String, ByteArray>()
        val pageSetups = ArrayList<EdPageSetup>()
        val renderer by lazy { PDFRenderer(pdf) }
        var recognised = 0

        for (index in 0 until pdf.numberOfPages) {
            if (isCancelled()) throw DocError.Cancelled()
            val page = pdf.getPage(index)
            val transform = PageTransform.of(page)
            pageSetups += EdPageSetup(
                widthPt = transform.displayWidth,
                heightPt = transform.displayHeight,
                marginLeftPt = 0f, marginTopPt = 0f, marginRightPt = 0f, marginBottomPt = 0f,
            )

            val words = runCatching { textWords(page, transform) }.getOrElse {
                warnings += DocWarning(
                    DocWarning.Code.LAYOUT_APPROXIMATE,
                    "page ${index + 1}: the content stream could not be read fully",
                )
                emptyList()
            }

            val pageWords = if (words.sumOf { it.text.length } >= SCANNED_PAGE_CHAR_THRESHOLD) {
                words
            } else if (ocr != null) {
                recognised++
                warnings += DocWarning(DocWarning.Code.SCANNED_PDF, "page ${index + 1} has no text layer")
                recogniseWords(renderer, index, transform, ocr)
            } else {
                warnings += DocWarning(DocWarning.Code.TEXT_NOT_EDITABLE, "page ${index + 1}")
                emptyList()
            }

            blocks += BlockGrouper.group(BlockGrouper.buildLines(pageWords), index)

            // Placed raster images (logos, photographs, whole-page scans) keep their spot.
            runCatching { placedImages(page, transform, index, images) }
                .onSuccess { blocks += it }
                .onFailure {
                    warnings += DocWarning(DocWarning.Code.IMAGE_DROPPED, "page ${index + 1}")
                }

            onProgress((index + 1f) / pdf.numberOfPages)
        }

        if (recognised > 0) {
            warnings += DocWarning(
                DocWarning.Code.OCR_APPROXIMATE,
                "text on $recognised page(s) was recognised from images and may contain errors",
            )
        }
        warnings += DocWarning(
            DocWarning.Code.LAYOUT_APPROXIMATE,
            "the editable copy keeps text, paragraphs and pictures in place; vector drawings, " +
                "background shading and form fields from the original are not carried over",
        )

        val first = pageSetups.firstOrNull() ?: EdPageSetup()
        return Imported(
            doc = EditorDoc(
                page = first,
                pageSizes = pageSetups,
                blocks = blocks.ifEmpty { listOf(EdBlock.Text(spans = listOf(EdSpan("")))) },
                images = images,
                fidelity = EdFidelity.REBUILT,
                layout = EdLayoutMode.FIXED,
            ),
            warnings = warnings.toList(),
        )
    }

    /** Reads the page's glyphs and merges them into words. */
    private fun textWords(page: PDPage, transform: PageTransform): List<RawWord> {
        val index = PdfTextIndex.build(page)
        if (index.chars.isEmpty()) return emptyList()

        val out = ArrayList<RawWord>()
        var buffer = StringBuilder()
        var start: com.renamekk.convertor.pdf.PdfCharRef? = null
        var previous: com.renamekk.convertor.pdf.PdfCharRef? = null

        fun flush() {
            val from = start ?: return
            val to = previous ?: return
            val text = buffer.toString()
            if (text.isNotBlank()) out += toWord(text, from, to, index, transform)
            buffer = StringBuilder()
            start = null
        }

        for (ref in index.chars) {
            val previousRef = previous
            val glyph = ref.unicode
            val isSpace = glyph.isBlank()
            if (previousRef != null && !isSpace) {
                val sameLine = abs(ref.baseline - previousRef.baseline) < max(ref.height, 1f) * 0.35f
                val gap = ref.x0 - previousRef.x1
                if (!sameLine || gap > max(ref.height, 1f) * 0.22f) flush()
            }
            if (isSpace) {
                flush()
            } else {
                if (start == null) start = ref
                buffer.append(glyph)
            }
            previous = ref
        }
        flush()
        return out
    }

    private fun toWord(
        text: String,
        from: com.renamekk.convertor.pdf.PdfCharRef,
        to: com.renamekk.convertor.pdf.PdfCharRef,
        index: PdfTextIndex,
        transform: PageTransform,
    ): RawWord {
        val size = max(from.height, 1f)
        val fontName = index.showOps.getOrNull(from.showOpIndex)?.font?.name.orEmpty()
        // Glyph box in PDF user space, then mapped into editor (top-left) coordinates.
        val topLeft = transform.map(from.x0, from.baseline + size * 0.80f)
        val bottomRight = transform.map(to.x1, from.baseline - size * 0.22f)
        return RawWord(
            text = text,
            x0 = minOf(topLeft.first, bottomRight.first),
            x1 = maxOf(topLeft.first, bottomRight.first),
            top = minOf(topLeft.second, bottomRight.second),
            bottom = maxOf(topLeft.second, bottomRight.second),
            sizePt = size,
            bold = fontName.contains("bold", ignoreCase = true) ||
                fontName.contains("black", ignoreCase = true),
            italic = fontName.contains("italic", ignoreCase = true) ||
                fontName.contains("oblique", ignoreCase = true),
            family = familyOf(fontName),
        )
    }

    private fun familyOf(fontName: String): EdFont {
        val n = fontName.lowercase()
        return when {
            listOf("mono", "courier", "consol").any { n.contains(it) } -> EdFont.MONO
            listOf("times", "serif", "georgia", "garamond", "roman", "minion", "cambria")
                .any { n.contains(it) } -> EdFont.SERIF
            else -> EdFont.SANS
        }
    }

    /** Renders and recognises a page that carries no text layer. */
    private fun recogniseWords(
        renderer: PDFRenderer,
        pageIndex: Int,
        transform: PageTransform,
        ocr: OcrEngine,
    ): List<RawWord> {
        val bitmap = renderPage(renderer, pageIndex) ?: return emptyList()
        return try {
            val result = ocr.recognizeWithBoxes(bitmap)
            val scaleX = transform.displayWidth / bitmap.width
            val scaleY = transform.displayHeight / bitmap.height
            result.words.map { word ->
                val top = word.top * scaleY
                val bottom = word.bottom * scaleY
                RawWord(
                    text = word.text,
                    x0 = word.left * scaleX,
                    x1 = word.right * scaleX,
                    top = top,
                    bottom = bottom,
                    // Tesseract boxes are tight around the ink; a body glyph is roughly
                    // 0.72 of the em, so scaling up gets close to the real point size.
                    sizePt = ((bottom - top) / 0.72f).coerceIn(5f, 96f),
                )
            }
        } catch (e: Throwable) {
            emptyList()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun renderPage(renderer: PDFRenderer, pageIndex: Int): Bitmap? = try {
        renderer.renderImageWithDPI(pageIndex, OCR_DPI, ImageType.RGB)
    } catch (e: OutOfMemoryError) {
        runCatching { renderer.renderImageWithDPI(pageIndex, OCR_DPI / 2f, ImageType.RGB) }.getOrNull()
    } catch (e: Throwable) {
        null
    }

    /** Walks the content stream for placed image XObjects and their transforms. */
    private fun placedImages(
        page: PDPage,
        transform: PageTransform,
        pageIndex: Int,
        into: MutableMap<String, ByteArray>,
    ): List<EdBlock.Picture> {
        val resources = page.resources ?: return emptyList()
        val parser = PDFStreamParser(page)
        parser.parse()
        val tokens = parser.tokens

        val out = ArrayList<EdBlock.Picture>()
        val stack = ArrayDeque<FloatArray>()
        // [a, b, c, d, e, f]
        var ctm = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        val operands = ArrayList<COSBase>()

        for (token in tokens) {
            when (token) {
                is COSBase -> operands.add(token)
                is Operator -> {
                    when (token.name) {
                        "q" -> stack.addLast(ctm.copyOf())
                        "Q" -> stack.removeLastOrNull()?.let { ctm = it }
                        "cm" -> if (operands.size >= 6) {
                            val m = FloatArray(6) { (operands[it] as? COSNumber)?.floatValue() ?: 0f }
                            ctm = multiply(m, ctm)
                        }
                        "Do" -> {
                            val name = operands.lastOrNull() as? COSName
                            val xobject = name?.let { runCatching { resources.getXObject(it) }.getOrNull() }
                            if (xobject is PDImageXObject) {
                                placeImage(xobject, ctm, transform, pageIndex, into)?.let { out += it }
                            }
                        }
                    }
                    operands.clear()
                }
            }
        }
        return out
    }

    private fun placeImage(
        xobject: PDImageXObject,
        ctm: FloatArray,
        transform: PageTransform,
        pageIndex: Int,
        into: MutableMap<String, ByteArray>,
    ): EdBlock.Picture? {
        // The unit square maps onto the drawn rectangle; skewed placements are rare and
        // are approximated by their bounding box.
        val corners = listOf(
            applyMatrix(ctm, 0f, 0f), applyMatrix(ctm, 1f, 0f),
            applyMatrix(ctm, 1f, 1f), applyMatrix(ctm, 0f, 1f),
        ).map { transform.map(it.first, it.second) }
        val x0 = corners.minOf { it.first }
        val x1 = corners.maxOf { it.first }
        val y0 = corners.minOf { it.second }
        val y1 = corners.maxOf { it.second }
        if (x1 - x0 < 2f || y1 - y0 < 2f) return null

        val bytes = encodeImage(xobject) ?: return null
        val id = "pdfimg-${into.size}.png"
        into[id] = bytes
        return EdBlock.Picture(
            imageId = id,
            widthPt = x1 - x0,
            heightPt = y1 - y0,
            origin = EdOrigin(pageIndex, x0, y0, x1 - x0, y1 - y0),
        )
    }

    private fun encodeImage(xobject: PDImageXObject): ByteArray? = runCatching {
        val bitmap = xobject.image ?: return null
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }.getOrNull()

    private fun multiply(m: FloatArray, n: FloatArray) = floatArrayOf(
        m[0] * n[0] + m[1] * n[2],
        m[0] * n[1] + m[1] * n[3],
        m[2] * n[0] + m[3] * n[2],
        m[2] * n[1] + m[3] * n[3],
        m[4] * n[0] + m[5] * n[2] + n[4],
        m[4] * n[1] + m[5] * n[3] + n[5],
    )

    private fun applyMatrix(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        (m[0] * x + m[2] * y + m[4]) to (m[1] * x + m[3] * y + m[5])

    /**
     * Maps PDF user space (origin bottom-left, y up, page possibly rotated) onto editor
     * space (origin top-left, y down, page as the reader sees it).
     */
    class PageTransform(
        private val rotation: Int,
        private val originX: Float,
        private val originY: Float,
        private val boxWidth: Float,
        private val boxHeight: Float,
    ) {
        val displayWidth: Float = if (rotation == 90 || rotation == 270) boxHeight else boxWidth
        val displayHeight: Float = if (rotation == 90 || rotation == 270) boxWidth else boxHeight

        fun map(userX: Float, userY: Float): Pair<Float, Float> {
            val x = userX - originX
            val y = userY - originY
            return when (rotation) {
                90 -> y to x
                180 -> (boxWidth - x) to y
                270 -> (boxHeight - y) to (boxWidth - x)
                else -> x to (boxHeight - y)
            }
        }

        companion object {
            fun of(page: PDPage): PageTransform {
                val box = page.cropBox ?: page.mediaBox ?: PDRectangle.A4
                val rotation = ((page.rotation % 360) + 360) % 360
                return PageTransform(
                    rotation = rotation,
                    originX = box.lowerLeftX,
                    originY = box.lowerLeftY,
                    boxWidth = box.width,
                    boxHeight = box.height,
                )
            }
        }
    }

    // ------------------------------------------------------------------ export

    /**
     * Writes the model out as a PDF using the shared layout engine.
     *
     * The pages produced here are exactly the pages the editor drew on screen — same
     * engine, same font metrics — so the file matches what the user was looking at.
     */
    @Throws(DocError::class)
    fun writePdf(
        doc: EditorDoc,
        metrics: DocMetrics,
        fonts: FontLibrary,
        target: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): List<DocWarning> {
        val warnings = LinkedHashSet<DocWarning>()
        val laid = DocLayout.layout(doc, metrics)
        val pdf = PDDocument()
        try {
            val imageCache = HashMap<String, PDImageXObject>()
            laid.pages.forEachIndexed { i, laidPage ->
                if (isCancelled()) throw DocError.Cancelled()
                val page = PDPage(PDRectangle(laidPage.widthPt, laidPage.heightPt))
                pdf.addPage(page)
                PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true)
                    .use { cs ->
                        laidPage.images.forEach { image ->
                            val bytes = doc.images[image.imageId] ?: return@forEach
                            val xobject = imageCache.getOrPut(image.imageId) {
                                PDImageXObject.createFromByteArray(pdf, bytes, image.imageId)
                            }
                            runCatching {
                                cs.drawImage(
                                    xobject,
                                    image.x,
                                    laidPage.heightPt - image.y - image.height,
                                    image.width,
                                    image.height,
                                )
                            }.onFailure {
                                warnings += DocWarning(DocWarning.Code.IMAGE_DROPPED, image.imageId)
                            }
                        }

                        laidPage.rules.forEach { rule ->
                            runCatching {
                                cs.setNonStrokingColor(
                                    ((rule.colorArgb shr 16) and 0xFF) / 255f,
                                    ((rule.colorArgb shr 8) and 0xFF) / 255f,
                                    (rule.colorArgb and 0xFF) / 255f,
                                )
                                cs.addRect(
                                    rule.x, laidPage.heightPt - rule.y - rule.height,
                                    rule.width, rule.height,
                                )
                                cs.fill()
                            }
                        }

                        laidPage.lines.forEach { line ->
                            line.marker?.let { marker ->
                                val span = line.markerSpan ?: line.runs.firstOrNull()?.span
                                if (span != null) {
                                    drawText(
                                        pdf, cs, fonts, marker, line.markerX,
                                        laidPage.heightPt - line.baselineY, span, warnings,
                                    )
                                }
                            }
                            line.runs.forEach { run ->
                                val baseline = laidPage.heightPt - line.baselineY
                                drawText(pdf, cs, fonts, run.text, run.x, baseline, run.span, warnings)
                                if (run.span.underline) {
                                    fillRect(
                                        cs, run.x, baseline - run.span.sizePt * 0.13f,
                                        metrics.width(run.text, run.span),
                                        run.span.sizePt * 0.05f, run.span.colorArgb,
                                    )
                                }
                                if (run.span.strike) {
                                    fillRect(
                                        cs, run.x, baseline + run.span.sizePt * 0.28f,
                                        metrics.width(run.text, run.span),
                                        run.span.sizePt * 0.05f, run.span.colorArgb,
                                    )
                                }
                            }
                        }
                    }
                onProgress((i + 1f) / laid.pages.size.coerceAtLeast(1))
            }
            if (pdf.numberOfPages == 0) pdf.addPage(PDPage(PDRectangle.A4))
            PdfIo.save(pdf, fonts, target)
            return warnings.toList()
        } finally {
            fonts.release(pdf)
            runCatching { pdf.close() }
        }
    }

    private fun drawText(
        pdf: PDDocument,
        cs: PDPageContentStream,
        fonts: FontLibrary,
        text: String,
        x: Float,
        baselineY: Float,
        span: EdSpan,
        warnings: MutableSet<DocWarning>,
    ) {
        if (text.isBlank()) return
        val font = fonts.embed(pdf, familyFor(span.family), span.bold, span.italic, subset = true)
        fonts.markManagedByPdfBox(pdf, font)
        val safe = sanitize(text, font, warnings)
        if (safe.isEmpty()) return
        runCatching {
            cs.beginText()
            cs.setFont(font, span.sizePt)
            cs.setNonStrokingColor(
                ((span.colorArgb shr 16) and 0xFF) / 255f,
                ((span.colorArgb shr 8) and 0xFF) / 255f,
                (span.colorArgb and 0xFF) / 255f,
            )
            cs.newLineAtOffset(x, baselineY)
            cs.showText(safe)
            cs.endText()
        }.onFailure {
            runCatching { cs.endText() }
            warnings += DocWarning(
                DocWarning.Code.LAYOUT_APPROXIMATE, "a text fragment could not be drawn",
            )
        }
    }

    private fun fillRect(
        cs: PDPageContentStream,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        colorArgb: Int,
    ) {
        runCatching {
            cs.setNonStrokingColor(
                ((colorArgb shr 16) and 0xFF) / 255f,
                ((colorArgb shr 8) and 0xFF) / 255f,
                (colorArgb and 0xFF) / 255f,
            )
            cs.addRect(x, y, width, height.coerceAtLeast(0.4f))
            cs.fill()
        }
    }

    /** Replaces characters the embedded face cannot draw so one glyph cannot fail a page. */
    private fun sanitize(text: String, font: PDType0Font, warnings: MutableSet<DocWarning>): String {
        val sb = StringBuilder(text.length)
        var replaced = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            val chunk = text.substring(i, i + count)
            if (runCatching { font.encode(chunk) }.isSuccess) {
                sb.append(chunk)
            } else {
                sb.append(' ')
                replaced = true
            }
            i += count
        }
        if (replaced) {
            warnings += DocWarning(
                DocWarning.Code.FONT_SUBSTITUTED,
                "some characters are not present in the embedded fonts",
            )
        }
        return sb.toString()
    }

    private fun familyFor(family: EdFont): FontFamily = when (family) {
        EdFont.SANS -> FontFamily.SANS
        EdFont.SERIF -> FontFamily.SERIF
        EdFont.MONO -> FontFamily.MONO
    }
}
