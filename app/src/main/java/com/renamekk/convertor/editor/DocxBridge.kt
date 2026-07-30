package com.renamekk.convertor.editor

import com.renamekk.convertor.docx.Align
import com.renamekk.convertor.docx.BlockInfo
import com.renamekk.convertor.docx.DocxContent
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.docx.EffectiveParagraphStyle
import com.renamekk.convertor.docx.ListKind
import com.renamekk.convertor.docx.Ooxml
import com.renamekk.convertor.docx.Ooxml.childElements
import com.renamekk.convertor.docx.Ooxml.createW
import com.renamekk.convertor.docx.Ooxml.w
import com.renamekk.convertor.docx.ParagraphInfo
import com.renamekk.convertor.docx.StyleResolver
import org.w3c.dom.Element

/**
 * DOCX ⇄ [EditorDoc].
 *
 * Import resolves the full Word style cascade so a heading arrives in the editor looking
 * like a heading. Export writes back into the very `w:p` elements the blocks came from and
 * — crucially — leaves a paragraph completely untouched when the user did not change it.
 * That is what keeps everything the model does not describe (custom styles, fields,
 * headers and footers, tracked changes) intact through an editing session.
 */
object DocxBridge {

    private const val TWIPS_PER_PT = 20f
    private const val EMU_PER_PT = 12700L

    // ------------------------------------------------------------------ import

    fun toEditor(docx: DocxFile): EditorDoc {
        val styles = StyleResolver(docx.pkg)
        val section = docx.section()
        val setup = EdPageSetup(
            widthPt = section.pageWidthTwips / TWIPS_PER_PT,
            heightPt = section.pageHeightTwips / TWIPS_PER_PT,
            marginLeftPt = section.marginLeftTwips / TWIPS_PER_PT,
            marginTopPt = section.marginTopTwips / TWIPS_PER_PT,
            marginRightPt = section.marginRightTwips / TWIPS_PER_PT,
            marginBottomPt = section.marginBottomTwips / TWIPS_PER_PT,
        )

        val images = LinkedHashMap<String, ByteArray>()
        val blocks = ArrayList<EdBlock>()

        docx.blocks().forEachIndexed { anchor, block ->
            when (block) {
                is BlockInfo.Para -> {
                    val paragraph = block.paragraph
                    val picture = paragraph.runs.firstOrNull { it.image != null }
                    if (picture != null && paragraph.text.isBlank()) {
                        val info = picture.image!!
                        val bytes = docx.imageBytes(info)
                        if (bytes != null) {
                            val id = "img-${images.size}.${extensionOf(info.partName)}"
                            images[id] = bytes
                            blocks += EdBlock.Picture(
                                imageId = id,
                                widthPt = info.widthPt.takeIf { it > 0f } ?: 200f,
                                heightPt = info.heightPt.takeIf { it > 0f } ?: 150f,
                                anchor = anchor,
                            )
                            return@forEachIndexed
                        }
                    }
                    blocks += toTextBlock(paragraph, styles, anchor)
                }

                is BlockInfo.Tbl -> {
                    val table = block.table
                    blocks += EdBlock.Table(
                        rows = table.rows.map { row ->
                            row.cells.map { cell ->
                                EdCell(
                                    cell.blocks.filterIsInstance<BlockInfo.Para>().map {
                                        toTextBlock(it.paragraph, styles, anchor = -1)
                                    }.ifEmpty { listOf(EdBlock.Text(spans = listOf(EdSpan("")))) },
                                )
                            }
                        },
                        columnWidthsPt = table.columnWidthsTwips.map { it / TWIPS_PER_PT },
                        anchor = anchor,
                    )
                }
            }
        }

        return EditorDoc(
            page = setup,
            blocks = blocks.ifEmpty { listOf(EdBlock.Text(spans = listOf(EdSpan("")))) },
            images = images,
            fidelity = EdFidelity.STRUCTURAL,
            layout = EdLayoutMode.FLOW,
        )
    }

