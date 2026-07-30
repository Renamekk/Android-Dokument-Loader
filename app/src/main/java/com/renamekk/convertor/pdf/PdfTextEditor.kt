package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import java.io.ByteArrayOutputStream

data class TextEditOutcome(
    val replacements: Int,
    val warnings: List<DocWarning>,
)

/**
 * Rewrites the text-showing operators of a page so that edits become part of the
 * document's real text content.
 *
 * What this deliberately does NOT do: paint a white rectangle over the old text and draw
 * new text on top. Removed glyphs are removed from the content stream, so they cannot be
 * recovered by text extraction, and replacement glyphs are shown by a real font with a
 * ToUnicode mapping, so they are searchable, copyable and correct for Cyrillic.
 */
object PdfTextEditor {

    /**
     * Replaces every occurrence of [needle] with [replacement] on [page].
     *
     * Occurrences are processed from the end of the page backwards, which keeps the token
     * indices of the earlier occurrences valid while the stream is being spliced.
     */
    @Throws(DocError::class)
    fun replaceOnPage(
        doc: PDDocument,
        page: PDPage,
        needle: String,
        replacement: String,
        fonts: FontLibrary,
        ignoreCase: Boolean = false,
    ): TextEditOutcome {
        if (needle.isEmpty()) return TextEditOutcome(0, emptyList())
        val index = PdfTextIndex.build(page)
        val matches = index.findAll(needle, ignoreCase)
        if (matches.isEmpty()) return TextEditOutcome(0, emptyList())

        val warnings = LinkedHashSet<DocWarning>()
        var applied = 0
        for (match in matches.sortedByDescending { it.first }) {
            val outcome = applyEdit(doc, index, match.first, match.last + 1, replacement, fonts)
            warnings += outcome.warnings
            if (outcome.replacements > 0) applied++
        }
        if (applied > 0) writeBack(doc, page, index.tokens)
        return TextEditOutcome(applied, warnings.toList())
    }

    /** Replaces one already-located range. The caller must rebuild the index afterwards. */
    @Throws(DocError::class)
    fun replaceRange(
        doc: PDDocument,
        page: PDPage,
        index: PdfTextIndex,
        startText: Int,
        endText: Int,
        replacement: String,
        fonts: FontLibrary,
    ): TextEditOutcome {
        val outcome = applyEdit(doc, index, startText, endText, replacement, fonts)
        if (outcome.replacements > 0) writeBack(doc, page, index.tokens)
        return outcome
    }

    fun writeBack(doc: PDDocument, page: PDPage, tokens: List<Any>) {
        val stream = PDStream(doc)
        stream.createOutputStream(COSName.FLATE_DECODE).use { out ->
            ContentStreamWriter(out).writeTokens(tokens)
        }
        page.setContents(stream)
    }

    // ---------------------------------------------------------------- internals

    private sealed interface Item {
        class Str(var bytes: ByteArray, val arrayIndex: Int) : Item
        class Num(val value: Float) : Item
    }

