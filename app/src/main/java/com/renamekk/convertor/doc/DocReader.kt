package com.renamekk.convertor.doc

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import java.io.File
import java.nio.charset.Charset

sealed interface DocBlock {
    data class Para(val text: String) : DocBlock
    data class Table(val rows: List<List<String>>) : DocBlock
}

data class DocContent(
    val blocks: List<DocBlock>,
    val warnings: List<DocWarning>,
) {
    val plainText: String
        get() = buildString {
            blocks.forEach { block ->
                when (block) {
                    is DocBlock.Para -> appendLine(block.text)
                    is DocBlock.Table -> block.rows.forEach { appendLine(it.joinToString("\t")) }
                }
            }
        }
}

/**
 * Reader for Word 97-2003 binary documents.
 *
 * Text is extracted through the piece table, which is what makes Unicode and "fast saved"
 * documents come out in the right order — reading the WordDocument stream directly
 * produces scrambled text for any document Word has appended to.
 *
 * Macros are never executed: a VBA project is only noted so the user can be told about it.
 */
object DocReader {

    private const val FIB_IDENT = 0xA5EC

    private const val OFF_IDENT = 0
    private const val OFF_NFIB = 2
    private const val OFF_FLAGS = 0x000A

    /** FibRgLw97 starts at 64; ccpText is its fourth DWORD. */
    private const val OFF_CCP_TEXT = 64 + 12

    /** FibRgFcLcb97: fcClx / lcbClx. */
    private const val OFF_FC_CLX = 0x01A2
    private const val OFF_LCB_CLX = 0x01A6

    private const val CLXT_PRC = 0x01
    private const val CLXT_PCDT = 0x02

    // Word's special characters inside the text stream.
    private const val CH_PICTURE = ''
    private const val CH_FOOTNOTE = ''
    private const val CH_ANNOTATION = ''
    private const val CH_CELL_OR_ROW = ''
    private const val CH_DRAWN_OBJECT = ''
    private const val CH_LINE_BREAK = ''
    private const val CH_PAGE_BREAK = ''
    private const val CH_FIELD_BEGIN = ''
    private const val CH_FIELD_SEPARATOR = ''
    private const val CH_FIELD_END = ''
    private const val CH_NB_HYPHEN = ''
    private const val CH_OPTIONAL_HYPHEN = ''
    private const val CH_NBSP = ' '

    @Throws(DocError::class)
    fun read(file: File): DocContent = read(Cfb.read(file))

    @Throws(DocError::class)
    fun read(cfb: Cfb): DocContent {
        val warnings = LinkedHashSet<DocWarning>()

        if (cfb.entryNames.any { it.equals("Macros", true) || it.startsWith("_VBA_PROJECT", true) }) {
            warnings += DocWarning(
                DocWarning.Code.MACROS_STRIPPED,
                "the document contains macros; they are never executed and are not carried over",
            )
        }

        val wd = cfb.stream("WordDocument")
            ?: throw DocError.Corrupted("no WordDocument stream — this is not a Word document")
        if (wd.size < 512) throw DocError.Corrupted("the WordDocument stream is truncated")
        if (Cfb.u16(wd, OFF_IDENT) != FIB_IDENT) {
            throw DocError.Corrupted("unexpected Word file signature")
        }

        val nFib = Cfb.u16(wd, OFF_NFIB)
        if (nFib < 193) {
            throw DocError.UnsupportedFormat(
                "Word 6.0/95 document (nFib=$nFib); only Word 97-2003 .doc files are supported",
            )
        }

        val flags = Cfb.u16(wd, OFF_FLAGS)
        val tableName = if (flags and 0x0200 != 0) "1Table" else "0Table"
        val table = cfb.stream(tableName)
            ?: throw DocError.Corrupted("missing the $tableName stream")

        val fcClx = Cfb.i32(wd, OFF_FC_CLX)
        val lcbClx = Cfb.i32(wd, OFF_LCB_CLX)
        if (fcClx < 0 || lcbClx <= 0 || fcClx.toLong() + lcbClx > table.size) {
            throw DocError.Corrupted("the piece table is missing or out of range")
        }

        val ccpText = Cfb.i32(wd, OFF_CCP_TEXT).coerceAtLeast(0)
        val pieces = parsePieceTable(table, fcClx, lcbClx)
            ?: throw DocError.Corrupted("could not read the piece table")

        val text = StringBuilder()
        for (piece in pieces) {
            text.append(decodePiece(wd, piece))
            if (ccpText in 1..text.length) break
        }
        var content = text.toString()
        if (ccpText in 1 until content.length) content = content.substring(0, ccpText)

        if (content.any { it == CH_PICTURE || it == CH_DRAWN_OBJECT }) {
            warnings += DocWarning(
                DocWarning.Code.IMAGE_DROPPED,
                "the document contains pictures or drawing objects; these are not imported from the .doc format",
            )
        }
        warnings += DocWarning(
            DocWarning.Code.UNSUPPORTED_CONTENT,
            "character formatting from .doc (bold, italic, fonts, colours) is not imported; text, paragraphs and simple tables are",
        )

        return DocContent(buildBlocks(content), warnings.toList())
    }