    private fun toTextBlock(p: ParagraphInfo, styles: StyleResolver, anchor: Int): EdBlock.Text {
        val paraStyle = styles.resolveParagraph(p)
        val spans = p.runs
            .filter { it.image == null }
            .map { run ->
                val s = styles.resolveRun(run, paraStyle)
                EdSpan(
                    text = run.text,
                    bold = s.bold,
                    italic = s.italic,
                    underline = s.underline,
                    strike = s.strike,
                    sizePt = s.sizePt,
                    colorArgb = parseColor(s.colorHex),
                    family = familyOf(s.fontName),
                )
            }
            .filter { it.text.isNotEmpty() }
            .coalesce()

        return EdBlock.Text(
            spans = spans.ifEmpty { listOf(defaultSpan(paraStyle)) },
            style = EdParaStyle(
                align = when (paraStyle.align) {
                    Align.CENTER -> EdAlign.CENTER
                    Align.RIGHT -> EdAlign.RIGHT
                    Align.JUSTIFY -> EdAlign.JUSTIFY
                    Align.LEFT -> EdAlign.LEFT
                },
                list = when (p.numbering?.kind) {
                    ListKind.BULLET -> EdList.BULLET
                    ListKind.NUMBER -> EdList.NUMBER
                    else -> EdList.NONE
                },
                listLevel = p.numbering?.level ?: 0,
                headingLevel = p.headingLevel?.coerceIn(1, 6),
                indentLeftPt = paraStyle.indentLeftTwips / TWIPS_PER_PT,
                firstLinePt = paraStyle.indentFirstLineTwips / TWIPS_PER_PT,
                spaceBeforePt = paraStyle.spacingBeforeTwips / TWIPS_PER_PT,
                spaceAfterPt = paraStyle.spacingAfterTwips / TWIPS_PER_PT,
                lineSpacing = paraStyle.lineSpacingMultiple,
            ),
            anchor = anchor,
        )
    }

    private fun defaultSpan(style: EffectiveParagraphStyle) = EdSpan(
        text = "",
        bold = style.run.bold,
        italic = style.run.italic,
        sizePt = style.run.sizePt,
        colorArgb = parseColor(style.run.colorHex),
        family = familyOf(style.run.fontName),
    )

    private fun extensionOf(partName: String?): String =
        partName?.substringAfterLast('.', "png")?.lowercase()?.takeIf { it.length in 2..4 } ?: "png"

    fun parseColor(hex: String?): Int {
        val h = hex?.removePrefix("#")?.takeIf { it.length == 6 } ?: return EdSpan.BLACK
        return runCatching { (0xFF000000L or h.toLong(16)).toInt() }.getOrDefault(EdSpan.BLACK)
    }

    fun colorHex(argb: Int): String = String.format("%06X", argb and 0xFFFFFF)

    private fun familyOf(name: String?): EdFont {
        val n = name?.lowercase()?.trim() ?: return EdFont.SANS
        return when {
            listOf("courier", "mono", "consolas", "menlo").any { n.contains(it) } -> EdFont.MONO
            listOf("times", "serif", "georgia", "garamond", "cambria", "minion")
                .any { n.contains(it) } -> EdFont.SERIF
            else -> EdFont.SANS
        }
    }

    // ------------------------------------------------------------------ export

