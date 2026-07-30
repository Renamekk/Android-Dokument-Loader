package com.renamekk.convertor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.renamekk.convertor.convert.DocToDocx
import com.renamekk.convertor.convert.DocxToPdf
import com.renamekk.convertor.convert.PdfToDocx
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.docx.BlockInfo
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.ListKind
import com.renamekk.convertor.pdf.AssetFontSource
import com.renamekk.convertor.pdf.FontCoder
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfDocumentInfo
import com.renamekk.convertor.pdf.PdfIo
import com.renamekk.convertor.pdf.PdfMarkup
import com.renamekk.convertor.pdf.PdfPageOps
import com.renamekk.convertor.pdf.PdfRect
import com.renamekk.convertor.pdf.PdfTextEditor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The mandatory acceptance scenarios, run against documents produced by Microsoft Word
 * rather than by this project.
 *
 * Numbers in the test names refer to the checklist in the project brief.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AcceptanceTest {

    private lateinit var fonts: FontLibrary

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        fonts = FontLibrary(AssetFontSource(context.assets))
        FontCoder.clearCache()
    }

    private fun tmp(name: String, ext: String) = File.createTempFile(name, ext)

    private fun textOf(pdf: File) = PDDocument.load(pdf).use { PDFTextStripper().getText(it) }

    // ---------------------------------------------------------------- 1: format detection

    @Test
    fun `check01 only pdf doc and docx are recognised`() {
        assertEquals(DocFormat.PDF, DocFormat.sniff(SampleDocuments.pdf))
        assertEquals(DocFormat.DOC, DocFormat.sniff(SampleDocuments.doc))
        assertEquals(DocFormat.DOCX, DocFormat.sniff(SampleDocuments.docx))

        // A PNG, a plain-text file and a non-Word ZIP must all be refused.
        assertEquals(null, DocFormat.sniff(SampleDocuments.logo))
        val txt = tmp("note", ".txt").apply { writeText("просто текст") }
        assertEquals(null, DocFormat.sniff(txt))
        val zip = tmp("archive", ".zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(java.util.zip.ZipEntry("xl/workbook.xml")); it.write(1); it.closeEntry()
        }
        assertEquals(null, DocFormat.sniff(zip))
        // An .odt-style rename must not be accepted just because of its extension.
        assertEquals(null, DocFormat.resolve(zip.readBytes(), zip.length().toInt(), null, "sheet.docx"))
    }

    // ------------------------------------------------- 3-6: real text editing inside a PDF

    @Test
    fun `check03to06 replaces a phrase in a word-exported pdf and it survives reopening`() {
        val original = SampleDocuments.pdf
        val originalHash = com.renamekk.convertor.core.SafIo.sha256(original)
        val edited = tmp("edited", ".pdf")

        PdfDocumentInfo.load(original).use { doc ->
            var replaced = 0
            for (i in 0 until doc.numberOfPages) {
                replaced += PdfTextEditor.replaceOnPage(doc, doc.getPage(i), "Договор 2025", "Договор 2026", fonts)
                    .replacements
            }
            assertEquals("the phrase must be found and replaced exactly once", 1, replaced)
            PdfIo.save(doc, fonts, edited)
        }

        // 4: the new text is present after reopening, and therefore searchable/copyable.
        val text = textOf(edited)
        assertTrue("new text must be extractable: $text", text.contains("Договор 2026"))
        // 5: the removed text is really gone, not merely hidden.
        assertFalse("old text must not linger: $text", text.contains("Договор 2025"))
        assertFalse("old text must not linger anywhere: $text", text.contains("2025"))
        // 6: Cyrillic is undamaged.
        assertFalse("cyrillic must not be mangled: $text", text.contains("�"))
        assertTrue("surrounding text must survive: $text", text.contains("заключён между сторонами"))
        assertTrue("headings must survive: $text", text.contains("Договор оказания услуг"))

        // 8: the original file was not touched.
        assertEquals(originalHash, com.renamekk.convertor.core.SafIo.sha256(original))
    }

    @Test
    fun `check05 deleted text cannot be recovered from the content stream`() {
        val edited = tmp("redacted", ".pdf")
        PdfDocumentInfo.load(SampleDocuments.pdf).use { doc ->
            PdfTextEditor.replaceOnPage(doc, doc.getPage(0), "Договор 2025 заключён", "", fonts)
            PdfIo.save(doc, fonts, edited)
        }
        val text = textOf(edited)
        assertFalse(text.contains("Договор 2025 заключён"))
        assertFalse(text.contains("заключён"))
    }

    // ---------------------------------------------------------------- 7: annotations & pages

    @Test
    fun `check07 annotations and page order survive a reopen`() {
        val source = tmp("multi", ".pdf")
        PdfDocumentInfo.load(SampleDocuments.pdf).use { doc ->
            PdfPageOps.addBlankPage(doc, doc.numberOfPages)
            PdfMarkup.highlight(doc, doc.getPage(0), listOf(PdfRect(70f, 700f, 180f, 14f)))
            PdfMarkup.ink(
                doc,
                doc.getPage(0),
                listOf(listOf(100f to 500f, 150f to 540f, 200f to 500f)),
            )
            PdfMarkup.note(doc.getPage(0), 300f, 600f, "Проверить сумму")
            PdfIo.save(doc, fonts, source)
        }

        val reordered = tmp("reordered", ".pdf")
        val pageCount: Int
        PDDocument.load(source).use { doc ->
            pageCount = doc.numberOfPages
            assertTrue("annotations must be present", doc.getPage(0).annotations.size >= 3)
            PdfPageOps.rotatePage(doc, 0, 90)
            PdfIo.save(doc, fonts, reordered)
        }

        PDDocument.load(reordered).use { doc ->
            assertEquals("page count must be preserved", pageCount, doc.numberOfPages)
            assertEquals(90, doc.getPage(0).rotation)
            val annotations = doc.getPage(0).annotations
            assertTrue("annotations must survive the round trip", annotations.size >= 3)
            // The markup we added must carry an appearance stream so every viewer draws it.
            // (The Link annotation already present in the Word-exported PDF has none by
            // design, so it is excluded here.)
            val ours = annotations.filter { it.subtype in setOf("Highlight", "Ink") }
            assertEquals("both markup annotations must be present", 2, ours.size)
            val missing = ours.filter { it.appearance?.normalAppearance == null }.map { it.subtype }
            assertTrue("these annotations lost their appearance stream: $missing", missing.isEmpty())
            assertTrue(
                "the sticky note must survive",
                annotations.any { it.subtype == "Text" && it.contents == "Проверить сумму" },
            )
        }
    }

    @Test
    fun `check07b page operations behave`() {
        PdfDocumentInfo.load(SampleDocuments.pdf).use { doc ->
            val before = doc.numberOfPages
            PdfPageOps.addBlankPage(doc, before)
            assertEquals(before + 1, doc.numberOfPages)
            PdfPageOps.duplicatePage(doc, 0)
            assertEquals(before + 2, doc.numberOfPages)
            PdfPageOps.deletePage(doc, doc.numberOfPages - 1)
            assertEquals(before + 1, doc.numberOfPages)
        }
    }

    // ---------------------------------------------------------------- 9: real DOCX fidelity

    @Test
    fun `check09 a word docx opens with headings list table image and hyperlink intact`() {
        val docx = DocxFile.open(SampleDocuments.docx)
        val blocks = docx.blocks()
        val paragraphs = blocks.filterIsInstance<BlockInfo.Para>().map { it.paragraph }

        assertTrue("heading 1 missing", paragraphs.any { it.headingLevel == 1 && it.text.contains("Договор") })
        assertTrue("heading 2 missing", paragraphs.any { it.headingLevel == 2 && it.text.contains("Предмет") })
        assertTrue(
            "bullet list missing",
            paragraphs.count { it.numbering?.kind == ListKind.BULLET } >= 2,
        )

        val table = blocks.filterIsInstance<BlockInfo.Tbl>().firstOrNull()
        assertTrue("table missing", table != null)
        val cells = table!!.table.rows.flatMap { row ->
            row.cells.flatMap { c -> c.blocks.filterIsInstance<BlockInfo.Para>().map { it.paragraph.text } }
        }
        assertTrue("table cells missing: $cells", cells.any { it.contains("Наименование") })
        assertTrue("table cells missing: $cells", cells.any { it.contains("Услуги связи") })

        val runs = paragraphs.flatMap { it.runs }
        assertTrue("hyperlink missing", runs.any { it.hyperlink?.contains("example.org") == true })
        val image = runs.firstNotNullOfOrNull { it.image }
        assertTrue("image missing", image != null)
        assertTrue("image bytes missing", docx.imageBytes(image!!) != null)
    }

    @Test
    fun `check09b editing a word docx keeps every other part`() {
        val out = tmp("edited", ".docx")
        val before = DocxFile.open(SampleDocuments.docx)
        val partsBefore = before.pkg.partNames.toSet()
        assertEquals(1, before.replaceEverywhere("Договор 2025", "Договор 2026"))
        before.save(out)

        val after = DocxFile.open(out)
        assertTrue(after.plainText().contains("Договор 2026"))
        assertFalse(after.plainText().contains("Договор 2025"))
        partsBefore.forEach { assertTrue("part '$it' was dropped", after.pkg.has(it)) }
        assertTrue("table must survive", after.blocks().filterIsInstance<BlockInfo.Tbl>().isNotEmpty())
        assertTrue(
            "image must survive",
            after.paragraphs().flatMap { it.runs }.any { it.image != null },
        )
        assertTrue(
            "hyperlink must survive",
            after.paragraphs().flatMap { it.runs }.any { it.hyperlink != null },
        )
    }

    // ---------------------------------------------------------------- 11: DOC to DOCX

    @Test
    fun `check11 a doc converts to a valid editable docx`() {
        val out = tmp("fromdoc", ".docx")
        val result = DocToDocx().convert(SampleDocuments.doc, out)
        DocxFile.verify(out)

        val docx = DocxFile.open(out)
        val text = docx.plainText()
        assertTrue("text missing: $text", text.contains("Договор оказания услуг"))
        assertTrue("text missing: $text", text.contains("Договор 2025 заключён"))
        assertTrue("table missing", docx.blocks().filterIsInstance<BlockInfo.Tbl>().isNotEmpty())

        // The result must be editable, and the original .doc must be untouched.
        assertEquals(1, docx.replaceEverywhere("Договор 2025", "Договор 2026"))
        assertTrue(
            "must warn that .doc is not written back",
            result.warnings.any { it.code == com.renamekk.convertor.core.DocWarning.Code.DOC_WRITE_BACK_UNSAFE },
        )
    }

    // ---------------------------------------------------------------- 12: Word to PDF

    @Test
    fun `check12 docx converts to a searchable pdf`() {
        val out = tmp("fromdocx", ".pdf")
        val result = DocxToPdf(fonts).convert(DocxFile.open(SampleDocuments.docx), out)
        PdfIo.verify(out, expectedPages = result.pages)

        val text = textOf(out)
        assertTrue("heading missing: $text", text.contains("Договор оказания услуг"))
        assertTrue("body missing: $text", text.contains("заключён между сторонами"))
        assertTrue("table cell missing: $text", text.contains("Наименование"))
        assertFalse("cyrillic must be intact: $text", text.contains("�"))
    }

    @Test
    fun `check12b doc converts to a searchable pdf`() {
        val out = tmp("docpdf", ".pdf")
        val scratch = File(System.getProperty("java.io.tmpdir")!!)
        val result = com.renamekk.convertor.convert.DocToPdf(fonts)
            .convert(SampleDocuments.doc, out, scratch)
        PdfIo.verify(out, expectedPages = result.pages)
        val text = textOf(out)
        assertTrue("text missing: $text", text.contains("Договор оказания услуг"))
        assertFalse(text.contains("�"))
    }

    // ---------------------------------------------------------------- 13: PDF to DOCX

    @Test
    fun `check13 a text pdf converts to an editable docx`() {
        val out = tmp("pdf2docx", ".docx")
        val result = PdfDocumentInfo.load(SampleDocuments.pdf).use { PdfToDocx().convert(it, out) }
        DocxFile.verify(out)

        val docx = DocxFile.open(out)
        val text = docx.plainText()
        assertTrue("text missing: $text", text.contains("Договор оказания услуг"))
        assertTrue("text missing: $text", text.contains("Договор 2025"))
        assertFalse(text.contains("�"))
        // It must be genuinely editable.
        assertTrue(docx.replaceEverywhere("Договор 2025", "Договор 2026") >= 1)
        assertTrue(
            "must warn that the layout is approximate",
            result.warnings.any {
                it.code == com.renamekk.convertor.core.DocWarning.Code.LAYOUT_APPROXIMATE
            },
        )
    }

    // ---------------------------------------------------------------- 14/scan detection

    @Test
    fun `a text pdf is not mistaken for a scan`() {
        PdfDocumentInfo.load(SampleDocuments.pdf).use { doc ->
            val facts = PdfDocumentInfo.inspect(doc)
            assertFalse("a Word-exported PDF has a text layer", facts.isScanned)
            assertTrue(facts.textCharacterCount > 100)
            assertFalse(facts.hasDigitalSignature)
        }
    }

    // ---------------------------------------------------------------- 15: damaged input

    @Test
    fun `check15 damaged files produce clear errors instead of crashes`() {
        // A truncated PDF must never crash. PDFBox may recover part of it, which is a
        // legitimate outcome — what matters is that the failure mode is either a precise
        // DocError or a document we can actually inspect.
        val truncated = tmp("truncated", ".pdf")
        truncated.writeBytes(SampleDocuments.pdf.readBytes().copyOfRange(0, 800))
        val e1 = runCatching {
            PdfDocumentInfo.load(truncated).use { PdfDocumentInfo.inspect(it) }
        }.exceptionOrNull()
        assertTrue("truncated PDF: expected DocError or recovery, got $e1", e1 == null || e1 is DocError)

        val garbage = tmp("garbage", ".pdf")
        garbage.writeBytes(ByteArray(9000) { (it * 31 % 255).toByte() })
        val e2 = runCatching { PdfDocumentInfo.load(garbage) }.exceptionOrNull()
        assertTrue("garbage PDF: expected DocError, got $e2", e2 is DocError)

        val brokenDocx = tmp("broken", ".docx")
        brokenDocx.writeBytes(SampleDocuments.docx.readBytes().copyOfRange(0, 500))
        val e3 = runCatching { DocxFile.open(brokenDocx) }.exceptionOrNull()
        assertTrue("truncated DOCX: expected DocError, got $e3", e3 is DocError)

        val emptyFile = tmp("empty", ".pdf")
        val e4 = runCatching { PdfDocumentInfo.load(emptyFile) }.exceptionOrNull()
        assertTrue("empty file: expected DocError, got $e4", e4 is DocError)
    }

    // ---------------------------------------------------------------- 8: save-as safety

    @Test
    fun `check08 save as leaves the original untouched`() {
        val original = tmp("original", ".docx")
        SampleDocuments.docx.copyTo(original, overwrite = true)
        val hashBefore = com.renamekk.convertor.core.SafIo.sha256(original)

        val copy = tmp("copy", ".docx")
        val docx = DocxFile.open(original)
        docx.replaceEverywhere("Договор", "Соглашение")
        docx.save(copy)

        assertEquals("the source must be byte-identical", hashBefore, com.renamekk.convertor.core.SafIo.sha256(original))
        assertNotEquals(hashBefore, com.renamekk.convertor.core.SafIo.sha256(copy))
        assertTrue(DocxFile.open(copy).plainText().contains("Соглашение"))
        assertTrue(DocxFile.open(original).plainText().contains("Договор"))
    }
}
