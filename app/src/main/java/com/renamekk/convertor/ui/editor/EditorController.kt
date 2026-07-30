package com.renamekk.convertor.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.renamekk.convertor.editor.EdAlign
import com.renamekk.convertor.editor.EdBlock
import com.renamekk.convertor.editor.EdCell
import com.renamekk.convertor.editor.EdList
import com.renamekk.convertor.editor.EdOrigin
import com.renamekk.convertor.editor.EdParaStyle
import com.renamekk.convertor.editor.EdSpan
import com.renamekk.convertor.editor.EditorDoc
import com.renamekk.convertor.editor.coalesce
import kotlin.math.max

/**
 * Everything the editor can do to a document, in one place.
 *
 * The screen only renders and dispatches; every mutation goes through here so undo,
 * dirty tracking and the "one selected block" rule hold no matter which button was
 * pressed. The document itself is an immutable [EditorDoc], so undo is a stack of
 * snapshots rather than a pile of inverse operations that has to stay in sync.
 */
class EditorController(initial: EditorDoc) {

    var doc by mutableStateOf(initial)
        private set

    var selectedId by mutableStateOf<Long?>(null)
        private set

    /** Block currently open for typing; null when the user is only selecting. */
    var editingId by mutableStateOf<Long?>(null)
        private set

    var isDirty by mutableStateOf(false)
        private set

    var revision by mutableIntStateOf(0)
        private set

    private val undoStack = ArrayDeque<EditorDoc>()
    private val redoStack = ArrayDeque<EditorDoc>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Set by "Вырезать"/"Копировать"; pasted back as a new block. */
    var clipboard: EdBlock? = null
        private set

    val selectedBlock: EdBlock? get() = selectedId?.let { doc.blockAt(it) }
    val selectedText: EdBlock.Text? get() = selectedBlock as? EdBlock.Text

    // ------------------------------------------------------------------ core

    private fun mutate(block: (EditorDoc) -> EditorDoc) {
        val before = doc
        val after = block(before)
        if (after === before) return
        undoStack.addLast(before)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
        doc = after
        isDirty = true
        revision++
    }

    /** Replaces the document wholesale, e.g. after loading or a conversion. */
    fun reset(newDoc: EditorDoc, dirty: Boolean = false) {
        undoStack.clear()
        redoStack.clear()
        doc = newDoc
        selectedId = null
        editingId = null
        isDirty = dirty
        revision++
    }

    fun markSaved() {
        isDirty = false
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(doc)
        doc = previous
        editingId = null
        if (selectedId != null && doc.blockAt(selectedId!!) == null) selectedId = null
        isDirty = true
        revision++
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(doc)
        doc = next
        editingId = null
        if (selectedId != null && doc.blockAt(selectedId!!) == null) selectedId = null
        isDirty = true
        revision++
    }

    // ------------------------------------------------------------------ selection

    fun select(id: Long?) {
        if (editingId != null && editingId != id) editingId = null
        selectedId = id
    }

    /**
     * Puts the caret in the first paragraph of a document the user just created.
     *
     * A brand-new file is a blank page: without this the user is looking at an empty
     * sheet with every tool greyed out and nothing obvious to tap.
     */
    fun startOnFirstParagraph() {
        val first = doc.blocks.firstOrNull { it is EdBlock.Text } ?: return
        selectedId = first.id
        if ((first as EdBlock.Text).text.isEmpty()) editingId = first.id
    }

    fun beginEditing() {
        val id = selectedId ?: return
        if (doc.blockAt(id) is EdBlock.Text) editingId = id
    }

    fun stopEditing() {
        editingId = null
    }

    /** Writes text typed in the in-place field back into the block. */
    fun setSelectedText(text: String) {
        val id = editingId ?: selectedId ?: return
        val block = doc.blockAt(id) as? EdBlock.Text ?: return
        if (block.text == text) return
        mutate { it.replace(id, retype(block, text)) }
    }

