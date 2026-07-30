package com.renamekk.convertor.docx

import com.renamekk.convertor.docx.Ooxml.boolProp
import com.renamekk.convertor.docx.Ooxml.childElements
import com.renamekk.convertor.docx.Ooxml.descendants
import com.renamekk.convertor.docx.Ooxml.rAttr
import com.renamekk.convertor.docx.Ooxml.w
import com.renamekk.convertor.docx.Ooxml.wAttr
import com.renamekk.convertor.docx.Ooxml.wVal
import org.w3c.dom.Element

enum class Align { LEFT, CENTER, RIGHT, JUSTIFY }

enum class ListKind { NONE, BULLET, NUMBER }

enum class BreakKind { LINE, PAGE, COLUMN }

/** A picture referenced by a run, resolved to the package part that holds the bytes. */
data class ImageInfo(
    val relationshipId: String,
    val partName: String?,
    val widthEmu: Long,
    val heightEmu: Long,
) {
    val widthPt: Float get() = widthEmu / 12700f
    val heightPt: Float get() = heightEmu / 12700f
}

data class RunInfo(
    val element: Element,
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val fontName: String? = null,
    val fontSizePt: Float? = null,
    val colorHex: String? = null,
    /** Resolved hyperlink target when this run sits inside a `w:hyperlink`. */
    val hyperlink: String? = null,
    val hyperlinkElement: Element? = null,
    val image: ImageInfo? = null,
    val breakKind: BreakKind? = null,
)

data class NumberingInfo(val numId: String, val level: Int, val kind: ListKind)

data class ParagraphInfo(
    val element: Element,
    val runs: List<RunInfo>,
    val styleId: String? = null,
    /** 1..9 for headings, null for body text. */
    val headingLevel: Int? = null,
    val align: Align? = null,
    val indentLeftTwips: Int? = null,
    val indentFirstLineTwips: Int? = null,
    val spacingBeforeTwips: Int? = null,
    val spacingAfterTwips: Int? = null,
    val lineSpacingTwips: Int? = null,
    val numbering: NumberingInfo? = null,
    val pageBreakBefore: Boolean = false,
) {
    val text: String get() = runs.joinToString("") { it.text }
}

data class CellInfo(
    val element: Element,
    val blocks: List<BlockInfo>,
    val gridSpan: Int = 1,
    val widthTwips: Int? = null,
)

data class RowInfo(val element: Element, val cells: List<CellInfo>)

data class TableInfo(
    val element: Element,
    val rows: List<RowInfo>,
    val columnWidthsTwips: List<Int> = emptyList(),
)

sealed interface BlockInfo {
    val element: Element

    data class Para(val paragraph: ParagraphInfo) : BlockInfo {
        override val element: Element get() = paragraph.element
    }

    data class Tbl(val table: TableInfo) : BlockInfo {
        override val element: Element get() = table.element
    }
}

/** Page geometry from `w:sectPr`, used by the PDF converter. */
data class SectionInfo(
    val pageWidthTwips: Int = 11906,
    val pageHeightTwips: Int = 16838,
    val marginTopTwips: Int = 1134,
    val marginBottomTwips: Int = 1134,
    val marginLeftTwips: Int = 1701,
    val marginRightTwips: Int = 850,
    val landscape: Boolean = false,
)

/**
 * Reads the WordprocessingML DOM into a structural model.
 *
 * This is explicitly not "extract the plain text": headings, alignment, indentation,
 * lists, tables, images, hyperlinks and page breaks are all preserved, and every model
 * object keeps a reference to the DOM element it came from so edits are applied to the
 * original XML rather than to a regenerated approximation.
 */