    /**
     * Writes the model back into [docx].
     *
     * Blocks are matched to their source paragraph by the anchor recorded at import.
     * Anything that still matches byte-for-byte is skipped; anything the user changed is
     * rewritten; anything they deleted is removed; anything they added is inserted after
     * the block that now precedes it.
     */
    fun applyTo(doc: EditorDoc, docx: DocxFile) {
        val original = docx.blocks()
        val styles = StyleResolver(docx.pkg)
        val elementOf: (Int) -> Element? = { i -> original.getOrNull(i)?.element }
        val keptAnchors = HashSet<Int>()
        var previous: Element? = null

        for (block in doc.blocks) {
            when (block) {
                is EdBlock.Text -> {
                    val existing = elementOf(block.anchor)
                    if (existing != null) {
                        keptAnchors += block.anchor
                        // Re-import the source paragraph and compare. Anything the user did
                        // not touch is left exactly as it was, which is what preserves the
                        // parts of a Word document this model cannot describe.
                        val source = original[block.anchor]
                        val asImported = (source as? BlockInfo.Para)
                            ?.let { toTextBlock(it.paragraph, styles, block.anchor) }
                        if (asImported == null || asImported.spans != block.spans) {
                            writeSpans(docx, existing, block.spans)
                        }
                        if (asImported == null || asImported.style != block.style) {
                            applyParagraphStyle(docx, existing, block.style)
                        }
                        previous = existing
                    } else {
                        val element = docx.newParagraph("", after = previous)
                        writeSpans(docx, element, block.spans)
                        applyParagraphStyle(docx, element, block.style)
                        previous = element
                    }
                }

                is EdBlock.Picture -> {
                    val existing = elementOf(block.anchor)
                    if (existing != null) {
                        keptAnchors += block.anchor
                        existing.childElements(Ooxml.W, "r").firstOrNull()?.let { run ->
                            DocxContent.resizePicture(
                                run,
                                (block.widthPt * EMU_PER_PT).toLong(),
                                (block.heightPt * EMU_PER_PT).toLong(),
                            )
                        }
                        previous = existing
                    } else {
                        val bytes = doc.images[block.imageId] ?: continue
                        val paragraph = docx.newParagraph("", after = previous)
                        val run = DocxContent.createPictureRun(
                            docx = docx,
                            imageBytes = bytes,
                            extension = block.imageId.substringAfterLast('.', "png"),
                            widthEmu = (block.widthPt * EMU_PER_PT).toLong(),
                            heightEmu = (block.heightPt * EMU_PER_PT).toLong(),
                        )
                        paragraph.appendChild(run)
                        previous = paragraph
                    }
                }

                is EdBlock.Table -> {
                    val existing = elementOf(block.anchor)
                    if (existing != null) {
                        keptAnchors += block.anchor
                        writeTable(docx, existing, block)
                        previous = existing
                    } else {
                        val created = DocxContent.createTable(
                            docx, block.rows.size, block.columnCount,
                        )
                        if (previous != null && previous.parentNode != null) {
                            previous.parentNode.insertBefore(created, previous.nextSibling)
                        } else {
                            val sectPr = docx.body.w("sectPr")
                            if (sectPr != null) docx.body.insertBefore(created, sectPr)
                            else docx.body.appendChild(created)
                        }
                        writeTable(docx, created, block)
                        previous = created
                    }
                }

                is EdBlock.PageBreak -> {
                    val element = docx.newParagraph("", after = previous)
                    docx.setPageBreakBefore(element, true)
                    previous = element
                }
            }
        }

        // Whatever the user removed from the model goes out of the document too.
        original.forEachIndexed { i, block ->
            if (i !in keptAnchors) block.element.parentNode?.removeChild(block.element)
        }
    }

