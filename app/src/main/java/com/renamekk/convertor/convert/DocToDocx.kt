package com.renamekk.convertor.convert

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.doc.DocBlock
import com.renamekk.convertor.doc.DocContent
import com.renamekk.convertor.doc.DocReader
import com.renamekk.convertor.docx.DocxContent
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.Ooxml
import com.renamekk.convertor.pdf.FontLibrary
import java.io.File

/**
 * Converts a Word 97-2003 document into a modern .docx.
 *
 * The app never writes back into the .doc binary format: producing a valid Word 97 file
 * is not something we can guarantee, and renaming a .docx to .doc would create a file that
 * looks right and fails to open. The user is offered DOCX or PDF instead, and the original
 * .doc is left untouched.
 */
class DocToDocx {

    @Throws(DocError::class)
    fun convert(source: File, target: File, onProgress: (Float) -> Unit = {}): ConversionResult {
        val content = DocReader.read(source)
        return write(content, target, onProgress)
    }

    @Throws(DocError::class)
    fun write(content: DocContent, target: File, onProgress: (Float) -> Unit = {}): ConversionResult {
        if (content.blocks.isEmpty()) {
            throw DocError.Corrupted("the document contains no readable text")
        }
        val docx = DocxFile.open(DocxFactory.createBlank("Документ"))

        content.blocks.forEachIndexed { index, block ->
            when (block) {
                is DocBlock.Para -> docx.newParagraph(block.text)
                is DocBlock.Table -> writeTable(docx, block)
            }
            onProgress((index + 1f) / content.blocks.size)
        }

        docx.save(target)
        DocxFile.verify(target)

        val warnings = content.warnings + DocWarning(
            DocWarning.Code.DOC_WRITE_BACK_UNSAFE,
            "the result is saved as DOCX: this app does not write the legacy .doc binary format, so the original .doc is left unchanged",
        )
        return ConversionResult(pages = 1, warnings = warnings)
    }

    private fun writeTable(docx: DocxFile, block: DocBlock.Table) {
        val rows = block.rows.filter { it.isNotEmpty() }
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }
        val table = DocxContent.createTable(docx, rows.size, cols)
        val anchor = docx.body
        val sectPr = Ooxml.run { anchor.childElements(Ooxml.W, "sectPr").firstOrNull() }
        if (sectPr != null) anchor.insertBefore(table, sectPr) else anchor.appendChild(table)

        Ooxml.run {
            val trs = table.childElements(Ooxml.W, "tr")
            rows.forEachIndexed { r, cells ->
                val tcs = trs.getOrNull(r)?.childElements(Ooxml.W, "tc") ?: return@forEachIndexed
                cells.forEachIndexed { c, text ->
                    val p = tcs.getOrNull(c)?.childElements(Ooxml.W, "p")?.firstOrNull()
                    if (p != null) docx.setParagraphText(p, text)
                }
            }
        }
    }
}

/** DOC to PDF goes through DOCX so both paths share one layout engine. */
class DocToPdf(private val fonts: FontLibrary) {

    @Throws(DocError::class)
    fun convert(
        source: File,
        target: File,
        scratch: File,
        pageRange: IntRange? = null,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        val intermediate = File(scratch, "doc2pdf-${System.nanoTime()}.docx")
        try {
            val step1 = DocToDocx().convert(source, intermediate) { onProgress(it * 0.4f) }
            val docx = DocxFile.open(intermediate)
            val step2 = DocxToPdf(fonts).convert(
                docx,
                target,
                pageRange,
                onProgress = { onProgress(0.4f + it * 0.6f) },
                isCancelled = isCancelled,
            )
            return ConversionResult(step2.pages, (step1.warnings + step2.warnings).distinct())
        } finally {
            intermediate.delete()
        }
    }
}