    private fun applyEdit(
        doc: PDDocument,
        index: PdfTextIndex,
        startText: Int,
        endText: Int,
        replacement: String,
        fonts: FontLibrary,
    ): TextEditOutcome {
        val refs = index.refsIn(startText, endText)
        if (refs.isEmpty()) {
            throw DocError.EditNotPossible(
                "the selected text is not backed by editable glyphs (it may be an image, a vector outline, or drawn inside a form)",
            )
        }
        val warnings = mutableListOf<DocWarning>()
        val anchor = refs.first()
        val anchorOp = index.showOps[anchor.showOpIndex]
        val anchorFontSize = anchorOp.fontSize.takeIf { it != 0f } ?: anchor.fontSize

        // Which font will draw the replacement?
        var newFontKey: COSName? = null
        var encoded: ByteArray? = null
        var newAdvanceMille = 0f

        if (replacement.isNotEmpty()) {
            val candidates = refs.map { index.showOps[it.showOpIndex] }
                .mapNotNull { it.font }
                .distinct()
            val reusable = candidates.firstNotNullOfOrNull { font ->
                val coder = FontCoder.of(font)
                coder.encode(replacement)?.let { bytes -> Triple(font, bytes, coder) }
            }
            if (reusable != null && reusable.first === anchorOp.font) {
                // Best case: the document's own font already contains every glyph we need.
                encoded = reusable.second
                newAdvanceMille = reusable.third.widthOfMille(replacement) ?: 0f
            } else {
                val substitute = embedSubstitute(doc, index.page, anchorOp.font, fonts)
                newFontKey = substitute.first
                encoded = try {
                    fonts.encode(doc, substitute.second, replacement)
                } catch (e: Exception) {
                    throw DocError.EditNotPossible("cannot encode the replacement text: ${e.message}")
                }
                newAdvanceMille = try {
                    substitute.second.getStringWidth(replacement)
                } catch (e: Exception) {
                    0f
                }
                warnings += DocWarning(
                    DocWarning.Code.FONT_SUBSTITUTED,
                    "the original font does not contain all required characters; PT Sans/PT Serif was embedded for the new text",
                )
            }
        }

        val removedAdvance = refs.sumOf { (it.widthMille / 1000.0 * it.fontSize) }.toFloat()
        val newAdvance = newAdvanceMille / 1000f * anchorFontSize
        // TJ numbers subtract displacement: dx = -n/1000 * fontSize.
        val compensation = if (anchorFontSize > 0f) {
            (newAdvance - removedAdvance) * 1000f / anchorFontSize
        } else {
            0f
        }

        val byOp = refs.groupBy { it.showOpIndex }
        // Splice later operators first so earlier token indices stay valid.
        val opIndices = byOp.keys.sortedByDescending { index.showOps[it].operatorIndex }

        for (opIndex in opIndices) {
            val op = index.showOps[opIndex]
            val deletions = byOp.getValue(opIndex)
            val isAnchorOp = opIndex == anchor.showOpIndex
            val replacementTokens = rebuildShowOp(
                index = index,
                op = op,
                deletions = deletions,
                insertAt = if (isAnchorOp) anchor else null,
                insertBytes = if (isAnchorOp) encoded else null,
                insertFontKey = if (isAnchorOp) newFontKey else null,
                compensation = if (isAnchorOp) compensation else 0f,
            )
            val from = op.firstOperandIndex
            val to = op.operatorIndex
            for (i in to downTo from) index.tokens.removeAt(i)
            index.tokens.addAll(from, replacementTokens)
        }

        return TextEditOutcome(1, warnings)
    }

    /** Adds a Cyrillic-capable font to the page resources and returns its resource name. */
    private fun embedSubstitute(
        doc: PDDocument,
        page: PDPage,
        original: PDFont?,
        fonts: FontLibrary,
    ): Pair<COSName, com.tom_roush.pdfbox.pdmodel.font.PDType0Font> {
        val family = fonts.resolveFamily(original?.name)
        val font = fonts.embed(
            doc,
            family,
            bold = FontCoder.looksBold(original),
            italic = FontCoder.looksItalic(original),
            // We write the show-text tokens ourselves, so PDFBox must not renumber CIDs.
            subset = false,
        )
        val resources = page.resources
            ?: throw DocError.EditNotPossible("page has no resource dictionary")
        // Reuse the resource entry if this font is already registered on the page.
        val existing = resources.fontNames?.firstOrNull { name ->
            runCatching { resources.getFont(name) === font }.getOrDefault(false)
        }
        return (existing ?: resources.add(font)) to font
    }

