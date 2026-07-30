package com.renamekk.convertor.convert

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.docx.Align
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.Ooxml
import com.renamekk.convertor.docx.SectionInfo
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.w3c.dom.Element
import java.io.File
import kotlin.math.abs

/**
 * Rebuilds an editable Word document from a text PDF.
 *
 * A PDF stores positioned glyphs, not paragraphs, so this is a reconstruction: lines are
 * grouped into paragraphs, headings are inferred from relative font size, and bold/italic
 * are read from the font names. Complex layouts (multi-column, floating frames, precise
 * tables) will differ from the original — the caller is expected to surface
 * [DocWarning.Code.LAYOUT_APPROXIMATE], and this converter never claims a lossless
 * round trip.
 */
class PdfToDocx {

    private data class Glyph(
        val text: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val sizePt: Float,
        val fontName: String,
    ) {
        val bold: Boolean get() = FONT_BOLD.containsMatchIn(fontName)
        val italic: Boolean get() = FONT_ITALIC.containsMatchIn(fontName)
    }

    private data class Line(
        val glyphs: List<Glyph>,
    ) {
        val text: String get() = glyphs.joinToString("") { it.text }
        val y: Float get() = glyphs.first().y
        val startX: Float get() = glyphs.minOf { it.x }
        val endX: Float get() = glyphs.maxOf { it.x + it.width }
        val sizePt: Float get() = glyphs.map { it.sizePt }.sorted()[glyphs.size / 2]
        val height: Float get() = glyphs.maxOf { it.height }
    }

    @Throws(DocError::class)
    fun convert(
        pdf: PDDocument,
        target: File,
        pageRange: IntRange? = null,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        val warnings = linkedSetOf(
            DocWarning(
                DocWarning.Code.LAYOUT_APPROXIMATE,
                "a PDF stores positioned glyphs rather than paragraphs, so complex layouts, columns and tables may differ from the original",
            ),
        )

        val docx = DocxFile.open(DocxFactory.createBlank("Конвертированный документ"))
        val firstPage = pdf.getPage(0)
        docx.setPageSetup(
            SectionInfo(
                pageWidthTwips = (firstPage.mediaBox.width * 20).toInt(),
                pageHeightTwips = (firstPage.mediaBox.height * 20).toInt(),
            ),
        )

        val pages = (pageRange ?: 1..pdf.numberOfPages).filter { it in 1..pdf.numberOfPages }
        if (pages.isEmpty()) throw DocError.EditNotPossible("the selected page range is empty")

        var emptyPages = 0
        pages.forEachIndexed { i, pageNumber ->
            if (isCancelled()) throw DocError.Cancelled()
            val glyphs = collectGlyphs(pdf, pageNumber)
            if (glyphs.isEmpty()) emptyPages++
            val lines = groupIntoLines(glyphs)
            val bodySize = medianSize(lines)
            var previous: Line? = null
            val paragraphs = groupIntoParagraphs(lines)

            paragraphs.forEach { paragraph ->
                emitParagraph(docx, paragraph, bodySize)
            }
            if (i < pages.size - 1) {
                // Preserve the original pagination with an explicit page break.
                val marker = docx.newParagraph("")
                docx.setPageBreakBefore(marker, true)
            }
            onProgress((i + 1f) / pages.size)
        }

        if (emptyPages == pages.size) {
            throw DocError.EditNotPossible(
                "this PDF has no text layer — it is a scan. Use recognition (OCR) to convert it",
            )
        }
        if (emptyPages > 0) {
            warnings += DocWarning(
                DocWarning.Code.SCANNED_PDF,
                "$emptyPages page(s) had no text layer and came out empty; they need text recognition",
            )
        }

        docx.save(target)
        DocxFile.verify(target)
        return ConversionResult(pages.size, warnings.toList())
    }

