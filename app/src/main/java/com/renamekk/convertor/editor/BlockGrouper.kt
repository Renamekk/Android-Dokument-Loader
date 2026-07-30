package com.renamekk.convertor.editor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One word as it appears on a page, in editor coordinates (points, origin top-left).
 *
 * Both sources of PDF text produce these: the content stream of a digital PDF and the
 * OCR engine on a scanned one. Everything downstream — line building, paragraph
 * detection, block boxes — is then shared, so a scan and a born-digital file end up with
 * the same kind of editable paragraphs.
 */
data class RawWord(
    val text: String,
    val x0: Float,
    val x1: Float,
    val top: Float,
    val bottom: Float,
    val sizePt: Float,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val family: EdFont = EdFont.SANS,
    val colorArgb: Int = EdSpan.BLACK,
) {
    val centerY: Float get() = (top + bottom) / 2f
    val height: Float get() = bottom - top
}

/**
 * Turns loose words into logical paragraphs.
 *
 * This is the heart of "edit by blocks, not by words". A PDF has no paragraphs — only
 * positioned glyphs — so they have to be inferred. Words are clustered into lines by
 * their vertical centre, then lines are joined into a paragraph while they keep the same
 * left edge, the same text size, a normal line gap and a horizontal overlap. The overlap
 * test is what stops two newspaper-style columns from being stitched into one paragraph,
 * and the "previous line ended short" test is what correctly ends a paragraph at its last,
 * partly filled line.
 */
object BlockGrouper {

    /**
     * Baseline-to-baseline step, in ems, above which a line starts a new paragraph.
     *
     * Body text is normally set at 1.15–1.3 em of leading, so anything approaching 1.6 em
     * is paragraph spacing rather than line spacing. Measuring the *step* rather than the
     * white gap between glyph boxes is what makes this reliable: the gap depends on how
     * tall the particular glyphs happen to be, the step does not.
     */
    private const val PARAGRAPH_STEP_EM = 1.55f

    /** Once a block has a rhythm of its own, a line that breaks it starts a paragraph. */
    private const val PARAGRAPH_STEP_RATIO = 1.35f
    private const val LEFT_EDGE_TOLERANCE = 0.9f
    private const val OVERLAP_MIN = 0.35f

    class Line(val words: List<RawWord>) {
        val top = words.minOf { it.top }
        val bottom = words.maxOf { it.bottom }
        val x0 = words.minOf { it.x0 }
        val x1 = words.maxOf { it.x1 }
        val sizePt = words.map { it.sizePt }.sorted().let { it[it.size / 2] }
        val centerY get() = (top + bottom) / 2f
    }

    /** A horizontal gap this many text-heights wide is a column boundary, not a space. */
    private const val COLUMN_GAP_FACTOR = 3.5f

    fun buildLines(words: List<RawWord>): List<Line> {
        if (words.isEmpty()) return emptyList()
        val sorted = words.sortedWith(compareBy({ it.centerY }, { it.x0 }))
        val rows = ArrayList<MutableList<RawWord>>()
        var current = mutableListOf(sorted.first())
        var currentCenter = sorted.first().centerY
        var currentHeight = max(sorted.first().height, 1f)

        for (word in sorted.drop(1)) {
            val tolerance = max(currentHeight, word.height) * 0.55f
            if (abs(word.centerY - currentCenter) <= tolerance) {
                current.add(word)
                // Running average keeps a line stable when glyph heights differ slightly.
                currentCenter = current.sumOf { it.centerY.toDouble() }.toFloat() / current.size
                currentHeight = max(currentHeight, word.height)
            } else {
                rows.add(current)
                current = mutableListOf(word)
                currentCenter = word.centerY
                currentHeight = max(word.height, 1f)
            }
        }
        rows.add(current)

        // Words that merely share a baseline are not necessarily one line: two columns of
        // a page sit at the same height. Splitting on a wide horizontal gap is what keeps
        // the left and right column from being stitched into a single paragraph.
        return rows.flatMap { row -> splitColumns(row.sortedBy { it.x0 }) }
    }

    private fun splitColumns(row: List<RawWord>): List<Line> {
        if (row.size < 2) return listOf(Line(row))
        val out = ArrayList<Line>()
        var segment = mutableListOf(row.first())
        for (i in 1 until row.size) {
            val previous = row[i - 1]
            val word = row[i]
            val gap = word.x0 - previous.x1
            val reference = max(max(previous.sizePt, word.sizePt), 1f)
            if (gap > reference * COLUMN_GAP_FACTOR) {
                out.add(Line(segment))
                segment = mutableListOf(word)
            } else {
                segment.add(word)
            }
        }
        out.add(Line(segment))
        return out
    }