    /**
     * Applies new text to a block while keeping as much span formatting as possible.
     *
     * A single-span block keeps its appearance outright. A mixed one (part bold, say) is
     * only safe to keep if the edit did not disturb the boundaries, so the leading span's
     * appearance is applied to the whole paragraph — the same compromise a phone word
     * processor makes, and it is at least predictable.
     */
    private fun retype(block: EdBlock.Text, text: String): EdBlock.Text {
        if (block.spans.size <= 1) {
            val lead = block.leadSpan
            return block.copy(spans = listOf(lead.copy(text = text)))
        }
        val old = block.text
        val commonPrefix = old.commonPrefixWith(text).length
        val commonSuffix = old.commonSuffixWith(text).length
            .coerceAtMost(minOf(old.length, text.length) - commonPrefix)
        if (commonPrefix + commonSuffix >= old.length.coerceAtMost(text.length)) {
            // A pure insertion or deletion inside one span: patch that span only.
            var offset = 0
            val spans = block.spans.map { span ->
                val start = offset
                val end = offset + span.text.length
                offset = end
                when {
                    commonPrefix in start..end && old.length - commonSuffix in start..end -> {
                        val head = span.text.substring(0, commonPrefix - start)
                        val tail = span.text.substring(old.length - commonSuffix - start)
                        val middle = text.substring(commonPrefix, text.length - commonSuffix)
                        span.copy(text = head + middle + tail)
                    }
                    else -> span
                }
            }
            return block.copy(spans = spans.coalesce())
        }
        return block.copy(spans = listOf(block.leadSpan.copy(text = text)))
    }

    // ------------------------------------------------------------------ formatting

    fun updateSpans(transform: (EdSpan) -> EdSpan) {
        val id = selectedId ?: return
        val block = doc.blockAt(id) as? EdBlock.Text ?: return
        mutate { it.replace(id, block.copy(spans = block.spans.map(transform).coalesce())) }
    }

    fun updateStyle(transform: (EdParaStyle) -> EdParaStyle) {
        val id = selectedId ?: return
        val block = doc.blockAt(id) as? EdBlock.Text ?: return
        mutate { it.replace(id, block.copy(style = transform(block.style))) }
    }

    fun toggleBold() {
        val on = selectedText?.spans?.all { it.bold } != true
        updateSpans { it.copy(bold = on) }
    }

    fun toggleItalic() {
        val on = selectedText?.spans?.all { it.italic } != true
        updateSpans { it.copy(italic = on) }
    }

    fun toggleUnderline() {
        val on = selectedText?.spans?.all { it.underline } != true
        updateSpans { it.copy(underline = on) }
    }

    fun toggleStrike() {
        val on = selectedText?.spans?.all { it.strike } != true
        updateSpans { it.copy(strike = on) }
    }

    fun setColor(argb: Int) = updateSpans { it.copy(colorArgb = argb) }

    fun setAlign(align: EdAlign) = updateStyle { it.copy(align = align) }

    fun setList(kind: EdList) = updateStyle {
        it.copy(list = kind, listLevel = if (kind == EdList.NONE) 0 else it.listLevel)
    }

    fun setHeading(level: Int?) {
        val id = selectedId ?: return
        val block = doc.blockAt(id) as? EdBlock.Text ?: return
        // A heading is a size and a weight, not just a tag: applying only the tag would
        // leave the paragraph looking identical to body text on the page.
        val size = when (level) {
            1 -> 20f; 2 -> 17f; 3 -> 15f; 4 -> 13.5f; 5 -> 12.5f; 6 -> 12f
            else -> 11f
        }
        mutate {
            it.replace(
                id,
                block.copy(
                    spans = block.spans.map { s -> s.copy(sizePt = size, bold = level != null) }.coalesce(),
                    style = block.style.copy(
                        headingLevel = level,
                        spaceBeforePt = if (level != null) 8f else block.style.spaceBeforePt,
                    ),
                ),
            )
        }
    }

    fun changeSize(deltaPt: Float) = updateSpans {
        it.copy(sizePt = (it.sizePt + deltaPt).coerceIn(5f, 96f))
    }

    fun setSize(sizePt: Float) = updateSpans { it.copy(sizePt = sizePt.coerceIn(5f, 96f)) }

    fun indent(deltaPt: Float) = updateStyle {
        it.copy(indentLeftPt = max(0f, it.indentLeftPt + deltaPt))
    }

    fun setLineSpacing(value: Float) = updateStyle { it.copy(lineSpacing = value.coerceIn(0.8f, 3f)) }

    // ------------------------------------------------------------------ structure