class DocxReader(
    private val rels: Map<String, String>,
    private val styleNames: Map<String, String>,
    private val styleOutline: Map<String, Int>,
    private val numberingKinds: Map<String, ListKind>,
) {

    fun readBody(body: Element): List<BlockInfo> = body.childElements(Ooxml.W).mapNotNull { child ->
        when (child.localName) {
            "p" -> BlockInfo.Para(readParagraph(child))
            "tbl" -> BlockInfo.Tbl(readTable(child))
            else -> null
        }
    }

    fun readParagraph(p: Element): ParagraphInfo {
        val pPr = p.w("pPr")
        val styleId = pPr?.wVal("pStyle")
        val numPr = pPr?.w("numPr")
        val numId = numPr?.wVal("numId")
        val ilvl = numPr?.wVal("ilvl")?.toIntOrNull() ?: 0
        val ind = pPr?.w("ind")
        val spacing = pPr?.w("spacing")

        val runs = ArrayList<RunInfo>()
        collectRuns(p, null, runs)

        return ParagraphInfo(
            element = p,
            runs = runs,
            styleId = styleId,
            headingLevel = headingLevel(styleId, pPr),
            align = when (pPr?.wVal("jc")) {
                "center" -> Align.CENTER
                "right", "end" -> Align.RIGHT
                "both", "distribute" -> Align.JUSTIFY
                "left", "start" -> Align.LEFT
                else -> null
            },
            indentLeftTwips = ind?.wAttr("left")?.toIntOrNull() ?: ind?.wAttr("start")?.toIntOrNull(),
            indentFirstLineTwips = ind?.wAttr("firstLine")?.toIntOrNull()
                ?: ind?.wAttr("hanging")?.toIntOrNull()?.let { -it },
            spacingBeforeTwips = spacing?.wAttr("before")?.toIntOrNull(),
            spacingAfterTwips = spacing?.wAttr("after")?.toIntOrNull(),
            lineSpacingTwips = spacing?.wAttr("line")?.toIntOrNull(),
            numbering = numId?.let {
                NumberingInfo(it, ilvl, numberingKinds[it] ?: ListKind.BULLET)
            },
            pageBreakBefore = pPr?.boolProp("pageBreakBefore") == true,
        )
    }

    /** Runs can be nested inside hyperlinks and revision marks, so we walk children. */
    private fun collectRuns(parent: Element, hyperlink: Element?, out: MutableList<RunInfo>) {
        for (child in parent.childElements()) {
            when {
                child.namespaceURI == Ooxml.W && child.localName == "r" ->
                    out.add(readRun(child, hyperlink))

                child.namespaceURI == Ooxml.W && child.localName == "hyperlink" ->
                    collectRuns(child, child, out)

                // Tracked-change containers and smart tags wrap runs transparently.
                child.namespaceURI == Ooxml.W && child.localName in NESTED_RUN_HOLDERS ->
                    collectRuns(child, hyperlink, out)
            }
        }
    }

    fun readRun(r: Element, hyperlink: Element? = null): RunInfo {
        val rPr = r.w("rPr")
        val sb = StringBuilder()
        var breakKind: BreakKind? = null

        for (child in r.childElements(Ooxml.W)) {
            when (child.localName) {
                "t" -> sb.append(child.textContent)
                "tab" -> sb.append('\t')
                "br" -> {
                    breakKind = when (child.wAttr("type")) {
                        "page" -> BreakKind.PAGE
                        "column" -> BreakKind.COLUMN
                        else -> BreakKind.LINE
                    }
                    if (breakKind == BreakKind.LINE) sb.append('\n')
                }
                "noBreakHyphen" -> sb.append('‑')
                "softHyphen" -> sb.append('­')
                "cr" -> sb.append('\n')
            }
        }

        val target = hyperlink?.rAttr("id")?.let { rels[it] }
            ?: hyperlink?.wAttr("anchor")?.let { "#$it" }

        return RunInfo(
            element = r,
            text = sb.toString(),
            bold = rPr?.boolProp("b") == true,
            italic = rPr?.boolProp("i") == true,
            underline = rPr?.w("u")?.let { it.wAttr("val") != "none" } == true,
            strike = rPr?.boolProp("strike") == true,
            fontName = rPr?.w("rFonts")?.let {
                it.wAttr("ascii") ?: it.wAttr("hAnsi") ?: it.wAttr("cs")
            },
            fontSizePt = rPr?.wVal("sz")?.toFloatOrNull()?.let { it / 2f },
            colorHex = rPr?.wVal("color")?.takeIf { it.isNotEmpty() && it != "auto" },
            hyperlink = target,
            hyperlinkElement = hyperlink,
            image = readImage(r),
            breakKind = breakKind,
        )
    }

    private fun readImage(r: Element): ImageInfo? {
        val drawing = r.w("drawing") ?: return null
        val blip = drawing.descendants(Ooxml.A, "blip").firstOrNull() ?: return null
        val relId = blip.rAttr("embed") ?: blip.rAttr("link") ?: return null
        val extent = drawing.descendants(Ooxml.WP, "extent").firstOrNull()
        val cx = extent?.getAttribute("cx")?.toLongOrNull() ?: 0L
        val cy = extent?.getAttribute("cy")?.toLongOrNull() ?: 0L
        val target = rels[relId]
        return ImageInfo(
            relationshipId = relId,
            partName = target?.let { if (it.startsWith("/")) it.trimStart('/') else "word/$it" },
            widthEmu = cx,
            heightEmu = cy,
        )
    }

    fun readTable(tbl: Element): TableInfo {
        val grid = tbl.w("tblGrid")?.childElements(Ooxml.W, "gridCol")
            ?.mapNotNull { it.wAttr("w")?.toIntOrNull() }
            ?: emptyList()

        val rows = tbl.childElements(Ooxml.W, "tr").map { tr ->
            val cells = tr.childElements(Ooxml.W, "tc").map { tc ->
                CellInfo(
                    element = tc,
                    blocks = tc.childElements(Ooxml.W).mapNotNull { c ->
                        when (c.localName) {
                            "p" -> BlockInfo.Para(readParagraph(c))
                            "tbl" -> BlockInfo.Tbl(readTable(c))
                            else -> null
                        }
                    },
                    gridSpan = tc.w("tcPr")?.wVal("gridSpan")?.toIntOrNull() ?: 1,
                    widthTwips = tc.w("tcPr")?.w("tcW")?.wAttr("w")?.toIntOrNull(),
                )
            }
            RowInfo(tr, cells)
        }
        return TableInfo(tbl, rows, grid)
    }

    fun readSection(body: Element): SectionInfo {
        val sectPr = body.w("sectPr") ?: return SectionInfo()
        val pgSz = sectPr.w("pgSz")
        val pgMar = sectPr.w("pgMar")
        val landscape = pgSz?.wAttr("orient") == "landscape"
        return SectionInfo(
            pageWidthTwips = pgSz?.wAttr("w")?.toIntOrNull() ?: 11906,
            pageHeightTwips = pgSz?.wAttr("h")?.toIntOrNull() ?: 16838,
            marginTopTwips = pgMar?.wAttr("top")?.toIntOrNull() ?: 1134,
            marginBottomTwips = pgMar?.wAttr("bottom")?.toIntOrNull() ?: 1134,
            marginLeftTwips = pgMar?.wAttr("left")?.toIntOrNull() ?: 1701,
            marginRightTwips = pgMar?.wAttr("right")?.toIntOrNull() ?: 850,
            landscape = landscape,
        )
    }

    private fun headingLevel(styleId: String?, pPr: Element?): Int? {
        pPr?.wVal("outlineLvl")?.toIntOrNull()?.let { return it + 1 }
        val id = styleId ?: return null
        styleOutline[id]?.let { return it + 1 }
        val name = styleNames[id] ?: id
        // Matches "Heading 1", "heading1" and the Russian "Заголовок 1".
        val match = HEADING_PATTERN.find(name.lowercase()) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 1..9 }
    }

    private companion object {
        val NESTED_RUN_HOLDERS = setOf("ins", "smartTag", "sdtContent", "sdt", "bookmarkStart", "dir", "bdo")
        val HEADING_PATTERN = Regex("(?:heading|заголовок)\\s*(\\d)")
    }
}