    /**
     * Produces the token sequence that replaces one show operator, with the matched bytes
     * removed and (optionally) the replacement bytes inserted at the anchor position.
     */
    private fun rebuildShowOp(
        index: PdfTextIndex,
        op: PdfShowOp,
        deletions: List<PdfCharRef>,
        insertAt: PdfCharRef?,
        insertBytes: ByteArray?,
        insertFontKey: COSName?,
        compensation: Float,
    ): List<Any> {
        val tokens = index.tokens
        val items = readItems(tokens, op)

        // Byte ranges to delete, grouped per string item.
        val deletionsByArrayIndex = deletions.groupBy { it.arrayIndex }

        var insertionItemPos = -1
        var insertionByteOffset = 0

        val rebuilt = ArrayList<Item>(items.size + 2)
        for ((pos, item) in items.withIndex()) {
            when (item) {
                is Item.Num -> rebuilt.add(item)
                is Item.Str -> {
                    val dels = deletionsByArrayIndex[item.arrayIndex].orEmpty()
                        .sortedBy { it.byteStart }
                    if (insertAt != null && insertAt.arrayIndex == item.arrayIndex) {
                        insertionItemPos = rebuilt.size
                        insertionByteOffset = countKeptBefore(item.bytes.size, dels, insertAt.byteStart)
                    }
                    val kept = removeRanges(item.bytes, dels)
                    rebuilt.add(Item.Str(kept, item.arrayIndex))
                }
            }
        }

        val out = ArrayList<Any>()
        // Preserve the line-positioning side effects of ' and ".
        when (op.name) {
            "'" -> out.add(Operator.getOperator("T*"))
            "\"" -> {
                val aw = (tokens.getOrNull(op.firstOperandIndex) as? COSNumber)?.floatValue() ?: 0f
                val ac = (tokens.getOrNull(op.firstOperandIndex + 1) as? COSNumber)?.floatValue() ?: 0f
                out.add(COSFloat(aw)); out.add(Operator.getOperator("Tw"))
                out.add(COSFloat(ac)); out.add(Operator.getOperator("Tc"))
                out.add(Operator.getOperator("T*"))
            }
        }

        if (insertBytes == null || insertFontKey == null) {
            // Same font (or pure deletion): a single TJ carries everything.
            val array = COSArray()
            for ((pos, item) in rebuilt.withIndex()) {
                if (pos == insertionItemPos && insertBytes != null) {
                    val str = item as Item.Str
                    val head = str.bytes.copyOfRange(0, insertionByteOffset)
                    val tail = str.bytes.copyOfRange(insertionByteOffset, str.bytes.size)
                    if (head.isNotEmpty()) array.add(COSString(head))
                    array.add(COSString(insertBytes))
                    if (kotlin.math.abs(compensation) > 0.5f) array.add(COSFloat(compensation))
                    if (tail.isNotEmpty()) array.add(COSString(tail))
                } else {
                    appendItem(array, item)
                }
            }
            if (insertionItemPos < 0 && kotlin.math.abs(compensation) > 0.5f) {
                array.add(COSFloat(compensation))
            }
            if (array.size() == 0) return emptyList()
            out.add(array)
            out.add(Operator.getOperator("TJ"))
            return out
        }

        // The replacement needs a different font, so the operator is split in three.
        val before = COSArray()
        val after = COSArray()
        for ((pos, item) in rebuilt.withIndex()) {
            when {
                pos < insertionItemPos -> appendItem(before, item)
                pos > insertionItemPos -> appendItem(after, item)
                else -> {
                    val str = item as Item.Str
                    val head = str.bytes.copyOfRange(0, insertionByteOffset)
                    val tail = str.bytes.copyOfRange(insertionByteOffset, str.bytes.size)
                    if (head.isNotEmpty()) before.add(COSString(head))
                    if (tail.isNotEmpty()) after.add(COSString(tail))
                }
            }
        }

        if (before.size() > 0) {
            out.add(before); out.add(Operator.getOperator("TJ"))
        }
        out.add(insertFontKey)
        out.add(COSFloat(op.fontSize))
        out.add(Operator.getOperator("Tf"))
        val mid = COSArray()
        mid.add(COSString(insertBytes))
        if (kotlin.math.abs(compensation) > 0.5f) mid.add(COSFloat(compensation))
        out.add(mid)
        out.add(Operator.getOperator("TJ"))
        // Restore the previous font so the rest of the stream is unaffected.
        op.fontKey?.let { key ->
            out.add(key)
            out.add(COSFloat(op.fontSize))
            out.add(Operator.getOperator("Tf"))
        }
        if (after.size() > 0) {
            out.add(after); out.add(Operator.getOperator("TJ"))
        }
        return out
    }

    private fun appendItem(array: COSArray, item: Item) {
        when (item) {
            is Item.Num -> array.add(COSFloat(item.value))
            is Item.Str -> if (item.bytes.isNotEmpty()) array.add(COSString(item.bytes))
        }
    }

    private fun readItems(tokens: List<Any>, op: PdfShowOp): List<Item> {
        val operandEnd = op.operatorIndex
        return when (op.name) {
            "TJ" -> {
                val array = tokens.getOrNull(operandEnd - 1) as? COSArray ?: return emptyList()
                (0 until array.size()).mapNotNull { k ->
                    when (val v = array.getObject(k)) {
                        is COSString -> Item.Str(v.bytes.copyOf(), k)
                        is COSNumber -> Item.Num(v.floatValue())
                        else -> null
                    }
                }
            }
            else -> {
                val str = tokens.getOrNull(operandEnd - 1) as? COSString ?: return emptyList()
                listOf(Item.Str(str.bytes.copyOf(), -1))
            }
        }
    }

    private fun countKeptBefore(size: Int, deletions: List<PdfCharRef>, byteStart: Int): Int {
        var kept = 0
        for (i in 0 until minOf(byteStart, size)) {
            if (deletions.none { i >= it.byteStart && i < it.byteStart + it.byteLen }) kept++
        }
        return kept
    }

    private fun removeRanges(bytes: ByteArray, deletions: List<PdfCharRef>): ByteArray {
        if (deletions.isEmpty()) return bytes
        val out = ByteArrayOutputStream(bytes.size)
        for (i in bytes.indices) {
            val deleted = deletions.any { i >= it.byteStart && i < it.byteStart + it.byteLen }
            if (!deleted) out.write(bytes[i].toInt())
        }
        return out.toByteArray()
    }
}