    fun addParagraphAfterSelection() {
        val id = selectedId
        val template = (doc.blockAt(id ?: -1) as? EdBlock.Text)
        val origin = template?.origin?.let {
            // In a fixed-layout document a new block goes just below the selected one.
            EdOrigin(it.pageIndex, it.xPt, it.yPt + it.heightPt + 4f, it.widthPt, it.heightPt)
        }
        val block = EdBlock.Text(
            spans = listOf(template?.leadSpan?.copy(text = "") ?: EdSpan("")),
            style = template?.style ?: EdParaStyle(),
            origin = origin,
        )
        mutate { it.insertAfter(id, block) }
        selectedId = block.id
        editingId = block.id
    }

    fun insertImage(imageId: String, bytes: ByteArray, widthPt: Float, heightPt: Float) {
        val block = EdBlock.Picture(imageId = imageId, widthPt = widthPt, heightPt = heightPt)
        mutate { it.withImage(imageId, bytes).insertAfter(selectedId, block) }
        selectedId = block.id
    }

    fun insertTable(rows: Int, columns: Int) {
        val block = EdBlock.Table(
            rows = List(rows.coerceIn(1, 20)) {
                List(columns.coerceIn(1, 10)) {
                    EdCell(listOf(EdBlock.Text(spans = listOf(EdSpan("")))))
                }
            },
        )
        mutate { it.insertAfter(selectedId, block) }
        selectedId = block.id
    }

    fun insertPageBreak() {
        val block = EdBlock.PageBreak()
        mutate { it.insertAfter(selectedId, block) }
    }

    fun deleteSelection() {
        val id = selectedId ?: return
        mutate { it.remove(id) }
        selectedId = null
        editingId = null
    }

    fun copySelection(): String? {
        val block = selectedBlock ?: return null
        clipboard = block
        return (block as? EdBlock.Text)?.text
    }

    fun cutSelection(): String? {
        val text = copySelection() ?: return null
        deleteSelection()
        return text
    }

    fun pasteAfterSelection() {
        val source = clipboard ?: return
        val copy = when (source) {
            is EdBlock.Text -> source.copy(
                id = com.renamekk.convertor.editor.newBlockId(),
                anchor = -1,
                origin = shiftedOrigin(source.origin),
            )
            is EdBlock.Picture -> source.copy(
                id = com.renamekk.convertor.editor.newBlockId(),
                anchor = -1,
                origin = shiftedOrigin(source.origin),
            )
            is EdBlock.Table -> source.copy(
                id = com.renamekk.convertor.editor.newBlockId(),
                anchor = -1,
            )
            is EdBlock.PageBreak -> EdBlock.PageBreak()
        }
        mutate { it.insertAfter(selectedId, copy) }
        selectedId = copy.id
    }

    private fun shiftedOrigin(origin: EdOrigin?): EdOrigin? =
        origin?.copy(yPt = origin.yPt + origin.heightPt + 6f)

    // ------------------------------------------------------------------ find and replace

    fun findAll(needle: String, ignoreCase: Boolean = true): List<Pair<Long, Int>> {
        if (needle.isBlank()) return emptyList()
        val out = ArrayList<Pair<Long, Int>>()
        // Table cells are searched too; a match the user can see must be reachable.
        doc.allTextBlocks().forEach { block ->
            var from = 0
            val hay = block.text
            while (true) {
                val at = hay.indexOf(needle, from, ignoreCase)
                if (at < 0) break
                out += block.id to at
                from = at + needle.length
            }
        }
        return out
    }

    fun replaceOne(blockId: Long, offset: Int, needle: String, replacement: String) {
        val block = doc.blockAt(blockId) as? EdBlock.Text ?: return
        val text = block.text
        if (offset < 0 || offset + needle.length > text.length) return
        val updated = text.substring(0, offset) + replacement + text.substring(offset + needle.length)
        mutate { it.replace(blockId, retype(block, updated)) }
    }

    fun replaceAll(needle: String, replacement: String, ignoreCase: Boolean = true): Int {
        if (needle.isBlank()) return 0
        var count = 0
        mutate { current ->
            var result = current
            current.allTextBlocks().forEach { block ->
                val text = block.text
                if (!text.contains(needle, ignoreCase)) return@forEach
                count += Regex(Regex.escape(needle), regexOptions(ignoreCase)).findAll(text).count()
                val updated = text.replace(needle, replacement, ignoreCase)
                result = result.replace(block.id, retype(block, updated))
            }
            result
        }
        return count
    }

    private fun regexOptions(ignoreCase: Boolean) =
        if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()

    private companion object {
        const val MAX_HISTORY = 40
    }
}
