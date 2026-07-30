package com.renamekk.convertor.doc

import com.renamekk.convertor.SampleDocuments
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Exercised against a real Word 97-2003 file produced by Microsoft Word. */
class DocReaderTest {

    @Test
    fun `reads text and paragraphs from a real word 97 document`() {
        val content = DocReader.read(SampleDocuments.doc)
        val text = content.plainText

        assertTrue("heading missing: $text", text.contains("Договор оказания услуг"))
        assertTrue("body missing: $text", text.contains("Договор 2025 заключён между сторонами"))
        assertTrue("second heading missing: $text", text.contains("Предмет договора"))
        assertTrue("list item missing: $text", text.contains("Первый пункт перечня"))
        assertTrue("cyrillic must be intact: $text", !text.contains("�"))
    }

    @Test
    fun `reconstructs the table`() {
        val content = DocReader.read(SampleDocuments.doc)
        val tables = content.blocks.filterIsInstance<DocBlock.Table>()
        assertTrue("expected at least one table", tables.isNotEmpty())
        val cells = tables.flatMap { it.rows.flatten() }
        assertTrue("header cell missing: $cells", cells.any { it.contains("Наименование") })
        assertTrue("data cell missing: $cells", cells.any { it.contains("Услуги связи") })
        assertTrue("data cell missing: $cells", cells.any { it.contains("Обслуживание") })
    }

    @Test
    fun `reports the limitations honestly`() {
        val content = DocReader.read(SampleDocuments.doc)
        assertTrue(
            "should warn about unimported formatting",
            content.warnings.any { it.code == DocWarning.Code.UNSUPPORTED_CONTENT },
        )
        assertTrue(
            "should warn that pictures are not imported",
            content.warnings.any { it.code == DocWarning.Code.IMAGE_DROPPED },
        )
    }

    @Test
    fun `compound file exposes the expected streams`() {
        val cfb = Cfb.read(SampleDocuments.doc)
        assertTrue("WordDocument stream missing", cfb.hasStream("WordDocument"))
        assertTrue(
            "a table stream must be present: ${cfb.entryNames}",
            cfb.hasStream("1Table") || cfb.hasStream("0Table"),
        )
    }

    @Test
    fun `a corrupted file produces a clear error rather than a crash`() {
        val broken = File.createTempFile("broken", ".doc")
        broken.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        val error = runCatching { DocReader.read(broken) }.exceptionOrNull()
        assertTrue("expected DocError, got $error", error is DocError)
    }

    @Test
    fun `a truncated compound file does not hang or crash`() {
        val full = SampleDocuments.doc.readBytes()
        val truncated = File.createTempFile("trunc", ".doc")
        truncated.writeBytes(full.copyOfRange(0, full.size / 3))
        val error = runCatching { DocReader.read(truncated) }.exceptionOrNull()
        // Either it recovers partial text or it reports a precise error; it must not throw
        // something unexpected.
        assertTrue(
            "expected DocError or success, got $error",
            error == null || error is DocError,
        )
    }

    @Test
    fun `empty and random data are rejected`() {
        val empty = File.createTempFile("empty", ".doc")
        assertEquals(true, runCatching { DocReader.read(empty) }.exceptionOrNull() is DocError)
    }
}
