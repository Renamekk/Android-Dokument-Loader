package com.renamekk.convertor.pdf

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.renamekk.convertor.core.DocWarning
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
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

/**
 * Proves the property the whole PDF editor rests on: replacing text rewrites the real
 * content stream, so after save/close/reopen the new text is extractable (therefore
 * searchable and copyable), the old text is genuinely gone, and Cyrillic survives.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfTextEditorTest {

    private lateinit var context: Context
    private lateinit var fonts: FontLibrary

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        fonts = FontLibrary(AssetFontSource(context.assets))
        FontCoder.clearCache()
    }

    private fun makePdf(text: String, family: FontFamily = FontFamily.SERIF): File {
        val file = File.createTempFile("src", ".pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val font = fonts.embed(doc, family)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(font, 14f)
                cs.newLineAtOffset(60f, 700f)
                cs.showText(text)
                cs.endText()
            }
            doc.save(file)
        }
        return file
    }

    private fun extract(file: File): String =
        PDDocument.load(file).use { PDFTextStripper().getText(it) }

    private fun editAndSave(src: File, needle: String, replacement: String): Pair<File, List<DocWarning>> {
        val out = File.createTempFile("out", ".pdf")
        val warnings: List<DocWarning>
        PDDocument.load(src).use { doc ->
            val outcome = PdfTextEditor.replaceOnPage(doc, doc.getPage(0), needle, replacement, fonts)
            assertEquals("expected exactly one replacement", 1, outcome.replacements)
            warnings = outcome.warnings
            PdfIo.save(doc, fonts, out)
        }
        return out to warnings
    }

    @Test
    fun `replaces phrase and keeps result searchable after reopen`() {
        val src = makePdf("Договор 2025 года")
        assertTrue(extract(src).contains("Договор 2025"))

        val (out, _) = editAndSave(src, "2025", "2026")

        val text = extract(out)
        assertTrue("new text must be extractable, got: $text", text.contains("Договор 2026"))
        assertFalse("old text must be gone, got: $text", text.contains("2025"))
    }

    @Test
    fun `replaces whole phrase including cyrillic`() {
        val src = makePdf("Договор 2025 подписан")
        val (out, _) = editAndSave(src, "Договор 2025", "Договор 2026")

        val text = extract(out)
        assertTrue("got: $text", text.contains("Договор 2026"))
        assertFalse("got: $text", text.contains("2025"))
        // Cyrillic must not degrade into replacement characters or boxes.
        assertFalse("got: $text", text.contains("�"))
        assertTrue("got: $text", text.contains("подписан"))
    }

    @Test
    fun `reuses the original font when every glyph is already embedded`() {
        // '6' is present in the source text, so it survives subsetting and the document's
        // own font can draw the replacement - no substitution warning expected.
        val src = makePdf("Договор 2025, страница 6")
        val (out, warnings) = editAndSave(src, "2025", "2026")

        assertTrue(extract(out).contains("Договор 2026"))
        assertFalse(
            "should not have substituted a font: $warnings",
            warnings.any { it.code == DocWarning.Code.FONT_SUBSTITUTED },
        )
    }

    @Test
    fun `substitutes a cyrillic font when the glyph is missing from the subset`() {
        // 'ж' never appears in the source, so it cannot be in the embedded subset.
        val src = makePdf("Договор 2025")
        val (out, warnings) = editAndSave(src, "Договор", "Продажа")

        val text = extract(out)
        assertTrue("got: $text", text.contains("Продажа"))
        assertFalse("got: $text", text.contains("Договор"))
        assertTrue(
            "expected a font substitution warning: $warnings",
            warnings.any { it.code == DocWarning.Code.FONT_SUBSTITUTED },
        )
    }

    @Test
    fun `deletion removes glyphs from the content stream`() {
        val src = makePdf("Секретно: удалить это. Остальное остаётся")
        val out = File.createTempFile("del", ".pdf")
        PDDocument.load(src).use { doc ->
            PdfTextEditor.replaceOnPage(doc, doc.getPage(0), "Секретно: удалить это. ", "", fonts)
            PdfIo.save(doc, fonts, out)
        }
        val text = extract(out)
        assertFalse("deleted text must not linger: $text", text.contains("Секретно"))
        assertFalse("deleted text must not linger: $text", text.contains("удалить"))
        assertTrue("got: $text", text.contains("Остальное остаётся"))
    }

    @Test
    fun `page text index maps every glyph back to the stream`() {
        val src = makePdf("Тест 123")
        PDDocument.load(src).use { doc ->
            val index = PdfTextIndex.build(doc.getPage(0))
            assertTrue(index.text.contains("Тест 123"))
            val at = index.text.indexOf("Тест")
            assertTrue("each visible glyph must map to real bytes", index.charRefAt(at) != null)
            assertEquals("Т", index.charRefAt(at)!!.unicode)
        }
    }
}