    private data class Piece(val start: Int, val length: Int, val offset: Int, val compressed: Boolean)

    /**
     * The Clx is a run of optional property records followed by the piece descriptor table
     * (`Pcdt`), which lists where each stretch of text physically lives.
     */
    private fun parsePieceTable(table: ByteArray, fcClx: Int, lcbClx: Int): List<Piece>? {
        var offset = fcClx
        val end = fcClx + lcbClx
        while (offset < end && offset < table.size) {
            when (table[offset].toInt() and 0xFF) {
                CLXT_PRC -> {
                    val cb = Cfb.u16(table, offset + 1)
                    offset += 3 + cb
                }
                CLXT_PCDT -> {
                    val lcb = Cfb.i32(table, offset + 1)
                    val base = offset + 5
                    if (lcb <= 4 || base.toLong() + lcb > table.size) return null
                    val count = (lcb - 4) / 12
                    if (count <= 0) return null
                    val cpBase = base
                    val pcdBase = base + (count + 1) * 4
                    val pieces = ArrayList<Piece>(count)
                    for (i in 0 until count) {
                        val cpStart = Cfb.i32(table, cpBase + i * 4)
                        val cpEnd = Cfb.i32(table, cpBase + (i + 1) * 4)
                        val fc = Cfb.i32(table, pcdBase + i * 8 + 2)
                        val compressed = (fc and 0x40000000) != 0
                        val dataOffset = if (compressed) (fc and 0x3FFFFFFF) / 2 else (fc and 0x3FFFFFFF)
                        pieces.add(Piece(cpStart, (cpEnd - cpStart).coerceAtLeast(0), dataOffset, compressed))
                    }
                    return pieces
                }
                else -> return null
            }
        }
        return null
    }

    private fun decodePiece(wd: ByteArray, piece: Piece): String {
        if (piece.length <= 0 || piece.offset < 0) return ""
        return if (piece.compressed) {
            val end = (piece.offset.toLong() + piece.length).coerceAtMost(wd.size.toLong()).toInt()
            if (piece.offset >= end) return ""
            // Compressed pieces are 8-bit. Word 97+ writes them in Windows-1252 and
            // switches the whole piece to UTF-16 as soon as one character does not fit,
            // which is why Russian text arrives through the uncompressed branch.
            String(wd.copyOfRange(piece.offset, end), CP1252)
        } else {
            val end = (piece.offset.toLong() + piece.length * 2L).coerceAtMost(wd.size.toLong()).toInt()
            if (piece.offset >= end) return ""
            String(wd.copyOfRange(piece.offset, end), Charsets.UTF_16LE)
        }
    }

    /**
     * Splits the character stream into paragraphs and tables.
     *
     * Word ends each table cell with 0x07 and each row with a further, empty 0x07
     * paragraph; that empty segment is what separates the rows here. Deeply nested or
     * merged-cell tables are approximated.
     */
    private fun buildBlocks(text: String): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val buffer = StringBuilder()
        var cells = ArrayList<String>()
        var rows = ArrayList<List<String>>()
        var skippingFieldCode = false

        fun flushTable() {
            if (rows.isNotEmpty()) {
                blocks.add(DocBlock.Table(rows))
                rows = ArrayList()
            }
        }

        fun flushParagraph() {
            val value = buffer.toString().trim()
            buffer.setLength(0)
            if (cells.isNotEmpty()) {
                rows.add(cells)
                cells = ArrayList()
            }
            flushTable()
            blocks.add(DocBlock.Para(value))
        }

        for (ch in text) {
            when (ch) {
                CH_FIELD_BEGIN -> skippingFieldCode = true
                CH_FIELD_SEPARATOR, CH_FIELD_END -> skippingFieldCode = false
                '\r' -> flushParagraph()
                CH_CELL_OR_ROW ->
                    if (buffer.isEmpty() && cells.isNotEmpty()) {
                        rows.add(cells)
                        cells = ArrayList()
                    } else {
                        cells.add(buffer.toString().trim())
                        buffer.setLength(0)
                    }
                CH_PAGE_BREAK -> flushParagraph()
                CH_LINE_BREAK -> buffer.append('\n')
                CH_NB_HYPHEN -> buffer.append('‑')
                CH_NBSP -> buffer.append(' ')
                CH_OPTIONAL_HYPHEN, CH_PICTURE, CH_FOOTNOTE, CH_ANNOTATION, CH_DRAWN_OBJECT -> Unit
                else -> if (!skippingFieldCode && (ch == '\t' || ch.code >= 0x20)) buffer.append(ch)
            }
        }
        if (cells.isNotEmpty()) rows.add(cells)
        flushTable()
        if (buffer.isNotEmpty()) blocks.add(DocBlock.Para(buffer.toString().trim()))

        while (blocks.isNotEmpty()) {
            val last = blocks.last()
            if (last is DocBlock.Para && last.text.isBlank()) blocks.removeAt(blocks.size - 1) else break
        }
        return blocks
    }

    private val CP1252: Charset = runCatching { Charset.forName("windows-1252") }
        .getOrElse { Charsets.ISO_8859_1 }
}
