package com.renamekk.convertor.convert

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.docx.Align
import com.renamekk.convertor.docx.BlockInfo
import com.renamekk.convertor.docx.BreakKind
import com.renamekk.convertor.docx.CellInfo
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.EffectiveRunStyle
import com.renamekk.convertor.docx.ImageInfo
import com.renamekk.convertor.docx.ListKind
import com.renamekk.convertor.docx.ParagraphInfo
import com.renamekk.convertor.docx.RunInfo
import com.renamekk.convertor.docx.StyleResolver
import com.renamekk.convertor.docx.TableInfo
import com.renamekk.convertor.pdf.FontFamily
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import java.io.File

data class ConversionResult(val pages: Int, val warnings: List<DocWarning>)

/**
 * Lays a Word document out into a real PDF.
 *
 * The output contains genuine text drawn with an embedded Cyrillic font, so the result is
 * searchable and copyable — it is never a page of rasterised screenshots. Paragraph
 * styles, alignment, indents, lists, tables, inline images, hyperlinks and page breaks are
 * all reproduced; anything approximated is reported as a warning.
 */
class DocxToPdf(private val fonts: FontLibrary) {

    private val warnings = LinkedHashSet<DocWarning>()

    @Throws(DocError::class)
    fun convert(
        docx: DocxFile,
        target: File,
        pageRange: IntRange? = null,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        warnings.clear()
        warnings += docx.warnings

        val styles = StyleResolver(docx.pkg)
        val section = docx.section()
        val doc = PDDocument()
        try {
            val layout = Layout(doc, docx, styles, section, isCancelled)
            val blocks = docx.blocks()
            blocks.forEachIndexed { i, block ->
                if (isCancelled()) throw DocError.Cancelled()
                when (block) {
                    is BlockInfo.Para -> layout.paragraph(block.paragraph)
                    is BlockInfo.Tbl -> layout.table(block.table)
                }
                onProgress((i + 1f) / blocks.size.coerceAtLeast(1))
            }
            layout.finish()
            warnings += layout.warnings

            if (doc.numberOfPages == 0) doc.addPage(PDPage(layout.pageSize))

            if (pageRange != null) {
                val keep = pageRange.filter { it in 1..doc.numberOfPages }
                if (keep.isEmpty()) throw DocError.EditNotPossible("the selected page range is empty")
                for (i in doc.numberOfPages downTo 1) {
                    if (i !in keep) doc.removePage(i - 1)
                }
            }

            PdfIo.save(doc, fonts, target)
            return ConversionResult(doc.numberOfPages, warnings.toList())
        } finally {
            fonts.release(doc)
            doc.close()
        }
    }

    /** One styled fragment of a line. */
    private data class Piece(
        val text: String,
        val style: EffectiveRunStyle,
        val font: PDType0Font,
        val width: Float,
        val hyperlink: String?,
    )

    private inner class Layout(
        val doc: PDDocument,
        val docx: DocxFile,
        val styles: StyleResolver,
        section: com.renamekk.convertor.docx.SectionInfo,
        val isCancelled: () -> Boolean,
    ) {
        val warnings = LinkedHashSet<DocWarning>()

        val pageWidth = section.pageWidthTwips / 20f
        val pageHeight = section.pageHeightTwips / 20f
        val marginLeft = section.marginLeftTwips / 20f
        val marginRight = section.marginRightTwips / 20f
        val marginTop = section.marginTopTwips / 20f
        val marginBottom = section.marginBottomTwips / 20f
        val pageSize = PDRectangle(pageWidth, pageHeight)
        val contentWidth get() = pageWidth - marginLeft - marginRight

        private var page: PDPage? = null
        private var cs: PDPageContentStream? = null
        private var cursorY = 0f
        private val unsupportedChars = HashMap<PDType0Font, MutableSet<Int>>()
        private val numberCounters = HashMap<String, Int>()

        fun newPage() {
            cs?.close()
            val p = PDPage(pageSize)
            doc.addPage(p)
            page = p
            cs = PDPageContentStream(doc, p, PDPageContentStream.AppendMode.APPEND, true, true)
            cursorY = pageHeight - marginTop
        }

        fun finish() {
            cs?.close()
            cs = null
        }

        private fun ensurePage() {
            if (cs == null) newPage()
        }

        private fun ensureSpace(height: Float) {
            ensurePage()
            if (cursorY - height < marginBottom) newPage()
        }

        fun fontFor(style: EffectiveRunStyle): PDType0Font {
            val family = fonts.resolveFamily(style.fontName)
            val font = fonts.embed(doc, family, style.bold, style.italic, subset = true)
            fonts.markManagedByPdfBox(doc, font)
            return font
        }

        /** Replaces characters the embedded face cannot draw, and records one warning. */
        fun sanitize(text: String, font: PDType0Font): String {
            val bad = unsupportedChars.getOrPut(font) { HashSet() }
            val sb = StringBuilder(text.length)
            var i = 0
            var replaced = false
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val count = Character.charCount(cp)
                val chunk = text.substring(i, i + count)
                if (cp in bad) {
                    sb.append('?'); replaced = true
                } else {
                    val ok = runCatching { font.encode(chunk) }.isSuccess
                    if (ok) {
                        sb.append(chunk)
                    } else {
                        bad.add(cp); sb.append('?'); replaced = true
                    }
                }
                i += count
            }
            if (replaced) {
                warnings += DocWarning(
                    DocWarning.Code.FONT_SUBSTITUTED,
                    "some characters are not present in the embedded fonts and were replaced with '?'",
                )
            }
            return sb.toString()
        }

