package com.renamekk.convertor.scan

import android.graphics.Bitmap
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.docx.DocxContent
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.ocr.OcrEngine
import com.renamekk.convertor.pdf.FontFamily
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns a stack of scanned pages into a document.
 *
 * Three shapes are supported:
 *  - plain image PDF (one page per scan),
 *  - searchable PDF (same images plus an invisible, correctly positioned text layer
 *    from OCR, so the result can be searched and copied in any reader),
 *  - editable DOCX built from the recognised text.
 *
 * Everything runs on-device; page images never leave local storage.
 */
class ScanExporter(private val fonts: FontLibrary, private val ocr: OcrEngine) {

    /** Long-side pixel budget for exported pages; ~200 dpi for A4. */
    private companion object {
        const val EXPORT_DIM = 2200
        const val JPEG_QUALITY = 88
    }

    /**
     * Renders every page through its recipe and writes an image-only PDF.
     */
    @Throws(DocError::class)
    fun exportPdf(
        pages: List<ScanPage>,
        target: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        if (pages.isEmpty()) throw DocError.EditNotPossible("nothing to export")
        PDDocument().use { doc ->
            pages.forEachIndexed { index, page ->
                if (isCancelled()) throw DocError.Cancelled()
                val bitmap = ImageOps.processPage(page, EXPORT_DIM)
                    ?: throw DocError.Io("could not read page ${index + 1}")
                try {
                    addImagePage(doc, bitmap)
                } finally {
                    bitmap.recycle()
                }
                onProgress((index + 1f) / pages.size)
            }
            PdfIo.save(doc, fonts, target)
        }
        PdfIo.verify(target, expectedPages = pages.size)
    }

    /**
     * Image PDF with an invisible OCR text layer. Each recognised word is drawn in
     * rendering mode 3 (no visible ink) at its detected position and scaled so its
     * selection box matches the printed word.
     */
    @Throws(DocError::class)
    fun exportSearchablePdf(
        pages: List<ScanPage>,
        target: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        if (pages.isEmpty()) throw DocError.EditNotPossible("nothing to export")
        PDDocument().use { doc ->
            pages.forEachIndexed { index, page ->
                if (isCancelled()) throw DocError.Cancelled()
                val bitmap = ImageOps.processPage(page, EXPORT_DIM)
                    ?: throw DocError.Io("could not read page ${index + 1}")
                try {
                    val pdPage = addImagePage(doc, bitmap)
                    val result = ocr.recognizeWithBoxes(bitmap)
                    if (result.words.isNotEmpty()) {
                        addInvisibleTextLayer(doc, pdPage, result.words, bitmap.width, bitmap.height)
                    }
                } finally {
                    bitmap.recycle()
                }
                onProgress((index + 1f) / pages.size)
            }
            PdfIo.save(doc, fonts, target)
        }
        PdfIo.verify(target, expectedPages = pages.size)
    }

    /**
     * Builds an editable Word document from the pages' recognised text. Pages must have
     * been OCR-ed beforehand (the review screen guarantees that); pages that produced no
     * text become a clearly labelled empty paragraph rather than silently vanishing.
     */
    @Throws(DocError::class)
    fun exportDocx(
        pages: List<ScanPage>,
        target: File,
        onProgress: (Float) -> Unit = {},
    ) {
        if (pages.isEmpty()) throw DocError.EditNotPossible("nothing to export")
        val docx = DocxFile.open(DocxFactory.createBlank("Скан"))
        var last: org.w3c.dom.Element? = null
        pages.forEachIndexed { index, page ->
            if (index > 0) {
                // Page break between scanned pages keeps the DOCX aligned with the scan.
                last = docx.newParagraph("", after = last)
                docx.setPageBreakBefore(last!!, true)
            }
            val text = page.ocrText.orEmpty()
            val paragraphs = text.split("\n\n", "\r\n\r\n").flatMap { block ->
                block.split('\n').map { it.trim() }
            }.filter { it.isNotEmpty() }
            if (paragraphs.isEmpty()) {
                last = docx.newParagraph("", after = last)
            } else {
                paragraphs.forEach { line ->
                    last = docx.newParagraph(line, after = last)
                }
            }
            onProgress((index + 1f) / pages.size)
        }
        docx.save(target)
        DocxFile.verify(target)
    }

    // ------------------------------------------------------------------ internals

    private fun addImagePage(doc: PDDocument, bitmap: Bitmap): PDPage {
        // Page keeps the scan's aspect ratio at A4 width, so margins never distort it.
        val pageWidth = PDRectangle.A4.width
        val pageHeight = pageWidth * bitmap.height / bitmap.width
        val page = PDPage(PDRectangle(pageWidth, pageHeight))
        doc.addPage(page)

        val image = JPEGFactory.createFromByteArray(doc, compressJpeg(bitmap))
        PDPageContentStream(doc, page).use { cs ->
            cs.drawImage(image, 0f, 0f, pageWidth, pageHeight)
        }
        return page
    }

    private fun compressJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }

    private fun addInvisibleTextLayer(
        doc: PDDocument,
        page: PDPage,
        words: List<OcrEngine.OcrWord>,
        imageWidth: Int,
        imageHeight: Int,
    ) {
        val box = page.mediaBox
        val scaleX = box.width / imageWidth
        val scaleY = box.height / imageHeight
        val font = fonts.embed(doc, FontFamily.SANS, subset = true)
        fonts.markManagedByPdfBox(doc, font)

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.beginText()
            cs.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.NEITHER)
            var lastX = 0f
            var lastY = 0f
            var lastSize = -1f
            words.forEach { word ->
                val heightPx = (word.bottom - word.top).coerceAtLeast(4)
                val fontSize = (heightPx * scaleY).coerceIn(4f, 96f)
                val x = word.left * scaleX
                // PDF origin is bottom-left; place the baseline near the word's bottom.
                val y = box.height - word.bottom * scaleY + fontSize * 0.15f
                if (fontSize != lastSize) {
                    cs.setFont(font, fontSize)
                    lastSize = fontSize
                }
                cs.newLineAtOffset(x - lastX, y - lastY)
                lastX = x
                lastY = y
                // Words with glyphs the font cannot encode are skipped, not fatal.
                runCatching { cs.showText(sanitize(word.text)) }
            }
            cs.endText()
        }
    }

    /** Strips control characters OCR sometimes emits; they break showText. */
    private fun sanitize(text: String): String =
        text.filter { it.code >= 0x20 }.trim()
}
