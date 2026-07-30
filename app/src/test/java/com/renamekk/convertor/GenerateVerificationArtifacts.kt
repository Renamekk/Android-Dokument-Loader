package com.renamekk.convertor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.renamekk.convertor.convert.DocToDocx
import com.renamekk.convertor.convert.DocxToPdf
import com.renamekk.convertor.convert.PdfToDocx
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.pdf.AssetFontSource
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfDocumentInfo
import com.renamekk.convertor.pdf.PdfIo
import com.renamekk.convertor.pdf.PdfMarkup
import com.renamekk.convertor.pdf.PdfRect
import com.renamekk.convertor.pdf.PdfTextEditor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Writes the outputs of every conversion and edit path into `build/verify-out/` so they
 * can be opened in an independent application (Microsoft Word / a third-party PDF reader)
 * as part of the manual verification pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GenerateVerificationArtifacts {

    private lateinit var fonts: FontLibrary
    private val outDir = File("build/verify-out").apply { mkdirs() }

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        fonts = FontLibrary(AssetFontSource(context.assets))
    }

    @Test
    fun generate() {
        // 1. PDF text edit: "Договор 2025" -> "Договор 2026", plus markup.
        val editedPdf = File(outDir, "01_pdf_edited.pdf")
        PdfDocumentInfo.load(SampleDocuments.pdf).use { doc ->
            for (i in 0 until doc.numberOfPages) {
                PdfTextEditor.replaceOnPage(doc, doc.getPage(i), "Договор 2025", "Договор 2026", fonts)
            }
            PdfMarkup.highlight(doc, doc.getPage(0), listOf(PdfRect(70f, 690f, 200f, 16f)))
            PdfMarkup.note(doc.getPage(0), 400f, 700f, "Проверено")
            PdfIo.save(doc, fonts, editedPdf)
        }

        // 2. DOCX edit preserving everything else.
        val editedDocx = File(outDir, "02_docx_edited.docx")
        DocxFile.open(SampleDocuments.docx).apply {
            replaceEverywhere("Договор 2025", "Договор 2026")
            save(editedDocx)
        }

        // 3. DOCX -> PDF
        DocxToPdf(fonts).convert(DocxFile.open(SampleDocuments.docx), File(outDir, "03_docx_to_pdf.pdf"))

        // 4. DOC -> DOCX
        DocToDocx().convert(SampleDocuments.doc, File(outDir, "04_doc_to_docx.docx"))

        // 5. DOC -> PDF
        com.renamekk.convertor.convert.DocToPdf(fonts).convert(
            SampleDocuments.doc,
            File(outDir, "05_doc_to_pdf.pdf"),
            outDir,
        )

        // 6. PDF -> DOCX
        PdfDocumentInfo.load(SampleDocuments.pdf).use {
            PdfToDocx().convert(it, File(outDir, "06_pdf_to_docx.docx"))
        }

        println("VERIFY_OUT=${outDir.absolutePath}")
        outDir.listFiles()?.sortedBy { it.name }?.forEach {
            println("ARTIFACT ${it.name} ${it.length()}")
        }
    }
}