    fun group(lines: List<Line>, pageIndex: Int): List<EdBlock.Text> {
        if (lines.isEmpty()) return emptyList()
        val ordered = lines.sortedBy { it.top }
        val paragraphs = ArrayList<MutableList<Line>>()
        var current = mutableListOf(ordered.first())

        for (i in 1 until ordered.size) {
            val previous = ordered[i - 1]
            val line = ordered[i]
            if (startsNewParagraph(current, previous, line)) {
                paragraphs.add(current)
                current = mutableListOf(line)
            } else {
                current.add(line)
            }
        }
        paragraphs.add(current)

        return paragraphs.mapNotNull { toBlock(it, pageIndex) }
    }

    private fun startsNewParagraph(current: List<Line>, previous: Line, line: Line): Boolean {
        // Different column, or nothing above this line at all.
        if (horizontalOverlap(previous, line) < OVERLAP_MIN) return true

        val reference = max(previous.sizePt, line.sizePt).coerceAtLeast(1f)
        val step = line.top - previous.top
        val established = medianStep(current)
        val limit = if (established != null) {
            max(established * PARAGRAPH_STEP_RATIO, reference * 1.25f)
        } else {
            reference * PARAGRAPH_STEP_EM
        }
        if (step > limit) return true

        // A heading is a different size from the body text around it.
        if (abs(line.sizePt - previous.sizePt) > reference * 0.22f) return true

        val blockLeft = current.minOf { it.x0 }
        val blockRight = current.maxOf { it.x1 }

        // A new left edge that is not a first-line indent.
        val leftShift = line.x0 - blockLeft
        if (leftShift < -reference * LEFT_EDGE_TOLERANCE) return true
        if (leftShift > reference * 2.2f) return true

        // The previous line stopped well short of the right edge: it ended the paragraph.
        if (previous.x1 < blockRight - reference * 2.5f && current.size > 0) return true

        return false
    }

    /** The rhythm a block has settled into, or null while it is still one line. */
    private fun medianStep(lines: List<Line>): Float? {
        if (lines.size < 2) return null
        val steps = lines.zipWithNext { a, b -> b.top - a.top }.sorted()
        return steps[steps.size / 2].takeIf { it > 0.5f }
    }

    private fun horizontalOverlap(a: Line, b: Line): Float {
        val left = max(a.x0, b.x0)
        val right = min(a.x1, b.x1)
        val overlap = right - left
        if (overlap <= 0f) return 0f
        val shortest = min(a.x1 - a.x0, b.x1 - b.x0).coerceAtLeast(1f)
        return overlap / shortest
    }

    private fun toBlock(lines: List<Line>, pageIndex: Int): EdBlock.Text? {
        val words = lines.flatMap { it.words }
        if (words.isEmpty()) return null
        val text = lines.joinToString("\n") { line -> renderLine(line) }
        if (text.isBlank()) return null

        val x0 = lines.minOf { it.x0 }
        val x1 = lines.maxOf { it.x1 }
        val top = lines.minOf { it.top }
        val bottom = lines.maxOf { it.bottom }
        val dominant = words.groupBy { StyleKey(it.bold, it.italic, it.family, it.colorArgb) }
            .maxByOrNull { entry -> entry.value.sumOf { it.text.length } }!!
            .key
        val sizePt = words.map { it.sizePt }.sorted().let { it[it.size / 2] }

        // Line spacing measured from the page keeps a converted paragraph the same height.
        // Reproduce the leading the page actually used, so a converted paragraph keeps its
        // height. The upper bound is generous on purpose: clamping it too tightly used to
        // squeeze widely spaced lines together the moment they were grouped.
        val spacing = if (lines.size > 1) {
            val steps = lines.zipWithNext { a, b -> b.top - a.top }
            (steps.average().toFloat() / sizePt.coerceAtLeast(1f)).coerceIn(0.9f, 4f)
        } else {
            1.15f
        }

        return EdBlock.Text(
            spans = listOf(
                EdSpan(
                    text = text,
                    bold = dominant.bold,
                    italic = dominant.italic,
                    sizePt = sizePt,
                    colorArgb = dominant.colorArgb,
                    family = dominant.family,
                ),
            ),
            style = EdParaStyle(
                align = EdAlign.LEFT,
                spaceBeforePt = 0f,
                spaceAfterPt = 0f,
                lineSpacing = spacing,
            ),
            origin = EdOrigin(
                pageIndex = pageIndex,
                xPt = x0,
                yPt = top,
                // A little slack so re-wrapped text does not lose its last word.
                widthPt = (x1 - x0) + 1.5f,
                heightPt = bottom - top,
            ),
        )
    }

    /** Joins the words of one line, inserting a space wherever the gap warrants one. */
    private fun renderLine(line: Line): String = buildString {
        var previous: RawWord? = null
        for (word in line.words) {
            val last = previous
            if (last != null) {
                val gap = word.x0 - last.x1
                if (gap > word.sizePt * 0.18f) append(' ')
            }
            append(word.text)
            previous = word
        }
    }

    private data class StyleKey(
        val bold: Boolean,
        val italic: Boolean,
        val family: EdFont,
        val colorArgb: Int,
    )
}
