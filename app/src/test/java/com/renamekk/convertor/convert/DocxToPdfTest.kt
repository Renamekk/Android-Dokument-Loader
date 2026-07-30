package com.renamekk.convertor.convert

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.renamekk.convertor.docx.Align
import com.renamekk.convertor.docx.DocxContent
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.ListKind
import com.renamekk.convertor.docx.Ooxml
import com.renamekk.convertor.pdf.AssetFontSource
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DocxToPdfTest {

    private lateinit var fonts: FontLibrary

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        fonts = FontLibrary(AssetFontSource(context.assets))
    }

    private fun sampleDocx(): DocxFile {
        val docx = DocxFile.open(DocxFactory.createBlank("Отчёт"))
        val h = docx.newParagraph("Отчёт о выполнении работ")
        docx.setHeading(h, 1)
        val intro = docx.newParagraph(
            "Настоящий документ подтверждает выполнение работ по договору. " +
                "Текст должен переноситься по словам и оставаться доступным для поиска.",
            after = h,
        )
        docx.setAlignment(intro, Align.JUSTIFY)
        val b1 = docx.newParagraph("Первый пункт списка", after = intro)
        docx.setList(b1, ListKind.BULLET)
        val b2 = docx.newParagraph("Второй пункт списка", after = b1)
        docx.setList(b2, ListKind.BULLET)

        val linkPara = docx.newParagraph("", after = b2)
        linkPara.appendChild(DocxContent.createHyperlink(docx, "Официальный сайт", "https://example.org"))

        val table = DocxContent.createTable(docx, rows = 2, cols = 2)
        linkPara.parentNode.insertBefore(table, linkPara.nextSibling)
        Ooxml.run {
            val cells = table.childElements(Ooxml.W, "tr").map { it.childElements(Ooxml.W, "tc") }
            docx.setParagraphText(cells[0][0].childElements(Ooxml.W, "p")[0], "Наименование")
            docx.setParagraphText(cells[0][1].childElements(Ooxml.W, "p")[0], "Сумма")
            docx.setParagraphText(cells[1][0].childElements(Ooxml.W, "p")[0], "Услуги связи")
            docx.setParagraphText(cells[1][1].childElements(Ooxml.W, "p")[0], "12 500 ₽")
        }

        val second = docx.newParagraph("Текст на второй странице")
        docx.setPageBreakBefore(second, true)
        return docx
    }

    @Test
    fun `produces a valid pdf with searchable cyrillic text`() {
        val out = File.createTempFile("converted", ".pdf")
        val result = DocxToPdf(fonts).convert(sampleDocx(), out)

        assertTrue("expected at least two pages, got ${result.pages}", result.pages >= 2)
        PdfIo.verify(out, expectedPages = result.pages)

        val text = PDDocument.load(out).use { PDFTextStripper().getText(it) }
        assertTrue("heading missing: $text", text.contains("Отчёт о выполнении работ"))
        assertTrue("body text missing: $text", text.contains("подтверждает выполнение работ"))
        assertTrue("list item missing: $text", text.contains("Первый пункт списка"))
        assertTrue("table cell missing: $text", text.contains("Наименование"))
        assertTrue("table cell missing: $text", text.contains("Услуги связи"))
        assertTrue("hyperlink text missing: $text", text.contains("Официальный сайт"))
        assertTrue("page break content missing: $text", text.contains("Текст на второй странице"))
        assertFalse("cyrillic must not be mangled: $text", text.contains("�"))
    }

    @Test
    fun `page break starts a new page`() {
        val out = File.createTempFile("break", ".pdf")
        DocxToPdf(fonts).convert(sampleDocx(), out)
        PDDocument.load(out).use { doc ->
            val stripper = PDFTextStripper()
            stripper.startPage = doc.numberOfPages
            stripper.endPage = doc.numberOfPages
            assertTrue(stripper.getText(doc).contains("Текст на второй странице"))
        }
    }

    @Test
    fun `keeps a hyperlink annotation`() {
        val out = File.createTempFile("link", ".pdf")
        DocxToPdf(fonts).convert(sampleDocx(), out)
        PDDocument.load(out).use { doc ->
            val links = (0 until doc.numberOfPages).flatMap { doc.getPage(it).annotations }
            assertTrue("expected a link annotation", links.isNotEmpty())
        }
    }

    @Test
    fun `page range selects a subset`() {
        val out = File.createTempFile("range", ".pdf")
        val result = DocxToPdf(fonts).convert(sampleDocx(), out, pageRange = 1..1)
        assertEquals(1, result.pages)
        PdfIo.verify(out, expectedPages = 1)
    }
}
