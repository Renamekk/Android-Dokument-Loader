package com.renamekk.convertor.editor

import java.util.concurrent.atomic.AtomicLong

/**
 * The format-neutral document the editor works on.
 *
 * This is the answer to "one editor for every format". A DOCX file, a brand-new PDF and
 * an existing PDF that the user asked to make editable all become an [EditorDoc]; the
 * editing UI, the toolbar, the block selection and the page renderer only ever see this
 * model. Saving converts it back to whichever format the document is bound to.
 *
 * Deliberately *not* a DOCX DOM: a PDF has no `w:p` elements to hang edits on, and forcing
 * one through a real .docx file on disk would mean two lossy conversions per keystroke.
 * The model carries only what the editor can actually manipulate and render, which keeps
 * the round-trip honest — anything it cannot represent is reported as a warning instead of
 * silently disappearing.
 *
 * Units are PostScript points throughout (1 pt = 1/72"), with the origin at the top-left
 * of a page. The same numbers drive the on-screen canvas and the PDF writer, so what the
 * user sees while editing is what lands in the file.
 */

enum class EdAlign { LEFT, CENTER, RIGHT, JUSTIFY }

enum class EdList { NONE, BULLET, NUMBER }

enum class EdFont { SANS, SERIF, MONO }

/** A run of characters that share one appearance. */
data class EdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val sizePt: Float = 11f,
    val colorArgb: Int = BLACK,
    val family: EdFont = EdFont.SANS,
) {
    fun sameStyleAs(other: EdSpan): Boolean =
        bold == other.bold && italic == other.italic && underline == other.underline &&
            strike == other.strike && sizePt == other.sizePt && colorArgb == other.colorArgb &&
            family == other.family

    companion object {
        const val BLACK: Int = 0xFF000000.toInt()
    }
}

data class EdParaStyle(
    val align: EdAlign = EdAlign.LEFT,
    val list: EdList = EdList.NONE,
    val listLevel: Int = 0,
    /** 1..6 for headings, null for body text. */
    val headingLevel: Int? = null,
    val indentLeftPt: Float = 0f,
    val firstLinePt: Float = 0f,
    val spaceBeforePt: Float = 0f,
    val spaceAfterPt: Float = 6f,
    val lineSpacing: Float = 1.2f,
)

private val nextId = AtomicLong(1)

fun newBlockId(): Long = nextId.getAndIncrement()

sealed interface EdBlock {
    val id: Long

    /** A logical paragraph: the unit the user selects, edits and formats. */
    data class Text(
        override val id: Long = newBlockId(),
        val spans: List<EdSpan>,
        val style: EdParaStyle = EdParaStyle(),
        /**
         * Where this block sat on the source PDF page. Present only in
         * [EdLayoutMode.FIXED] documents, where it is also the position the block is drawn
         * at, which is how a converted PDF keeps its original layout.
         */
        val origin: EdOrigin? = null,
        /**
         * Index of the `w:p` this block was read from, or -1 for a block the user added.
         * Saving a DOCX writes back into that exact element, so styles, numbering and
         * everything else the model does not describe survive the round-trip.
         */
        val anchor: Int = -1,
    ) : EdBlock {
        val text: String get() = spans.joinToString("") { it.text }

        /** The appearance a newly typed character inherits. */
        val leadSpan: EdSpan get() = spans.firstOrNull() ?: EdSpan("")
    }

    data class Picture(
        override val id: Long = newBlockId(),
        val imageId: String,
        val widthPt: Float,
        val heightPt: Float,
        val align: EdAlign = EdAlign.LEFT,
        val origin: EdOrigin? = null,
        val anchor: Int = -1,
    ) : EdBlock

    data class Table(
        override val id: Long = newBlockId(),
        val rows: List<List<EdCell>>,
        val columnWidthsPt: List<Float> = emptyList(),
        val anchor: Int = -1,
    ) : EdBlock {
        val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
    }

    /** An explicit page break the user inserted. */
    data class PageBreak(override val id: Long = newBlockId()) : EdBlock
}

data class EdCell(val blocks: List<EdBlock.Text>) {
    val plainText: String get() = blocks.joinToString("\n") { it.text }
}

/** Provenance of a block imported from a PDF page. */
data class EdOrigin(
    val pageIndex: Int,
    val xPt: Float,
    val yPt: Float,
    val widthPt: Float,
    val heightPt: Float,
)

data class EdPageSetup(
    val widthPt: Float = 595.3f,
    val heightPt: Float = 841.9f,
    val marginLeftPt: Float = 56.7f,
    val marginTopPt: Float = 56.7f,
    val marginRightPt: Float = 42.5f,
    val marginBottomPt: Float = 56.7f,
) {
    val contentWidthPt: Float get() = widthPt - marginLeftPt - marginRightPt
    val contentHeightPt: Float get() = heightPt - marginTopPt - marginBottomPt
}

/**
 * How faithfully the document can be written back.
 *
 * A DOCX opened as a DOCX round-trips through its own DOM and keeps everything the model
 * does not know about. A PDF that was converted to blocks is re-laid-out from scratch, so
 * the user is told up front that the result is a rebuilt document rather than a patched
 * original.
 */
enum class EdFidelity {
    /** Edits are applied to the original file structure. */
    STRUCTURAL,

    /** The document is rebuilt from the block model on save. */
    REBUILT,
}

/**
 * How blocks find their place on a page.
 *
 * [FLOW] is a word processor: paragraphs follow one another and pages are created as
 * needed. That is what a DOCX and a brand-new PDF want.
 *
 * [FIXED] keeps every block where it was on the page it came from. A PDF made editable
 * uses this, which is why its layout survives: the editor is not re-flowing the document,
 * it is letting the user retype the text inside boxes that are already in the right place.
 */