        fun widthOf(text: String, font: PDType0Font, size: Float): Float =
            runCatching { font.getStringWidth(text) / 1000f * size }.getOrDefault(text.length * size * 0.5f)

        // ------------------------------------------------------------- paragraphs

        fun paragraph(p: ParagraphInfo, availableWidth: Float = contentWidth, originX: Float = marginLeft) {
            if (isCancelled()) throw DocError.Cancelled()
            val style = styles.resolveParagraph(p)
            if (p.pageBreakBefore && cs != null) newPage()

            ensurePage()
            cursorY -= style.spacingBeforeTwips / 20f

            // Images occupy their own block.
            val images = p.runs.mapNotNull { it.image }
            if (images.isNotEmpty() && p.text.isBlank()) {
                images.forEach { drawImage(it, originX, availableWidth) }
                cursorY -= style.spacingAfterTwips / 20f
                return
            }

            val marker = listMarker(p)
            val indentLeft = style.indentLeftTwips / 20f
            val firstLineIndent = style.indentFirstLineTwips / 20f

            val pieces = buildPieces(p, style)
            if (pieces.isEmpty() && marker == null) {
                // Empty paragraph still advances the cursor by one line.
                cursorY -= style.run.sizePt * style.lineSpacingMultiple
                cursorY -= style.spacingAfterTwips / 20f
                return
            }

            val lines = wrap(pieces, availableWidth - indentLeft, firstLineIndent)
            lines.forEachIndexed { lineIndex, line ->
                val lineHeight = (line.maxOfOrNull { it.style.sizePt } ?: style.run.sizePt) *
                    style.lineSpacingMultiple
                ensureSpace(lineHeight)
                cursorY -= lineHeight

                var x = originX + indentLeft + if (lineIndex == 0) firstLineIndent else 0f
                val lineWidth = line.sumOf { it.width.toDouble() }.toFloat()
                val extra = availableWidth - indentLeft - lineWidth -
                    (if (lineIndex == 0) firstLineIndent else 0f)

                if (lineIndex == 0 && marker != null) {
                    val markerFont = fontFor(style.run)
                    drawText(marker, x - widthOf(marker, markerFont, style.run.sizePt) - 4f, cursorY, markerFont, style.run)
                }

                var gapPadding = 0f
                when (style.align) {
                    Align.CENTER -> x += extra / 2f
                    Align.RIGHT -> x += extra
                    Align.JUSTIFY -> if (lineIndex < lines.size - 1) {
                        val gaps = line.count { it.text == " " }
                        if (gaps > 0 && extra > 0) gapPadding = extra / gaps
                    }
                    Align.LEFT -> Unit
                }

                for (piece in line) {
                    val advance = piece.width + if (piece.text == " ") gapPadding else 0f
                    if (piece.text.isNotBlank()) {
                        drawText(piece.text, x, cursorY, piece.font, piece.style)
                        piece.hyperlink?.let { url ->
                            addLinkAnnotation(url, x, cursorY, piece.width, piece.style.sizePt)
                        }
                    }
                    x += advance
                }
            }
            cursorY -= style.spacingAfterTwips / 20f
        }

