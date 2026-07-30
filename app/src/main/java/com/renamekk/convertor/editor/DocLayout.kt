package com.renamekk.convertor.editor

import kotlin.math.max
import kotlin.math.min

/** One styled fragment inside a laid-out line, positioned in absolute page points. */
data class LaidRun(val text: String, val x: Float, val width: Float, val span: EdSpan)

data class LaidLine(
    val blockId: Long,
    val lineIndex: Int,
    val topY: Float,
    val height: Float,
    val baselineY: Float,
    val runs: List<LaidRun>,
    /** Bullet or number drawn in the left margin of the first line of a list item. */
    val marker: String? = null,
    val markerX: Float = 0f,
    val markerSpan: EdSpan? = null,
)

data class LaidImage(
    val blockId: Long,
    val imageId: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/** A filled rectangle: table borders and rules are all drawn as thin ones. */
data class LaidRule(val x: Float, val y: Float, val width: Float, val height: Float, val colorArgb: Int)

data class LaidPage(
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
    val lines: List<LaidLine>,
    val images: List<LaidImage>,
    val rules: List<LaidRule>,
)

/** The rectangle a block occupies on one page — the frame drawn around a selection. */
data class BlockBox(
    val blockId: Long,
    val pageIndex: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px <= x + width && py >= y && py <= y + height
}

data class LaidDoc(val pages: List<LaidPage>, val boxes: List<BlockBox>) {

    fun boxesOn(pageIndex: Int): List<BlockBox> = boxes.filter { it.pageIndex == pageIndex }

    fun boxOf(blockId: Long): BlockBox? = boxes.firstOrNull { it.blockId == blockId }

    /**
     * The block under a point, with a small tolerance so a tap in the gap between two
     * paragraphs still picks the nearer one instead of doing nothing.
     */
    fun hit(pageIndex: Int, x: Float, y: Float, tolerancePt: Float = 6f): BlockBox? {
        val onPage = boxesOn(pageIndex)
        onPage.firstOrNull { it.contains(x, y) }?.let { return it }
        return onPage
            .map { it to verticalDistance(it, y) }
            .filter { it.second <= tolerancePt }
            .minByOrNull { it.second }
            ?.first
    }

    private fun verticalDistance(box: BlockBox, y: Float): Float = when {
        y < box.y -> box.y - y
        y > box.y + box.height -> y - box.y - box.height
        else -> 0f
    }
}

/**
 * Turns an [EditorDoc] into positioned pages.
 *
 * There is exactly one layout engine in the app and both consumers use it: the Compose
 * canvas draws these boxes on screen and the PDF writer draws the same boxes into a file.
 * That is the whole reason the editor can promise "the user sees the final look" — there
 * is no second, subtly different layout pass hiding in the export path.
 */
object DocLayout {

    private const val CELL_PADDING = 4f
    private const val TABLE_GAP = 6f
    private const val BORDER = 0.6f
    private const val BORDER_COLOR = 0xFF9AA3AC.toInt()

    fun layout(doc: EditorDoc, metrics: DocMetrics): LaidDoc = Session(doc, metrics).run()

    // ------------------------------------------------------------------ internals

    private data class Piece(
        val text: String,
        val span: EdSpan,
        val width: Float,
        val isSpace: Boolean,
        val hardBreak: Boolean = false,
    )

    private class MeasuredLine(val pieces: List<Piece>, val ascent: Float, val descent: Float) {
        val naturalWidth: Float get() = pieces.sumOf { it.width.toDouble() }.toFloat()
    }

    private class PageBuffer(val index: Int, val widthPt: Float, val heightPt: Float) {
        val lines = ArrayList<LaidLine>()
        val images = ArrayList<LaidImage>()
        val rules = ArrayList<LaidRule>()
    }

    private class Session(val doc: EditorDoc, val metrics: DocMetrics) {

        private var page = doc.page
        private val pages = ArrayList<PageBuffer>()
        private var current = PageBuffer(0, page.widthPt, page.heightPt).also { pages.add(it) }
        private var cursorY = page.marginTopPt

        /** (blockId, pageIndex) -> accumulated extent. */
        private val extents = LinkedHashMap<Pair<Long, Int>, FloatArray>()
        private val listCounters = HashMap<Int, Int>()

        fun run(): LaidDoc =
            if (doc.layout == EdLayoutMode.FIXED) runFixed() else runFlow()

        // -------------------------------------------------------------- fixed pages

        /**
         * Every block is drawn where it was on the page it came from.
         *
         * Editing the text of a block re-wraps it inside its own box and grows the box
         * downwards; nothing else on the page moves. That is what keeps a converted PDF
         * recognisable instead of turning it into a wall of reflowed paragraphs.
         */
        private fun runFixed(): LaidDoc {
            val sizes = doc.pageSizes.ifEmpty { listOf(doc.page) }
            pages.clear()
            sizes.forEachIndexed { i, size ->
                pages.add(PageBuffer(i, size.widthPt, size.heightPt))
            }
            current = pages.first()

            var tail = pages.lastIndex
            var tailY = Float.NaN
            doc.blocks.forEach { block ->
                val origin = originOf(block)
                if (origin != null && origin.pageIndex in pages.indices) {
                    current = pages[origin.pageIndex]
                    page = sizes[origin.pageIndex]
                    placeFixed(block, origin)
                } else {
                    // A block the user added after conversion: it goes below whatever is
                    // already at the bottom of the last page.
                    current = pages[tail]
                    page = sizes[tail]
                    if (tailY.isNaN()) {
                        tailY = current.lines.maxOfOrNull { it.topY + it.height }
                            ?: page.marginTopPt
                        tailY += 10f
                    }
                    cursorY = tailY
                    when (block) {
                        is EdBlock.Text -> paragraph(block)
                        is EdBlock.Picture -> picture(block)
                        is EdBlock.Table -> table(block)
                        is EdBlock.PageBreak -> Unit
                    }
                    tailY = cursorY
                }
            }
            return finish()
        }

        private fun originOf(block: EdBlock): EdOrigin? = when (block) {
            is EdBlock.Text -> block.origin
            is EdBlock.Picture -> block.origin
            else -> null
        }

        private fun placeFixed(block: EdBlock, origin: EdOrigin) {
            when (block) {
                is EdBlock.Text -> {
                    val width = origin.widthPt.coerceAtLeast(24f)
                    val lines = measure(block.spans, block.style, width)
                    var y = origin.yPt
                    lines.forEachIndexed { i, line ->
                        val h = lineHeightOf(line, block.style)
                        val baselineY = y + (h - (line.ascent + line.descent)) / 2f + line.ascent
                        var x = origin.xPt
                        val extra = width - line.naturalWidth
                        var gapPadding = 0f
                        when (block.style.align) {
                            EdAlign.CENTER -> x += max(0f, extra) / 2f
                            EdAlign.RIGHT -> x += max(0f, extra)
                            EdAlign.JUSTIFY -> if (i < lines.size - 1 && extra > 0) {
                                val gaps = line.pieces.count { it.isSpace }
                                if (gaps > 0) gapPadding = extra / gaps
                            }
                            EdAlign.LEFT -> Unit
                        }
                        val runs = ArrayList<LaidRun>(line.pieces.size)
                        for (piece in line.pieces) {
                            val advance = piece.width + if (piece.isSpace) gapPadding else 0f
                            if (piece.text.isNotEmpty()) runs.add(LaidRun(piece.text, x, advance, piece.span))
                            x += advance
                        }
                        current.lines.add(
                            LaidLine(block.id, i, y, h, baselineY, runs),
                        )
                        y += h
                    }
                    grow(
                        block.id, origin.xPt, origin.yPt, origin.xPt + width,
                        max(y, origin.yPt + origin.heightPt),
                    )
                }

                is EdBlock.Picture -> {
                    current.images.add(
                        LaidImage(
                            block.id, block.imageId, origin.xPt, origin.yPt,
                            origin.widthPt, origin.heightPt,
                        ),
                    )
                    grow(
                        block.id, origin.xPt, origin.yPt,
                        origin.xPt + origin.widthPt, origin.yPt + origin.heightPt,
                    )
                }

                else -> Unit
            }
        }

        private fun finish(): LaidDoc = LaidDoc(
            pages = pages.map {
                LaidPage(it.index, it.widthPt, it.heightPt, it.lines, it.images, it.rules)
            },
            boxes = extents.map { (key, v) ->
                BlockBox(key.first, key.second, v[0], v[1], v[2] - v[0], v[3] - v[1])
            },
        )

        // -------------------------------------------------------------- flowed pages

        private fun runFlow(): LaidDoc {
            var previousWasList = false
            doc.blocks.forEach { block ->
                when (block) {
                    is EdBlock.PageBreak -> newPage()

                    is EdBlock.Text -> {
                        if (block.style.list == EdList.NONE && previousWasList) listCounters.clear()
                        previousWasList = block.style.list != EdList.NONE
                        paragraph(block)
                    }

                    is EdBlock.Picture -> {
                        previousWasList = false
                        picture(block)
                    }

                    is EdBlock.Table -> {
                        previousWasList = false
                        table(block)
                    }
                }
            }
            return finish()
        }

        // -------------------------------------------------------------- paging

        private fun newPage() {
            current = PageBuffer(pages.size, page.widthPt, page.heightPt)
            pages.add(current)
            cursorY = page.marginTopPt
        }

        private fun ensureRoom(height: Float) {
            if (cursorY + height > page.heightPt - page.marginBottomPt && hasContent()) newPage()
        }

        private fun hasContent(): Boolean =
            current.lines.isNotEmpty() || current.images.isNotEmpty() || current.rules.isNotEmpty()

        private fun grow(blockId: Long, x: Float, y: Float, right: Float, bottom: Float) {
            val key = blockId to current.index
            val v = extents[key]
            if (v == null) {
                extents[key] = floatArrayOf(x, y, right, bottom)
            } else {
                v[0] = min(v[0], x); v[1] = min(v[1], y)
                v[2] = max(v[2], right); v[3] = max(v[3], bottom)
            }
        }

        // -------------------------------------------------------------- paragraphs

        private fun paragraph(block: EdBlock.Text) {
            val style = block.style
            cursorY += style.spaceBeforePt

            val indent = style.indentLeftPt + listIndent(style)
            val availableWidth = page.contentWidthPt - indent
            val lines = measure(block.spans, style, availableWidth)
            val marker = markerFor(style)

            lines.forEachIndexed { i, line ->
                val lineHeight = lineHeightOf(line, style)
                ensureRoom(lineHeight)
                val topY = cursorY
                val baseAscDesc = line.ascent + line.descent
                val baselineY = topY + (lineHeight - baseAscDesc) / 2f + line.ascent

                val firstIndent = if (i == 0) style.firstLinePt else 0f
                var x = page.marginLeftPt + indent + firstIndent
                val extra = availableWidth - firstIndent - line.naturalWidth
                var gapPadding = 0f
                when (style.align) {
                    EdAlign.CENTER -> x += max(0f, extra) / 2f
                    EdAlign.RIGHT -> x += max(0f, extra)
                    EdAlign.JUSTIFY -> if (i < lines.size - 1 && extra > 0) {
                        val gaps = line.pieces.count { it.isSpace }
                        if (gaps > 0) gapPadding = extra / gaps
                    }
                    EdAlign.LEFT -> Unit
                }

                val runs = ArrayList<LaidRun>(line.pieces.size)
                for (piece in line.pieces) {
                    val advance = piece.width + if (piece.isSpace) gapPadding else 0f
                    if (piece.text.isNotEmpty()) {
                        runs.add(LaidRun(piece.text, x, advance, piece.span))
                    }
                    x += advance
                }

                val markerSpan = block.leadSpan
                val markerText = if (i == 0) marker else null
                val markerWidth = markerText?.let { metrics.width(it, markerSpan) } ?: 0f
                val markerX = page.marginLeftPt + style.indentLeftPt +
                    max(0f, listIndent(style) - markerWidth - 6f)

                current.lines.add(
                    LaidLine(
                        blockId = block.id,
                        lineIndex = i,
                        topY = topY,
                        height = lineHeight,
                        baselineY = baselineY,
                        runs = runs,
                        marker = markerText,
                        markerX = markerX,
                        markerSpan = if (markerText != null) markerSpan else null,
                    ),
                )
                grow(
                    block.id,
                    page.marginLeftPt + style.indentLeftPt,
                    topY,
                    page.widthPt - page.marginRightPt,
                    topY + lineHeight,
                )
                cursorY = topY + lineHeight
            }
            cursorY += style.spaceAfterPt
        }

        private fun listIndent(style: EdParaStyle): Float =
            if (style.list == EdList.NONE) 0f else 18f * (style.listLevel + 1)

        private fun markerFor(style: EdParaStyle): String? = when (style.list) {
            EdList.NONE -> null
            EdList.BULLET -> if (style.listLevel == 0) "•" else "–"
            EdList.NUMBER -> {
                val next = (listCounters[style.listLevel] ?: 0) + 1
                listCounters[style.listLevel] = next
                // Deeper levels restart when the parent advances.
                listCounters.keys.filter { it > style.listLevel }.forEach { listCounters.remove(it) }
                "$next."
            }
        }

        private fun lineHeightOf(line: MeasuredLine, style: EdParaStyle): Float =
            max((line.ascent + line.descent) * style.lineSpacing, 6f)

        /** Splits spans into words and wraps them to [availableWidth]. */
        private fun measure(
            spans: List<EdSpan>,
            style: EdParaStyle,
            availableWidth: Float,
        ): List<MeasuredLine> {
            val pieces = ArrayList<Piece>()
            for (span in spans) {
                if (span.text.isEmpty()) continue
                var start = 0
                val text = span.text
                while (start < text.length) {
                    val nl = text.indexOf('\n', start)
                    val chunk = if (nl < 0) text.substring(start) else text.substring(start, nl)
                    tokenize(chunk, span, pieces)
                    if (nl < 0) break
                    pieces.add(Piece("", span, 0f, isSpace = false, hardBreak = true))
                    start = nl + 1
                }
            }

            val fallback = spans.firstOrNull() ?: EdSpan("")
            if (pieces.isEmpty()) {
                return listOf(
                    MeasuredLine(emptyList(), metrics.ascent(fallback), metrics.descent(fallback)),
                )
            }

            val lines = ArrayList<MeasuredLine>()
            var currentPieces = ArrayList<Piece>()
            var width = style.firstLinePt

            fun flush() {
                val asc = currentPieces.maxOfOrNull { metrics.ascent(it.span) }
                    ?: metrics.ascent(fallback)
                val desc = currentPieces.maxOfOrNull { metrics.descent(it.span) }
                    ?: metrics.descent(fallback)
                lines.add(MeasuredLine(currentPieces, asc, desc))
                currentPieces = ArrayList()
                width = 0f
            }

            for (piece in pieces) {
                if (piece.hardBreak) { flush(); continue }
                if (width + piece.width > availableWidth && currentPieces.isNotEmpty()) {
                    flush()
                    // A line never begins with the space that caused the wrap.
                    if (piece.isSpace) continue
                }
                currentPieces.add(piece)
                width += piece.width
            }
            flush()
            return lines
        }

        private fun tokenize(text: String, span: EdSpan, out: MutableList<Piece>) {
            if (text.isEmpty()) return
            var i = 0
            while (i < text.length) {
                val space = text[i] == ' ' || text[i] == '\t'
                var j = i + 1
                while (j < text.length && (text[j] == ' ' || text[j] == '\t') == space) j++
                val token = text.substring(i, j)
                out.add(Piece(token, span, metrics.width(token, span), space))
                i = j
            }
        }

        // -------------------------------------------------------------- pictures

        private fun picture(block: EdBlock.Picture) {
            var w = block.widthPt
            var h = block.heightPt
            if (w <= 0f || h <= 0f) { w = page.contentWidthPt; h = page.contentWidthPt * 0.6f }
            if (w > page.contentWidthPt) {
                h *= page.contentWidthPt / w
                w = page.contentWidthPt
            }
            val maxHeight = page.contentHeightPt
            if (h > maxHeight) {
                w *= maxHeight / h
                h = maxHeight
            }
            ensureRoom(h)
            val x = when (block.align) {
                EdAlign.CENTER -> page.marginLeftPt + (page.contentWidthPt - w) / 2f
                EdAlign.RIGHT -> page.widthPt - page.marginRightPt - w
                else -> page.marginLeftPt
            }
            current.images.add(LaidImage(block.id, block.imageId, x, cursorY, w, h))
            grow(block.id, x, cursorY, x + w, cursorY + h)
            cursorY += h + 6f
        }

        // -------------------------------------------------------------- tables

        private fun table(block: EdBlock.Table) {
            val columns = block.columnCount
            if (columns == 0 || block.rows.isEmpty()) return
            val widths = columnWidths(block, columns)

            for (row in block.rows) {
                val cellHeights = row.mapIndexed { i, cell ->
                    measureCell(cell, widths.getOrElse(i) { page.contentWidthPt / columns })
                }
                val rowHeight = (cellHeights.maxOrNull() ?: 0f) + CELL_PADDING * 2
                ensureRoom(rowHeight)
                val top = cursorY
                var x = page.marginLeftPt
                row.forEachIndexed { i, cell ->
                    val w = widths.getOrElse(i) { page.contentWidthPt / columns }
                    border(x, top, w, rowHeight)
                    var y = top + CELL_PADDING
                    cell.blocks.forEach { paragraph ->
                        y = emitCellParagraph(
                            block.id, paragraph, x + CELL_PADDING, w - CELL_PADDING * 2, y,
                        )
                    }
                    x += w
                }
                grow(block.id, page.marginLeftPt, top, page.marginLeftPt + widths.sum(), top + rowHeight)
                cursorY = top + rowHeight
            }
            cursorY += TABLE_GAP
        }

        private fun columnWidths(block: EdBlock.Table, columns: Int): List<Float> {
            val declared = block.columnWidthsPt
            if (declared.size == columns && declared.sum() > 1f) {
                val scale = page.contentWidthPt / declared.sum()
                return declared.map { it * scale }
            }
            return List(columns) { page.contentWidthPt / columns }
        }

        private fun measureCell(cell: EdCell, width: Float): Float {
            var height = 0f
            cell.blocks.forEach { block ->
                val lines = measure(block.spans, block.style, width - CELL_PADDING * 2)
                height += lines.sumOf { lineHeightOf(it, block.style).toDouble() }.toFloat()
                height += block.style.spaceAfterPt
            }
            return max(height, 12f)
        }

        /** Cells never paginate on their own; the whole row moves instead. */
        private fun emitCellParagraph(
            tableId: Long,
            block: EdBlock.Text,
            originX: Float,
            availableWidth: Float,
            startY: Float,
        ): Float {
            var y = startY
            val lines = measure(block.spans, block.style, availableWidth)
            lines.forEachIndexed { i, line ->
                val h = lineHeightOf(line, block.style)
                val baselineY = y + (h - (line.ascent + line.descent)) / 2f + line.ascent
                var x = originX
                val extra = availableWidth - line.naturalWidth
                when (block.style.align) {
                    EdAlign.CENTER -> x += max(0f, extra) / 2f
                    EdAlign.RIGHT -> x += max(0f, extra)
                    else -> Unit
                }
                val runs = line.pieces.mapNotNull { piece ->
                    val run = if (piece.text.isEmpty()) null else LaidRun(piece.text, x, piece.width, piece.span)
                    x += piece.width
                    run
                }
                current.lines.add(
                    LaidLine(
                        blockId = block.id,
                        lineIndex = i,
                        topY = y,
                        height = h,
                        baselineY = baselineY,
                        runs = runs,
                    ),
                )
                grow(block.id, originX, y, originX + availableWidth, y + h)
                y += h
            }
            return y + block.style.spaceAfterPt
        }

        private fun border(x: Float, y: Float, w: Float, h: Float) {
            current.rules.add(LaidRule(x, y, w, BORDER, BORDER_COLOR))
            current.rules.add(LaidRule(x, y + h - BORDER, w, BORDER, BORDER_COLOR))
            current.rules.add(LaidRule(x, y, BORDER, h, BORDER_COLOR))
            current.rules.add(LaidRule(x + w - BORDER, y, BORDER, h, BORDER_COLOR))
        }
    }
}