    /** Replaces a paragraph's runs with ones built from [spans]. */
    private fun writeSpans(docx: DocxFile, p: Element, spans: List<EdSpan>) {
        val dom = docx.dom
        p.childElements(Ooxml.W).filter { it.localName != "pPr" }.forEach { p.removeChild(it) }
        val effective = spans.filter { it.text.isNotEmpty() }.ifEmpty { return }
        for (span in effective) {
            // A newline inside a span is a soft break, which Word writes as w:br.
            val parts = span.text.split('\n')
            parts.forEachIndexed { i, part ->
                if (i > 0) {
                    val br = dom.createW("r")
                    br.appendChild(dom.createW("br"))
                    p.appendChild(br)
                }
                if (part.isEmpty()) return@forEachIndexed
                val run = dom.createW("r")
                val rPr = dom.createW("rPr")
                if (span.bold) rPr.appendChild(dom.createW("b"))
                if (span.italic) rPr.appendChild(dom.createW("i"))
                if (span.strike) rPr.appendChild(dom.createW("strike"))
                if (span.underline) {
                    dom.createW("u").also { it.setAttributeNS(Ooxml.W, "w:val", "single"); rPr.appendChild(it) }
                }
                dom.createW("rFonts").also {
                    val name = when (span.family) {
                        EdFont.SANS -> "PT Sans"
                        EdFont.SERIF -> "PT Serif"
                        EdFont.MONO -> "PT Mono"
                    }
                    listOf("ascii", "hAnsi", "cs").forEach { attr ->
                        it.setAttributeNS(Ooxml.W, "w:$attr", name)
                    }
                    rPr.appendChild(it)
                }
                dom.createW("sz").also {
                    it.setAttributeNS(Ooxml.W, "w:val", (span.sizePt * 2).toInt().toString())
                    rPr.appendChild(it)
                }
                if (span.colorArgb != EdSpan.BLACK) {
                    dom.createW("color").also {
                        it.setAttributeNS(Ooxml.W, "w:val", colorHex(span.colorArgb))
                        rPr.appendChild(it)
                    }
                }
                run.appendChild(rPr)
                val t = dom.createW("t")
                t.textContent = part
                Ooxml.run { t.preserveSpace() }
                run.appendChild(t)
                p.appendChild(run)
            }
        }
    }

    private fun applyParagraphStyle(docx: DocxFile, p: Element, style: EdParaStyle) {
        docx.setAlignment(
            p,
            when (style.align) {
                EdAlign.LEFT -> Align.LEFT
                EdAlign.CENTER -> Align.CENTER
                EdAlign.RIGHT -> Align.RIGHT
                EdAlign.JUSTIFY -> Align.JUSTIFY
            },
        )
        docx.setHeading(p, style.headingLevel)
        docx.setList(
            p,
            when (style.list) {
                EdList.NONE -> ListKind.NONE
                EdList.BULLET -> ListKind.BULLET
                EdList.NUMBER -> ListKind.NUMBER
            },
            style.listLevel,
        )
        docx.setIndent(
            p,
            leftTwips = (style.indentLeftPt * TWIPS_PER_PT).toInt().takeIf { it != 0 },
            firstLineTwips = (style.firstLinePt * TWIPS_PER_PT).toInt().takeIf { it != 0 },
        )
        docx.setSpacing(
            p,
            beforeTwips = (style.spaceBeforePt * TWIPS_PER_PT).toInt(),
            afterTwips = (style.spaceAfterPt * TWIPS_PER_PT).toInt(),
            lineTwips = (style.lineSpacing * 240).toInt(),
        )
    }

    private fun writeTable(docx: DocxFile, element: Element, block: EdBlock.Table) {
        // Bring the row count in line with the model. The guard is there because addRow
        // failing silently would otherwise spin forever.
        var guard = 0
        while (element.childElements(Ooxml.W, "tr").size < block.rows.size && guard++ < 256) {
            DocxContent.addRow(docx, element)
        }
        val rows = element.childElements(Ooxml.W, "tr")
        for (i in rows.size - 1 downTo block.rows.size) DocxContent.removeRow(element, i)

        element.childElements(Ooxml.W, "tr").forEachIndexed { r, tr ->
            val modelRow = block.rows.getOrNull(r) ?: return@forEachIndexed
            tr.childElements(Ooxml.W, "tc").forEachIndexed { c, tc ->
                val cell = modelRow.getOrNull(c) ?: return@forEachIndexed
                val paragraphs = tc.childElements(Ooxml.W, "p")
                cell.blocks.forEachIndexed { k, textBlock ->
                    val target = paragraphs.getOrNull(k)
                        ?: docx.dom.createW("p").also { tc.appendChild(it) }
                    if (docx.readParagraph(target).text != textBlock.text) {
                        writeSpans(docx, target, textBlock.spans)
                    }
                }
            }
        }
    }
}