        private fun listMarker(p: ParagraphInfo): String? {
            val numbering = p.numbering ?: return null
            return when (numbering.kind) {
                ListKind.BULLET -> "•"
                ListKind.NUMBER -> {
                    val key = "${numbering.numId}:${numbering.level}"
                    val next = (numberCounters[key] ?: 0) + 1
                    numberCounters[key] = next
                    "$next."
                }
                ListKind.NONE -> null
            }
        }

        private fun buildPieces(p: ParagraphInfo, paraStyle: com.renamekk.convertor.docx.EffectiveParagraphStyle): List<Piece> {
            val out = ArrayList<Piece>()
            for (run in p.runs) {
                if (run.breakKind == BreakKind.PAGE) {
                    // Rendered by splitting at draw time; mark with an explicit sentinel.
                    out.add(Piece(PAGE_BREAK, paraStyle.run, fontFor(paraStyle.run), 0f, null))
                    continue
                }
                val style = styles.resolveRun(run, paraStyle)
                val font = fontFor(style)
                val text = sanitize(run.text.replace(' ', ' '), font)
                if (text.isEmpty()) continue
                // Split on spaces but keep them as their own pieces so wrapping and
                // justification have something to work with.
                val tokens = Regex("(\\s+|[^\\s]+)").findAll(text).map { it.value }
                for (token in tokens) {
                    val normalized = if (token.isBlank()) " " else token
                    out.add(
                        Piece(
                            text = normalized,
                            style = style,
                            font = font,
                            width = widthOf(normalized, font, style.sizePt),
                            hyperlink = run.hyperlink,
                        ),
                    )
                }
            }
            return out
        }

        private fun wrap(pieces: List<Piece>, maxWidth: Float, firstLineIndent: Float): List<List<Piece>> {
            val lines = ArrayList<List<Piece>>()
            var current = ArrayList<Piece>()
            var width = firstLineIndent
            for (piece in pieces) {
                if (piece.text == PAGE_BREAK) {
                    if (current.isNotEmpty()) { lines.add(current); current = ArrayList() }
                    lines.add(listOf(piece))
                    width = 0f
                    continue
                }
                if (width + piece.width > maxWidth && current.isNotEmpty()) {
                    lines.add(current)
                    current = ArrayList()
                    width = 0f
                    if (piece.text == " ") continue // do not start a line with a space
                }
                current.add(piece)
                width += piece.width
            }
            if (current.isNotEmpty()) lines.add(current)
            return lines
        }

        private fun drawText(text: String, x: Float, y: Float, font: PDType0Font, style: EffectiveRunStyle) {
            if (text == PAGE_BREAK) { newPage(); return }
            val stream = cs ?: return
            val color = parseColor(style.colorHex)
            try {
                stream.beginText()
                stream.setFont(font, style.sizePt)
                stream.setNonStrokingColor(color[0], color[1], color[2])
                stream.newLineAtOffset(x, y)
                stream.showText(text)
                stream.endText()
            } catch (e: Exception) {
                // A single unrenderable fragment must not abort the whole conversion.
                runCatching { stream.endText() }
                warnings += DocWarning(DocWarning.Code.LAYOUT_APPROXIMATE, "a text fragment could not be drawn")
                return
            }
            val width = widthOf(text, font, style.sizePt)
            if (style.underline) {
                drawRule(x, y - style.sizePt * 0.12f, width, style.sizePt * 0.05f, color)
            }
            if (style.strike) {
                drawRule(x, y + style.sizePt * 0.28f, width, style.sizePt * 0.05f, color)
            }
        }

        private fun drawRule(x: Float, y: Float, width: Float, thickness: Float, color: FloatArray) {
            val stream = cs ?: return
            runCatching {
                stream.setNonStrokingColor(color[0], color[1], color[2])
                stream.addRect(x, y, width, thickness.coerceAtLeast(0.4f))
                stream.fill()
            }
        }

        private fun parseColor(hex: String?): FloatArray {
            val h = hex?.removePrefix("#")?.takeIf { it.length == 6 } ?: return floatArrayOf(0f, 0f, 0f)
            return try {
                floatArrayOf(
                    h.substring(0, 2).toInt(16) / 255f,
                    h.substring(2, 4).toInt(16) / 255f,
                    h.substring(4, 6).toInt(16) / 255f,
                )
            } catch (e: NumberFormatException) {
                floatArrayOf(0f, 0f, 0f)
            }
        }

