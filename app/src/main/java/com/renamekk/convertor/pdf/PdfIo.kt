package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.OutputStream

/**
 * Single entry point for writing PDFs.
 *
 * Every save must run [FontLibrary.finalizeSubsets] first. PDFBox builds a font's
 * ToUnicode CMap as part of subsetting, and it only schedules subsetting for fonts used
 * through `PDPageContentStream`. Because this app edits content-stream tokens directly,
 * skipping this step silently produces a PDF whose edited text cannot be searched or
 * copied — so the step lives here rather than at each call site.
 */
object PdfIo {

    @Throws(DocError::class)
    fun save(doc: PDDocument, fonts: FontLibrary, target: File) {
        fonts.finalizeSubsets(doc)
        try {
            doc.save(target)
        } catch (e: Throwable) {
            throw DocError.Io("could not write the PDF: ${e.message}", e)
        }
    }

    @Throws(DocError::class)
    fun save(doc: PDDocument, fonts: FontLibrary, target: OutputStream) {
        fonts.finalizeSubsets(doc)
        try {
            doc.save(target)
        } catch (e: Throwable) {
            throw DocError.Io("could not write the PDF: ${e.message}", e)
        }
    }

    /**
     * Structural verification used before an edited document is allowed to replace the
     * user's original: re-open the produced file and walk every page.
     */
    @Throws(DocError::class)
    fun verify(file: File, expectedPages: Int? = null) {
        val doc = try {
            PDDocument.load(file)
        } catch (e: Throwable) {
            throw DocError.VerificationFailed("result is not a readable PDF: ${e.message}")
        }
        doc.use { d ->
            val pages = d.numberOfPages
            if (pages <= 0) throw DocError.VerificationFailed("result has no pages")
            if (expectedPages != null && pages != expectedPages) {
                throw DocError.VerificationFailed("expected $expectedPages pages, produced $pages")
            }
            for (i in 0 until pages) {
                val page = d.getPage(i)
                if (page.mediaBox == null) {
                    throw DocError.VerificationFailed("page ${i + 1} has no media box")
                }
                // Touch the content stream so a truncated/undecodable page fails here
                // rather than in front of the user.
                runCatching { page.contentStreams.forEach { it.cosObject.length } }
                    .onFailure { throw DocError.VerificationFailed("page ${i + 1} is unreadable") }
            }
        }
    }
}
