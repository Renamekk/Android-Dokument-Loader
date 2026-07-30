package com.renamekk.convertor.editor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.pdf.AssetFontSource
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Exercises the shared editor pipeline end to end: model → layout → file, and back.
 *
 * These are the claims that matter for "one editor for every format", so they are checked
 * rather than asserted in prose — a paragraph edited in the block model has to survive
 * into a real DOCX, and a document laid out on screen has to become a PDF whose text can
 * actually be extracted again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorCoreTest {

    private lateinit var fonts: FontLibrary
    private lateinit var metrics: DocMetrics

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        fonts = FontLibrary(AssetFontSource(context.assets))
        metrics = TestMetrics(DocFonts(context.assets))
    }

    /**
     * Deterministic metrics.
     *
     * The JVM test runtime has no text shaper, so a real [DocMetrics] reports every string
     * as zero wide — wrapping, pagination and text placement would all "pass" while doing
     * nothing. These proportions are close enough to a real sans face for the assertions
     * below to mean something.
     */
    private class TestMetrics(fonts: DocFonts) : DocMetrics(fonts) {
        override fun width(text: String, span: EdSpan): Float =
            text.length * span.sizePt * 0.52f

        override fun ascent(span: EdSpan): Float = span.sizePt * 0.80f

        override fun descent(span: EdSpan): Float = span.sizePt * 0.22f
    }

    // ------------------------------------------------------------------ layout

    @Test
    fun `flowed layout wraps text and adds pages`() {
        val paragraph = EdBlock.Text(
            spans = listOf(EdSpan("Каждое слово этого абзаца должно переноситься по ширине страницы. ".repeat(6))),
        )
        val doc = EditorDoc(blocks = List(30) { paragraph.copy(id = newBlockId()) })

        val laid = DocLayout.layout(doc, metrics)

        assertTrue("a long document must paginate", laid.pages.size > 1)
        val firstPage = laid.pages.first()
        assertTrue("every page must carry text", firstPage.lines.isNotEmpty())
        val right = doc.page.widthPt - doc.page.marginRightPt
        firstPage.lines.forEach { line ->
            line.runs.forEach { run ->
                assertTrue(
                    "a run must stay inside the right margin",
                    run.x + run.width <= right + 1f,
                )
            }
        }
    }

    @Test
    fun `every block gets a hit-testable box`() {
        val a = EdBlock.Text(spans = listOf(EdSpan("Первый абзац")))
        val b = EdBlock.Text(spans = listOf(EdSpan("Второй абзац")))
        val laid = DocLayout.layout(EditorDoc(blocks = listOf(a, b)), metrics)

        val boxA = laid.boxOf(a.id)
        val boxB = laid.boxOf(b.id)
        assertNotNull(boxA)
        assertNotNull(boxB)
        // Tapping inside the first block's rectangle must select the first block.
        val hit = laid.hit(0, boxA!!.x + 5f, boxA.y + boxA.height / 2f)
        assertEquals(a.id, hit?.blockId)
        assertTrue("blocks must not overlap vertically", boxB!!.y >= boxA.y + boxA.height - 1f)
    }

    @Test
    fun `fixed layout keeps blocks where they came from`() {
        val block = EdBlock.Text(
            spans = listOf(EdSpan("Текст на своём месте")),
            origin = EdOrigin(pageIndex = 0, xPt = 120f, yPt = 300f, widthPt = 300f, heightPt = 14f),
        )
        val doc = EditorDoc(
            blocks = listOf(block),
            layout = EdLayoutMode.FIXED,
            pageSizes = listOf(EdPageSetup()),
        )

        val laid = DocLayout.layout(doc, metrics)
        val box = laid.boxOf(block.id)!!

        assertEquals(120f, box.x, 0.5f)
        assertEquals(300f, box.y, 0.5f)
    }

    @Test
    fun `a table cell paragraph is selectable and editable like any other block`() {
        val cell = EdBlock.Text(spans = listOf(EdSpan("Задача")))
        val table = EdBlock.Table(
            rows = listOf(
                listOf(EdCell(listOf(cell)), EdCell(listOf(EdBlock.Text(spans = listOf(EdSpan("Статус")))))),
            ),
        )
        val doc = EditorDoc(blocks = listOf(table))

        // The layout must give the cell's paragraph a box of its own to tap.
        val laid = DocLayout.layout(doc, metrics)
        val box = laid.boxOf(cell.id)
        assertNotNull("a cell paragraph must be hit-testable", box)

        // And the model must be able to act on what was tapped.
        assertNotNull(doc.blockAt(cell.id))
        val edited = doc.replace(cell.id, cell.withText("Готово"))
        assertEquals("Готово", (edited.blockAt(cell.id) as EdBlock.Text).text)
        assertTrue(edited.allTextBlocks().any { it.text == "Статус" })
    }

    // ------------------------------------------------------------------ DOCX

    @Test
    fun `docx round trip preserves untouched paragraphs and applies edits`() {
        val docx = DocxFile.open(DocxFactory.createBlank("Тест"))
        docx.newParagraph("Первый абзац остаётся как был")
        docx.newParagraph("Второй абзац будет изменён")

        val model = DocxBridge.toEditor(docx)
        assertEquals(2, model.blocks.count { it is EdBlock.Text && it.text.isNotBlank() })

        val target = model.blocks.filterIsInstance<EdBlock.Text>()
            .first { it.text.startsWith("Второй") }
        val edited = model.replace(target.id, target.withText("Второй абзац уже изменён"))

        DocxBridge.applyTo(edited, docx)
        val file = File.createTempFile("editor", ".docx")
        docx.save(file)

        val reopened = DocxFile.open(file)
        val text = reopened.plainText()
        assertTrue(text.contains("Первый абзац остаётся как был"))
        assertTrue(text.contains("Второй абзац уже изменён"))
        file.delete()
    }

    @Test
    fun `docx formatting survives the model`() {
        val docx = DocxFile.open(DocxFactory.createBlank("Стили"))
        docx.newParagraph("Обычный текст")

        val model = DocxBridge.toEditor(docx)
        val block = model.blocks.filterIsInstance<EdBlock.Text>()
            .first { it.text == "Обычный текст" }
        val bolded = model.replace(
            block.id,
            block.copy(spans = block.spans.map { it.copy(bold = true, sizePt = 18f) }),
        )

        DocxBridge.applyTo(bolded, docx)
        val file = File.createTempFile("styled", ".docx")
        docx.save(file)

        val back = DocxBridge.toEditor(DocxFile.open(file))
        val span = back.blocks.filterIsInstance<EdBlock.Text>()
            .first { it.text == "Обычный текст" }.leadSpan
        assertTrue("bold must round-trip", span.bold)
        assertEquals(18f, span.sizePt, 0.01f)
        file.delete()
    }

    // ------------------------------------------------------------------ PDF

    @Test
    fun `editor document becomes a readable pdf`() {
        val doc = EditorDoc(
            blocks = listOf(
                EdBlock.Text(
                    spans = listOf(EdSpan("Заголовок документа", bold = true, sizePt = 18f)),
                ),
                EdBlock.Text(
                    spans = listOf(EdSpan("Обычный русский текст, который должен извлекаться обратно.")),
                ),
            ),
        )
        val target = File.createTempFile("editor", ".pdf")

        PdfBridge.writePdf(doc, metrics, fonts, target)

        PdfIo.verify(target)
        PDDocument.load(target).use { pdf ->
            assertEquals(1, pdf.numberOfPages)
            val text = PDFTextStripper().getText(pdf)
            assertTrue("the heading must be extractable", text.contains("Заголовок документа"))
            assertTrue("body text must be extractable", text.contains("извлекаться обратно"))
        }
        target.delete()
    }

    @Test
    fun `a written pdf can be read back into editable blocks`() {
        val doc = EditorDoc(
            blocks = listOf(
                EdBlock.Text(spans = listOf(EdSpan("Договор оказания услуг", bold = true, sizePt = 16f))),
                EdBlock.Text(
                    spans = listOf(
                        EdSpan(
                            "Исполнитель обязуется оказать услуги в срок, а заказчик обязуется " +
                                "принять и оплатить их в установленном порядке.",
                        ),
                    ),
                ),
            ),
        )
        val file = File.createTempFile("roundtrip", ".pdf")
        PdfBridge.writePdf(doc, metrics, fonts, file)

        PDDocument.load(file).use { pdf ->
            val imported = PdfBridge.toEditor(pdf)
            val blocks = imported.doc.blocks.filterIsInstance<EdBlock.Text>()
            assertTrue("the page must yield editable blocks", blocks.isNotEmpty())
            assertEquals(EdLayoutMode.FIXED, imported.doc.layout)

            val all = blocks.joinToString(" ") { it.text }
            assertTrue("the heading must survive", all.contains("Договор"))
            assertTrue("the body must survive", all.contains("Исполнитель"))

            // The point of block grouping: a paragraph must not come back as one block
            // per word. Two written paragraphs should stay close to two blocks.
            assertTrue("paragraphs must not shatter into words", blocks.size <= 4)
            blocks.forEach { assertNotNull("a converted block must know its place", it.origin) }
        }
        file.delete()
    }

    // ------------------------------------------------------------------ grouping

    @Test
    fun `grouper keeps side-by-side columns apart`() {
        val left = (0..4).map { row ->
            RawWord("левый", 40f, 120f, 100f + row * 14f, 112f + row * 14f, 11f)
        }
        val right = (0..4).map { row ->
            RawWord("правый", 320f, 410f, 100f + row * 14f, 112f + row * 14f, 11f)
        }

        val blocks = BlockGrouper.group(BlockGrouper.buildLines(left + right), 0)

        assertTrue("two columns must not merge into one block", blocks.size >= 2)
        blocks.forEach { block ->
            val words = block.text.replace("\n", " ").split(" ").filter { it.isNotBlank() }
            assertTrue(
                "a block must contain only one column's words",
                words.all { it == "левый" } || words.all { it == "правый" },
            )
        }
    }

    /**
     * The case that showed up on a real contract: single-line paragraphs set one blank
     * line apart. The gap between glyph boxes is small, but the baseline-to-baseline step
     * is nearly two ems — these are four paragraphs, not one.
     */
    @Test
    fun `grouper splits single-line paragraphs set a line apart`() {
        val size = 11f
        val words = (0..3).map { row ->
            val top = 100f + row * 26f
            RawWord("абзац", 40f, 300f, top, top + size * 1.02f, size)
        }

        val blocks = BlockGrouper.group(BlockGrouper.buildLines(words), 0)

        assertEquals(4, blocks.size)
    }

    @Test
    fun `grouper keeps the lines of one paragraph together`() {
        val size = 11f
        val words = (0..3).map { row ->
            val top = 100f + row * 13.2f
            RawWord("строка", 40f, 300f, top, top + size * 1.02f, size)
        }

        val blocks = BlockGrouper.group(BlockGrouper.buildLines(words), 0)

        assertEquals(1, blocks.size)
        assertEquals(4, blocks.first().text.lines().size)
    }

    @Test
    fun `grouper splits paragraphs on a wide vertical gap`() {
        val first = (0..2).map { row ->
            RawWord("текст", 40f, 300f, 100f + row * 14f, 112f + row * 14f, 11f)
        }
        val second = (0..2).map { row ->
            RawWord("текст", 40f, 300f, 220f + row * 14f, 232f + row * 14f, 11f)
        }

        val blocks = BlockGrouper.group(BlockGrouper.buildLines(first + second), 0)

        assertEquals(2, blocks.size)
    }
}