        private fun addLinkAnnotation(url: String, x: Float, y: Float, width: Float, size: Float) {
            val p = page ?: return
            runCatching {
                val link = PDAnnotationLink()
                link.borderStyle = PDBorderStyleDictionary().also { it.width = 0f }
                val action = PDActionURI()
                action.uri = url
                link.action = action
                link.rectangle = PDRectangle(x, y - size * 0.2f, width, size * 1.1f)
                p.annotations.add(link)
            }
        }

        private fun drawImage(info: ImageInfo, originX: Float, availableWidth: Float) {
            val bytes = docx.imageBytes(info)
            if (bytes == null) {
                warnings += DocWarning(DocWarning.Code.IMAGE_DROPPED, "an image part is missing from the package")
                return
            }
            val image = try {
                PDImageXObject.createFromByteArray(doc, bytes, info.partName ?: "image")
            } catch (e: Throwable) {
                warnings += DocWarning(DocWarning.Code.IMAGE_DROPPED, "an image could not be decoded")
                return
            }
            var w = if (info.widthPt > 0) info.widthPt else image.width.toFloat()
            var h = if (info.heightPt > 0) info.heightPt else image.height.toFloat()
            if (w > availableWidth) {
                h *= availableWidth / w
                w = availableWidth
            }
            val maxHeight = pageHeight - marginTop - marginBottom
            if (h > maxHeight) {
                w *= maxHeight / h
                h = maxHeight
            }
            ensureSpace(h)
            cursorY -= h
            runCatching { cs?.drawImage(image, originX, cursorY, w, h) }
        }

        // ------------------------------------------------------------- tables

        fun table(table: TableInfo) {
            if (isCancelled()) throw DocError.Cancelled()
            ensurePage()
            val totalGrid = table.columnWidthsTwips.sum().takeIf { it > 0 }
            val colCount = table.rows.maxOfOrNull { it.cells.size } ?: return
            val widths = if (totalGrid != null && table.columnWidthsTwips.size == colCount) {
                val scale = contentWidth / (totalGrid / 20f)
                table.columnWidthsTwips.map { it / 20f * scale }
            } else {
                List(colCount) { contentWidth / colCount }
            }

            for (row in table.rows) {
                val rowTop = cursorY
                var maxHeight = 0f
                // Measure by laying each cell out on a scratch cursor.
                val cellHeights = row.cells.mapIndexed { i, cell ->
                    measureCell(cell, widths.getOrElse(i) { contentWidth / colCount })
                }
                maxHeight = (cellHeights.maxOrNull() ?: 0f) + CELL_PADDING * 2
                if (rowTop - maxHeight < marginBottom) {
                    newPage()
                }
                val top = cursorY
                var x = marginLeft
                row.cells.forEachIndexed { i, cell ->
                    val w = widths.getOrElse(i) { contentWidth / colCount }
                    drawCellBorder(x, top - maxHeight, w, maxHeight)
                    val saved = cursorY
                    cursorY = top - CELL_PADDING
                    cell.blocks.filterIsInstance<BlockInfo.Para>().forEach {
                        paragraph(it.paragraph, w - CELL_PADDING * 2, x + CELL_PADDING)
                    }
                    cursorY = saved
                    x += w
                }
                cursorY = top - maxHeight
            }
            cursorY -= 6f
        }

        private fun measureCell(cell: CellInfo, width: Float): Float {
            var height = 0f
            cell.blocks.filterIsInstance<BlockInfo.Para>().forEach { block ->
                val p = block.paragraph
                val style = styles.resolveParagraph(p)
                val pieces = buildPieces(p, style)
                val lines = wrap(pieces, width - CELL_PADDING * 2, 0f).size.coerceAtLeast(1)
                height += lines * style.run.sizePt * style.lineSpacingMultiple
                height += (style.spacingBeforeTwips + style.spacingAfterTwips) / 20f
            }
            return height.coerceAtLeast(14f)
        }

        private fun drawCellBorder(x: Float, y: Float, w: Float, h: Float) {
            runCatching {
                cs?.apply {
                    setStrokingColor(0.4f, 0.4f, 0.4f)
                    setLineWidth(0.5f)
                    addRect(x, y, w, h)
                    stroke()
                }
            }
        }
    }

    private companion object {
        const val PAGE_BREAK = " PAGEBREAK"
        const val CELL_PADDING = 4f
    }
}