enum class EdLayoutMode { FLOW, FIXED }

data class EditorDoc(
    val page: EdPageSetup = EdPageSetup(),
    val blocks: List<EdBlock> = listOf(EdBlock.Text(spans = listOf(EdSpan("")))),
    val images: Map<String, ByteArray> = emptyMap(),
    val fidelity: EdFidelity = EdFidelity.REBUILT,
    val layout: EdLayoutMode = EdLayoutMode.FLOW,
    /** Per-page geometry for [EdLayoutMode.FIXED]; PDF pages are not all the same size. */
    val pageSizes: List<EdPageSetup> = emptyList(),
) {
    /**
     * Finds a block anywhere in the document, including inside table cells.
     *
     * Cell paragraphs are laid out and hit-tested like any other block, so they have to be
     * addressable like any other block too — otherwise tapping a table cell would select
     * something the editor then refuses to act on, which is exactly the kind of dead
     * control this app is not supposed to have.
     */
    fun blockAt(id: Long): EdBlock? {
        blocks.firstOrNull { it.id == id }?.let { return it }
        for (block in blocks) {
            if (block !is EdBlock.Table) continue
            for (row in block.rows) {
                for (cell in row) {
                    cell.blocks.firstOrNull { it.id == id }?.let { return it }
                }
            }
        }
        return null
    }

    /** Every editable paragraph, cells included, in reading order. */
    fun allTextBlocks(): List<EdBlock.Text> = buildList {
        blocks.forEach { block ->
            when (block) {
                is EdBlock.Text -> add(block)
                is EdBlock.Table -> block.rows.forEach { row ->
                    row.forEach { cell -> addAll(cell.blocks) }
                }
                else -> Unit
            }
        }
    }

    fun indexOf(id: Long): Int = blocks.indexOfFirst { it.id == id }

    fun replace(id: Long, block: EdBlock): EditorDoc {
        val i = indexOf(id)
        if (i >= 0) return copy(blocks = blocks.toMutableList().also { it[i] = block })
        if (block !is EdBlock.Text) return this
        return replaceInTables(id, block)
    }

    private fun replaceInTables(id: Long, replacement: EdBlock.Text): EditorDoc {
        var changed = false
        val updated = blocks.map { block ->
            if (block !is EdBlock.Table) return@map block
            var touched = false
            val rows = block.rows.map { row ->
                row.map { cell ->
                    if (cell.blocks.none { it.id == id }) {
                        cell
                    } else {
                        touched = true
                        EdCell(cell.blocks.map { if (it.id == id) replacement else it })
                    }
                }
            }
            if (touched) { changed = true; block.copy(rows = rows) } else block
        }
        return if (changed) copy(blocks = updated) else this
    }

    fun insertAfter(id: Long?, block: EdBlock): EditorDoc {
        val i = if (id == null) blocks.size - 1 else indexOf(id)
        val at = if (i < 0) blocks.size else i + 1
        return copy(blocks = blocks.toMutableList().also { it.add(at, block) })
    }

    fun remove(id: Long): EditorDoc {
        if (indexOf(id) < 0) {
            // A paragraph inside a table cell is emptied rather than removed: a cell with
            // no paragraph at all is not a valid table.
            val nested = blockAt(id) as? EdBlock.Text ?: return this
            return replace(id, nested.copy(spans = listOf(nested.leadSpan.copy(text = ""))))
        }
        val remaining = blocks.filterNot { it.id == id }
        // A document always has somewhere to type.
        return copy(
            blocks = remaining.ifEmpty { listOf(EdBlock.Text(spans = listOf(EdSpan("")))) },
        )
    }

    fun withImage(id: String, bytes: ByteArray): EditorDoc =
        copy(images = images + (id to bytes))

    val plainText: String
        get() = buildString {
            blocks.forEach { block ->
                when (block) {
                    is EdBlock.Text -> appendLine(block.text)
                    is EdBlock.Table -> block.rows.forEach { row ->
                        appendLine(row.joinToString("\t") { it.plainText })
                    }
                    is EdBlock.Picture -> appendLine("[изображение]")
                    is EdBlock.PageBreak -> appendLine()
                }
            }
        }
}

// ---------------------------------------------------------------- span helpers

/** Applies [transform] to every span, dropping empties but never leaving a block blank. */
fun List<EdSpan>.mapStyle(transform: (EdSpan) -> EdSpan): List<EdSpan> {
    val out = map(transform)
    return out.ifEmpty { listOf(EdSpan("")) }
}

/** Replaces the visible text of a block, keeping the first span's appearance. */
fun EdBlock.Text.withText(text: String): EdBlock.Text {
    if (spans.size == 1) return copy(spans = listOf(spans[0].copy(text = text)))
    val lead = leadSpan
    return copy(spans = listOf(lead.copy(text = text)))
}

/** Merges neighbouring spans that look identical; keeps the model small after edits. */
fun List<EdSpan>.coalesce(): List<EdSpan> {
    if (size < 2) return this
    val out = ArrayList<EdSpan>(size)
    for (span in this) {
        val last = out.lastOrNull()
        if (last != null && last.sameStyleAs(span)) {
            out[out.size - 1] = last.copy(text = last.text + span.text)
        } else {
            out.add(span)
        }
    }
    return out.filter { it.text.isNotEmpty() }.ifEmpty { listOf(this.first().copy(text = "")) }
}
