package com.renamekk.convertor.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies that DOCX editing is structural: headings, lists, tables, images and
 * hyperlinks survive a save/reopen cycle, and parts the editor never touched are still
 * present afterwards.
 */
class DocxFileTest {

    private fun tmp(name: String) = File.createTempFile(name, ".docx")

    private fun buildRichDocument(): File {
        val pkg = DocxFactory.createBlank("Тест")
        val docx = DocxFile.open(pkg)

        val heading = docx.newParagraph("Заголовок первого уровня")
        docx.setHeading(heading, 1)

        val body = docx.newParagraph("Обычный абзац с кириллицей.", after = heading)
        docx.setAlignment(body, Align.JUSTIFY)

        val item1 = docx.newParagraph("Первый пункт", after = body)
        docx.setList(item1, ListKind.BULLET)
        val item2 = docx.newParagraph("Второй пункт", after = item1)
        docx.setList(item2, ListKind.BULLET)

        val numbered = docx.newParagraph("Нумерованный пункт", after = item2)
        docx.setList(numbered, ListKind.NUMBER)

        val linkPara = docx.newParagraph("", after = numbered)
        linkPara.appendChild(DocxContent.createHyperlink(docx, "Ссылка", "https://example.org/док"))

        val table = DocxContent.createTable(docx, rows = 2, cols = 3)
        linkPara.parentNode.insertBefore(table, linkPara.nextSibling)
        val firstCell = docx.readParagraph(
            table.let { t ->
                Ooxml.run { t.childElements(Ooxml.W, "tr")[0].childElements(Ooxml.W, "tc")[0].childElements(Ooxml.W, "p")[0] }
            },
        )
        docx.setParagraphText(firstCell.element, "Ячейка 1")

        val png = onePixelPng()
        val picRun = DocxContent.createPictureRun(docx, png, "png", 914400, 914400)
        val picPara = docx.newParagraph("")
        picPara.appendChild(picRun)

        val out = tmp("rich")
        docx.save(out)
        return out
    }

    /** Smallest valid PNG, so the test does not depend on Android's Bitmap encoder. */
    private fun onePixelPng(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte(),
        0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
        0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
        0x0D, 0x0A, 0x2D, 0xB4.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
    )

    @Test
    fun `blank document is a valid package`() {
        val out = tmp("blank")
        DocxFile.open(DocxFactory.createBlank()).save(out)
        DocxFile.verify(out)

        val reopened = DocxFile.open(out)
        assertTrue(reopened.pkg.has(DocxPackage.DOCUMENT))
        assertTrue(reopened.pkg.has(DocxPackage.STYLES))
        assertTrue(reopened.pkg.has("[Content_Types].xml"))
    }

    @Test
    fun `rich content survives save and reopen`() {
        val file = buildRichDocument()
        val docx = DocxFile.open(file)
        val blocks = docx.blocks()

        val paragraphs = blocks.filterIsInstance<BlockInfo.Para>().map { it.paragraph }
        assertEquals(
            "heading level must survive",
            1,
            paragraphs.first { it.text.contains("Заголовок") }.headingLevel,
        )
        assertEquals(
            "alignment must survive",
            Align.JUSTIFY,
            paragraphs.first { it.text.contains("Обычный абзац") }.align,
        )

        val bullets = paragraphs.filter { it.numbering?.kind == ListKind.BULLET }
        assertEquals("both bullet items must survive", 2, bullets.size)
        assertTrue(
            "numbered item must survive",
            paragraphs.any { it.numbering?.kind == ListKind.NUMBER },
        )

        val link = paragraphs.flatMap { it.runs }.firstOrNull { it.hyperlink != null }
        assertNotNull("hyperlink must survive", link)
        assertEquals("https://example.org/док", link!!.hyperlink)

        val table = blocks.filterIsInstance<BlockInfo.Tbl>().firstOrNull()
        assertNotNull("table must survive", table)
        assertEquals(2, table!!.table.rows.size)
        assertEquals(3, table.table.rows[0].cells.size)
        assertTrue(
            "cell text must survive",
            table.table.rows[0].cells[0].blocks
                .filterIsInstance<BlockInfo.Para>()
                .any { it.paragraph.text == "Ячейка 1" },
        )

        val image = paragraphs.flatMap { it.runs }.firstNotNullOfOrNull { it.image }
        assertNotNull("image must survive", image)
        assertNotNull("image bytes must be in the package", docx.imageBytes(image!!))
        assertEquals(914400L, image.widthEmu)
    }

    @Test
    fun `editing text does not drop untouched parts`() {
        val file = buildRichDocument()
        val before = DocxFile.open(file)
        val partsBefore = before.pkg.partNames.toSet()

        // A part no editor code knows about; it must still be there afterwards.
        before.pkg.put("customXml/item1.xml", "<custom>данные</custom>".toByteArray())
        val staged = tmp("staged")
        before.save(staged)

        val docx = DocxFile.open(staged)
        val replaced = docx.replaceEverywhere("Обычный абзац", "Изменённый абзац")
        assertEquals(1, replaced)
        val out = tmp("edited")
        docx.save(out)

        val after = DocxFile.open(out)
        assertTrue("edit must be applied", after.plainText().contains("Изменённый абзац"))
        assertTrue(
            "unknown parts must be preserved: ${after.pkg.partNames}",
            after.pkg.has("customXml/item1.xml"),
        )
        assertEquals(
            "данные",
            String(after.pkg.bytes("customXml/item1.xml")!!).substringAfter(">").substringBefore("<"),
        )
        for (part in partsBefore) {
            assertTrue("part '$part' disappeared", after.pkg.has(part))
        }
        // The table, image and hyperlink must all still be intact after a text edit.
        assertTrue(after.blocks().filterIsInstance<BlockInfo.Tbl>().isNotEmpty())
        assertNotNull(after.paragraphs().flatMap { it.runs }.firstNotNullOfOrNull { it.image })
        assertNotNull(after.paragraphs().flatMap { it.runs }.firstOrNull { it.hyperlink != null })
    }

    @Test
    fun `replace spans runs that word split apart`() {
        val pkg = DocxFactory.createBlank()
        val docx = DocxFile.open(pkg)
        val p = docx.newParagraph()
        // Word frequently splits one word across several runs.
        listOf("Дого", "вор ", "2025").forEach { part ->
            val r = docx.dom.createElementNS(Ooxml.W, "w:r")
            val t = docx.dom.createElementNS(Ooxml.W, "w:t")
            t.textContent = part
            r.appendChild(t)
            p.appendChild(r)
        }
        assertEquals(1, docx.replaceInParagraph(p, "Договор 2025", "Договор 2026"))
        val out = tmp("split")
        docx.save(out)
        assertTrue(DocxFile.open(out).plainText().contains("Договор 2026"))
    }

    @Test
    fun `rejects a file that is not a word package`() {
        val fake = File.createTempFile("fake", ".docx")
        fake.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4))
        val error = runCatching { DocxFile.open(fake) }.exceptionOrNull()
        assertTrue("expected a precise error, got $error", error is com.renamekk.convertor.core.DocError)
    }
}
