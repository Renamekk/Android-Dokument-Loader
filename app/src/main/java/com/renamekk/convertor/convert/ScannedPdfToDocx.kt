package com.renamekk.convertor.convert

import android.graphics.Bitmap
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.SectionInfo
import com.renamekk.convertor.ocr.OcrEngine
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.File

/**
 * Converts a scanned PDF into an editable Word document by recognising the page images.
 *
 * Recognition runs entirely on device. The result is genuinely editable text, but it is a
 * best-effort reading of an image: the caller must show the
 * [DocWarning.Code.OCR_APPROXIMATE] warning rather than presenting the output as exact.
 */
class ScannedPdfToDocx(private val ocr: OcrEngine) {

    @Throws(DocError::class)
    fun convert(
        pdf: PDDocument,
        target: File,
        language: OcrEngine.Language = OcrEngine.Language.RUSSIAN_AND_ENGLISH,
        pageRange: IntRange? = null,
        dpi: Float = RENDER_DPI,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        val pages = (pageRange ?: 1..pdf.numberOfPages).filter { it in 1..pdf.numberOfPages }
        if (pages.isEmpty()) throw DocError.EditNotPossible("the selected page range is empty")

        val renderer = PDFRenderer(pdf)
        val texts = ocr.recognizePages(pages.size, language, onProgress) { i ->
            if (isCancelled()) throw DocError.Cancelled()
            renderPage(renderer, pages[i] - 1, dpi)
        }

        val docx = DocxFile.open(DocxFactory.createBlank("Распознанный документ"))
        val first = pdf.getPage(pages.first() - 1)
        docx.setPageSetup(
            SectionInfo(
                pageWidthTwips = (first.mediaBox.width * 20).toInt(),
                pageHeightTwips = (first.mediaBox.height * 20).toInt(),
            ),
        )

        var recognisedChars = 0
        texts.forEachIndexed { index, raw ->
            val paragraphs = raw.split(Regex("\\n\\s*\\n"))
                .map { it.replace(Regex("\\s*\\n\\s*"), " ").trim() }
                .filter { it.isNotEmpty() }
            recognisedChars += paragraphs.sumOf { it.length }
            paragraphs.forEach { docx.newParagraph(it) }
            if (index < texts.size - 1) {
                val marker = docx.newParagraph("")
                docx.setPageBreakBefore(marker, true)
            }
        }

        if (recognisedChars == 0) {
            throw DocError.EditNotPossible(
                "no text could be recognised on these pages — the scan may be too faint or rotated",
            )
        }

        docx.save(target)
        DocxFile.verify(target)

        return ConversionResult(
            pages = pages.size,
            warnings = listOf(
                DocWarning(
                    DocWarning.Code.OCR_APPROXIMATE,
                    "the text was recognised from images and may contain recognition errors; please check it against the original",
                ),
            ),
        )
    }

    private fun renderPage(renderer: PDFRenderer, pageIndex: Int, dpi: Float): Bitmap? = try {
        renderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB)
    } catch (e: OutOfMemoryError) {
        // Retry once at a lower resolution rather than failing the whole document.
        runCatching { renderer.renderImageWithDPI(pageIndex, dpi / 2f, ImageType.RGB) }.getOrNull()
    } catch (e: Throwable) {
        null
    }

    private companion object {
        /** Enough for reliable recognition without a ~35 MB bitmap per page. */
        const val RENDER_DPI = 200f
    }
}