    private fun collectGlyphs(pdf: PDDocument, pageNumber: Int): List<Glyph> {
        val glyphs = ArrayList<Glyph>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                textPositions.forEach { tp ->
                    val unicode = tp.unicode ?: return@forEach
                    if (unicode.isEmpty()) return@forEach
                    glyphs.add(
                        Glyph(
                            text = unicode,
                            x = tp.xDirAdj,
                            y = tp.yDirAdj,
                            width = tp.widthDirAdj,
                            height = tp.heightDir,
                            sizePt = tp.fontSizeInPt.takeIf { it > 0 } ?: 12f,
                            fontName = tp.font?.name ?: "",
                        ),
                    )
                }
            }
        }
        stripper.sortByPosition = true
        stripper.startPage = pageNumber
        stripper.endPage = pageNumber
        runCatching { stripper.getText(pdf) }
        return glyphs
    }

    private fun groupIntoLines(glyphs: List<Glyph>): List<Line> {
        if (glyphs.isEmpty()) return emptyList()
        val sorted = glyphs.sortedWith(compareBy({ it.y }, { it.x }))
        val lines = ArrayList<Line>()
        var current = ArrayList<Glyph>()
        var baseline = sorted.first().y
        for (g in sorted) {
            val tolerance = (g.height.takeIf { it > 0 } ?: g.sizePt) * 0.5f
            if (current.isEmpty() || abs(g.y - baseline) <= tolerance) {
                current.add(g)
                baseline = current.first().y
            } else {
                lines.add(Line(current.sortedBy { it.x }))
                current = arrayListOf(g)
                baseline = g.y
            }
        }
        if (current.isNotEmpty()) lines.add(Line(current.sortedBy { it.x }))
        return lines
    }

    /**
     * A new paragraph starts on a bigger-than-normal vertical gap, on a first-line indent,
     * or when the previous line ended well short of the right margin.
     */
    private fun groupIntoParagraphs(lines: List<Line>): List<List<Line>> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<List<Line>>()
        var current = arrayListOf(lines.first())
        val rightEdge = lines.maxOf { it.endX }

        for (i in 1 until lines.size) {
            val prev = lines[i - 1]
            val line = lines[i]
            val gap = line.y - prev.y
            val expected = maxOf(prev.height, prev.sizePt) * 1.6f
            val indented = line.startX - prev.startX > prev.sizePt * 0.8f
            val prevShort = prev.endX < rightEdge - prev.sizePt * 4f
            val sizeChanged = abs(line.sizePt - prev.sizePt) > 1.5f

            if (gap > expected || indented || sizeChanged || (prevShort && gap > maxOf(prev.height, 1f) * 1.15f)) {
                out.add(current)
                current = arrayListOf(line)
            } else {
                current.add(line)
            }
        }
        out.add(current)
        return out
    }

    private fun medianSize(lines: List<Line>): Float {
        if (lines.isEmpty()) return 12f
        val sizes = lines.map { it.sizePt }.sorted()
        return sizes[sizes.size / 2]
    }

    private fun emitParagraph(docx: DocxFile, lines: List<Line>, bodySize: Float) {
        val text = lines.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return

        val p = docx.newParagraph()
        val size = lines.first().sizePt
        val heading = when {
            size >= bodySize * 1.6f -> 1
            size >= bodySize * 1.35f -> 2
            size >= bodySize * 1.15f -> 3
            else -> null
        }
        if (heading != null) docx.setHeading(p, heading)

        // Centred text is recognisable from symmetric margins.
        val pageLeft = lines.minOf { it.startX }
        val pageRight = lines.maxOf { it.endX }
        if (lines.size == 1 && pageLeft > 80f && abs((pageLeft) - (595f - pageRight)) < 25f) {
            docx.setAlignment(p, Align.CENTER)
        }

        // One run per contiguous stretch of identical formatting.
        val glyphs = lines.flatMap { it.glyphs }
        var runText = StringBuilder()
        var bold = glyphs.firstOrNull()?.bold ?: false
        var italic = glyphs.firstOrNull()?.italic ?: false

        fun flush() {
            val content = runText.toString()
            if (content.isEmpty()) return
            val r = addRun(docx, p, content)
            if (bold) docx.setRunBold(r, true)
            if (italic) docx.setRunItalic(r, true)
            if (heading == null && abs(size - bodySize) > 0.6f) docx.setRunFontSize(r, size)
            runText = StringBuilder()
        }

        var lastLine = lines.first()
        for (line in lines) {
            if (line !== lastLine) {
                runText.append(' ')
                lastLine = line
            }
            for (g in line.glyphs) {
                if (g.bold != bold || g.italic != italic) {
                    flush()
                    bold = g.bold
                    italic = g.italic
                }
                runText.append(g.text)
            }
        }
        flush()
    }

    private fun addRun(docx: DocxFile, p: Element, text: String): Element {
        val r = docx.dom.createElementNS(Ooxml.W, "w:r")
        val t = docx.dom.createElementNS(Ooxml.W, "w:t")
        t.textContent = text
        t.setAttributeNS(Ooxml.XML, "xml:space", "preserve")
        r.appendChild(t)
        p.appendChild(r)
        return r
    }

    private companion object {
        val FONT_BOLD = Regex("bold|black|heavy|semib", RegexOption.IGNORE_CASE)
        val FONT_ITALIC = Regex("italic|oblique", RegexOption.IGNORE_CASE)
    }
}
