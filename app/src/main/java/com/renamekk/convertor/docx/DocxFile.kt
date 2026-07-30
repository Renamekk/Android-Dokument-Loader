package com.renamekk.convertor.docx

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.docx.Ooxml.childElements
import com.renamekk.convertor.docx.Ooxml.createW
import com.renamekk.convertor.docx.Ooxml.firstChild
import com.renamekk.convertor.docx.Ooxml.w
import com.renamekk.convertor.docx.Ooxml.wAttr
import com.renamekk.convertor.docx.Ooxml.wVal
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File

/**
 * An open Word document: the OPC package, the parsed `word/document.xml` DOM, and the
 * structural model read from it.
 *
 * All edits mutate the DOM in place; saving re-serialises only that one part and copies
 * every other part through untouched.
 */
class DocxFile private constructor(
    val pkg: DocxPackage,
    val dom: Document,
    val body: Element,
) {

    var relationships: MutableMap<String, String> = linkedMapOf()
        private set

    private var styleNames: Map<String, String> = emptyMap()
    private var styleOutline: Map<String, Int> = emptyMap()
    private var numberingKinds: Map<String, ListKind> = emptyMap()

    /** Constructs discovered on load that we cannot fully round-trip through the editor. */
    val warnings = LinkedHashSet<DocWarning>()

    private fun reader() = DocxReader(relationships, styleNames, styleOutline, numberingKinds)

    /** Re-reads the model from the current DOM. Cheap enough to call after every edit. */
    fun blocks(): List<BlockInfo> = reader().readBody(body)

    fun paragraphs(): List<ParagraphInfo> = blocks().filterIsInstance<BlockInfo.Para>().map { it.paragraph }

    fun section(): SectionInfo = reader().readSection(body)

    fun readParagraph(p: Element): ParagraphInfo = reader().readParagraph(p)

    fun plainText(): String = buildString {
        fun emit(list: List<BlockInfo>) {
            for (b in list) when (b) {
                is BlockInfo.Para -> appendLine(b.paragraph.text)
                is BlockInfo.Tbl -> b.table.rows.forEach { row ->
                    appendLine(row.cells.joinToString("\t") { cell ->
                        cell.blocks.filterIsInstance<BlockInfo.Para>()
                            .joinToString(" ") { it.paragraph.text }
                    })
                }
            }
        }
        emit(blocks())
    }

    fun imageBytes(info: ImageInfo): ByteArray? = info.partName?.let { pkg.bytes(it) }

    // ------------------------------------------------------------------ saving

    fun save(target: File) {
        pkg.putXml(DocxPackage.DOCUMENT, dom)
        writeRelationships()
        pkg.write(target)
    }

    /** Re-parses the produced file; used before the original is ever overwritten. */
    companion object {
        @Throws(DocError::class)
        fun open(file: File): DocxFile = open(DocxPackage.read(file))

        @Throws(DocError::class)
        fun open(pkg: DocxPackage): DocxFile {
            val dom = pkg.xml(DocxPackage.DOCUMENT)
                ?: throw DocError.Corrupted("missing ${DocxPackage.DOCUMENT}")
            val root = dom.documentElement
                ?: throw DocError.Corrupted("document.xml has no root element")
            val body = root.firstChild(Ooxml.W, "body")
                ?: throw DocError.Corrupted("document.xml has no w:body")
            val docx = DocxFile(pkg, dom, body)
            docx.loadRelationships()
            docx.loadStyles()
            docx.loadNumbering()
            docx.detectUnsupported()
            return docx
        }

        @Throws(DocError::class)
        fun verify(file: File) {
            val docx = try {
                open(file)
            } catch (e: DocError) {
                throw DocError.VerificationFailed("result is not a readable DOCX: ${e.message}")
            }
            if (docx.body.childElements(Ooxml.W).isEmpty()) {
                throw DocError.VerificationFailed("result has an empty body")
            }
        }
    }

    private fun loadRelationships() {
        relationships = linkedMapOf()
        val rels = pkg.xml(DocxPackage.DOCUMENT_RELS) ?: return
        rels.documentElement?.childElements(Ooxml.REL, "Relationship")?.forEach { rel ->
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotEmpty()) relationships[id] = target
        }
    }

    private fun writeRelationships() {
        // Relationships are edited through addRelationship, which keeps the DOM in sync.
        relsDom?.let { pkg.putXml(DocxPackage.DOCUMENT_RELS, it) }
    }

    private var relsDom: Document? = null

    /** Registers a new relationship (image, hyperlink) and returns its rId. */
    fun addRelationship(type: String, target: String, external: Boolean = false): String {
        val dom = relsDom ?: pkg.xml(DocxPackage.DOCUMENT_RELS) ?: newRelsDocument()
        relsDom = dom
        val root = dom.documentElement
        var n = 1
        val existing = root.childElements(Ooxml.REL, "Relationship").map { it.getAttribute("Id") }.toSet()
        while (existing.contains("rId$n")) n++
        val id = "rId$n"
        val el = dom.createElementNS(Ooxml.REL, "Relationship")
        el.setAttribute("Id", id)
        el.setAttribute("Type", type)
        el.setAttribute("Target", target)
        if (external) el.setAttribute("TargetMode", "External")
        root.appendChild(el)
        relationships[id] = target
        return id
    }

    private fun newRelsDocument(): Document {
        val dom = DocxPackage.documentBuilder().newDocument()
        val root = dom.createElementNS(Ooxml.REL, "Relationships")
        dom.appendChild(root)
        return dom
    }

    private fun loadStyles() {
        val styles = pkg.xml(DocxPackage.STYLES) ?: return
        val names = HashMap<String, String>()
        val outline = HashMap<String, Int>()
        styles.documentElement?.childElements(Ooxml.W, "style")?.forEach { style ->
            val id = style.wAttr("styleId") ?: return@forEach
            style.wVal("name")?.let { names[id] = it }
            style.w("pPr")?.wVal("outlineLvl")?.toIntOrNull()?.let { outline[id] = it }
        }
        styleNames = names
        styleOutline = outline
    }

    private fun loadNumbering() {
        val numbering = pkg.xml(DocxPackage.NUMBERING) ?: return
        val root = numbering.documentElement ?: return
        val abstractFormat = HashMap<String, ListKind>()
        root.childElements(Ooxml.W, "abstractNum").forEach { abs ->
            val id = abs.wAttr("abstractNumId") ?: return@forEach
            val lvl0 = abs.childElements(Ooxml.W, "lvl").firstOrNull()
            abstractFormat[id] = when (lvl0?.wVal("numFmt")) {
                null -> ListKind.BULLET
                "bullet" -> ListKind.BULLET
                else -> ListKind.NUMBER
            }
        }
        val kinds = HashMap<String, ListKind>()
        root.childElements(Ooxml.W, "num").forEach { num ->
            val numId = num.wAttr("numId") ?: return@forEach
            val absId = num.wVal("abstractNumId")
            kinds[numId] = abstractFormat[absId] ?: ListKind.BULLET
        }
        numberingKinds = kinds
    }

    /**
     * Surfaces content we knowingly do not model, so the user is warned *before* saving
     * rather than discovering a loss afterwards. Note that these parts are still preserved
     * byte-for-byte in the package — the warning is about editing, not about data loss.
     */
    private fun detectUnsupported() {
        if (pkg.partNames.any { it.startsWith("word/embeddings/") }) {
            warnings += DocWarning(
                DocWarning.Code.UNSUPPORTED_CONTENT,
                "the document contains embedded OLE objects; they are preserved but cannot be edited here",
            )
        }
        if (pkg.partNames.any { it.endsWith(".bin") && it.contains("vbaProject") }) {
            warnings += DocWarning(
                DocWarning.Code.MACROS_STRIPPED,
                "the document contains macros; they are never executed by this app",
            )
        }
        if (body.childElements(Ooxml.W).any { it.localName == "sdt" }) {
            warnings += DocWarning(
                DocWarning.Code.UNSUPPORTED_CONTENT,
                "content controls are preserved but edited as ordinary text",
            )
        }
        val fields = body.getElementsByTagNameNS(Ooxml.W, "fldChar")
        if (fields.length > 0) {
            warnings += DocWarning(
                DocWarning.Code.UNSUPPORTED_CONTENT,
                "field codes (page numbers, table of contents) are preserved but not recalculated",
            )
        }
    }

    // ------------------------------------------------------------------ text editing

    /**
     * Replaces text inside one paragraph, correctly spanning several `w:t` nodes.
     *
     * Word routinely splits a single visible word across runs (spell-check state, revision
     * marks, formatting). Editing the concatenated paragraph text and writing it back into
     * the original nodes keeps each run's formatting intact.
     */
    fun replaceInParagraph(p: Element, needle: String, replacement: String, ignoreCase: Boolean = false): Int {
        if (needle.isEmpty()) return 0
        val texts = textNodes(p)
        if (texts.isEmpty()) return 0

        val sb = StringBuilder()
        val owner = ArrayList<Int>()   // char -> index into texts
        val offset = ArrayList<Int>()  // char -> offset inside that node
        texts.forEachIndexed { i, el ->
            val content = el.textContent
            for (k in content.indices) {
                sb.append(content[k]); owner.add(i); offset.add(k)
            }
        }
        val hay = if (ignoreCase) sb.toString().lowercase() else sb.toString()
        val pat = if (ignoreCase) needle.lowercase() else needle

        val matches = ArrayList<Int>()
        var from = 0
        while (true) {
            val at = hay.indexOf(pat, from)
            if (at < 0) break
            matches.add(at)
            from = at + pat.length
        }
        if (matches.isEmpty()) return 0

        // Build the new content of each text node, back to front.
        val newContent = texts.map { StringBuilder(it.textContent) }
        for (start in matches.asReversed()) {
            val end = start + pat.length
            // Delete from the tail so earlier offsets stay valid.
            for (i in end - 1 downTo start) {
                newContent[owner[i]].deleteCharAt(offset[i])
            }
            val node = owner[start]
            newContent[node].insert(offset[start], replacement)
        }
        texts.forEachIndexed { i, el ->
            el.textContent = newContent[i].toString()
            Ooxml.run { el.preserveSpace() }
        }
        return matches.size
    }

    /**
     * Replaces exactly one occurrence that starts at [offset] within the paragraph's
     * concatenated text. Used by "replace current" in find-and-replace.
     */
    fun replaceAt(p: Element, offset: Int, needleLength: Int, replacement: String): Boolean {
        if (needleLength <= 0) return false
        val texts = textNodes(p)
        if (texts.isEmpty()) return false
        val owner = ArrayList<Int>()
        val inner = ArrayList<Int>()
        texts.forEachIndexed { i, el ->
            val content = el.textContent
            for (k in content.indices) { owner.add(i); inner.add(k) }
        }
        if (offset < 0 || offset + needleLength > owner.size) return false
        val newContent = texts.map { StringBuilder(it.textContent) }
        for (i in offset + needleLength - 1 downTo offset) {
            newContent[owner[i]].deleteCharAt(inner[i])
        }
        newContent[owner[offset]].insert(inner[offset], replacement)
        texts.forEachIndexed { i, el ->
            el.textContent = newContent[i].toString()
            Ooxml.run { el.preserveSpace() }
        }
        return true
    }

    fun replaceEverywhere(needle: String, replacement: String, ignoreCase: Boolean = false): Int {
        var count = 0
        allParagraphElements().forEach { count += replaceInParagraph(it, needle, replacement, ignoreCase) }
        return count
    }

    fun findAll(needle: String, ignoreCase: Boolean = false): List<Pair<Element, Int>> {
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Element, Int>>()
        allParagraphElements().forEach { p ->
            val text = textNodes(p).joinToString("") { it.textContent }
            val hay = if (ignoreCase) text.lowercase() else text
            val pat = if (ignoreCase) needle.lowercase() else needle
            var from = 0
            while (true) {
                val at = hay.indexOf(pat, from)
                if (at < 0) break
                out.add(p to at)
                from = at + pat.length
            }
        }
        return out
    }

    /** Every `w:p` in the body, including those nested in tables. */
    fun allParagraphElements(): List<Element> {
        val out = ArrayList<Element>()
        fun walk(node: Element) {
            for (child in node.childElements(Ooxml.W)) {
                when (child.localName) {
                    "p" -> out.add(child)
                    else -> walk(child)
                }
            }
        }
        walk(body)
        return out
    }

    private fun textNodes(p: Element): List<Element> {
        val out = ArrayList<Element>()
        fun walk(node: Element) {
            for (child in node.childElements(Ooxml.W)) {
                if (child.localName == "t") out.add(child) else walk(child)
            }
        }
        walk(p)
        return out
    }

    /** Replaces the entire visible text of a paragraph, keeping the first run's formatting. */
    fun setParagraphText(p: Element, text: String) {
        val runs = p.childElements(Ooxml.W, "r")
        val template = runs.firstOrNull()
        // Drop existing runs and hyperlink wrappers, keep pPr.
        p.childElements(Ooxml.W).filter { it.localName != "pPr" }.forEach { p.removeChild(it) }
        val run = template?.cloneNode(false) as? Element ?: dom.createW("r")
        template?.w("rPr")?.let { run.appendChild(it.cloneNode(true)) }
        val t = dom.createW("t")
        t.textContent = text
        Ooxml.run { t.preserveSpace() }
        run.appendChild(t)
        p.appendChild(run)
    }

    // ------------------------------------------------------------------ structure editing

    fun paragraphProperties(p: Element): Element =
        p.w("pPr") ?: dom.createW("pPr").also { p.insertBefore(it, p.firstChild) }

    fun runProperties(r: Element): Element =
        r.w("rPr") ?: dom.createW("rPr").also { r.insertBefore(it, r.firstChild) }

    fun setAlignment(p: Element, align: Align?) {
        val pPr = paragraphProperties(p)
        Ooxml.run {
            pPr.setWVal(
                dom, "jc",
                when (align) {
                    Align.LEFT -> "left"
                    Align.CENTER -> "center"
                    Align.RIGHT -> "right"
                    Align.JUSTIFY -> "both"
                    null -> null
                },
            )
        }
    }

    fun setHeading(p: Element, level: Int?) {
        val pPr = paragraphProperties(p)
        Ooxml.run { pPr.setWVal(dom, "pStyle", level?.let { "Heading$it" }) }
    }

    fun setIndent(p: Element, leftTwips: Int?, firstLineTwips: Int? = null) {
        val pPr = paragraphProperties(p)
        val existing = pPr.w("ind")
        if (leftTwips == null && firstLineTwips == null) {
            existing?.let { pPr.removeChild(it) }
            return
        }
        val ind = existing ?: dom.createW("ind").also { pPr.appendChild(it) }
        leftTwips?.let { ind.setAttributeNS(Ooxml.W, "w:left", it.toString()) }
        firstLineTwips?.let { ind.setAttributeNS(Ooxml.W, "w:firstLine", it.toString()) }
    }

    fun setSpacing(p: Element, beforeTwips: Int?, afterTwips: Int?, lineTwips: Int? = null) {
        val pPr = paragraphProperties(p)
        val sp = pPr.w("spacing") ?: dom.createW("spacing").also { pPr.appendChild(it) }
        beforeTwips?.let { sp.setAttributeNS(Ooxml.W, "w:before", it.toString()) }
        afterTwips?.let { sp.setAttributeNS(Ooxml.W, "w:after", it.toString()) }
        lineTwips?.let {
            sp.setAttributeNS(Ooxml.W, "w:line", it.toString())
            sp.setAttributeNS(Ooxml.W, "w:lineRule", "auto")
        }
    }

    fun setPageBreakBefore(p: Element, on: Boolean) {
        Ooxml.run { paragraphProperties(p).setToggle(dom, "pageBreakBefore", on) }
    }

    fun setRunBold(r: Element, on: Boolean) = Ooxml.run { runProperties(r).setToggle(dom, "b", on) }
    fun setRunItalic(r: Element, on: Boolean) = Ooxml.run { runProperties(r).setToggle(dom, "i", on) }
    fun setRunStrike(r: Element, on: Boolean) = Ooxml.run { runProperties(r).setToggle(dom, "strike", on) }

    fun setRunUnderline(r: Element, on: Boolean) {
        Ooxml.run { runProperties(r).setWVal(dom, "u", if (on) "single" else null) }
    }

    fun setRunColor(r: Element, hex: String?) {
        Ooxml.run { runProperties(r).setWVal(dom, "color", hex?.removePrefix("#")?.uppercase()) }
    }

    fun setRunFontSize(r: Element, points: Float?) {
        Ooxml.run {
            runProperties(r).setWVal(dom, "sz", points?.let { (it * 2).toInt().toString() })
        }
    }

    fun setRunFont(r: Element, name: String?) {
        val rPr = runProperties(r)
        val existing = rPr.w("rFonts")
        if (name == null) {
            existing?.let { rPr.removeChild(it) }
            return
        }
        val fonts = existing ?: dom.createW("rFonts").also { rPr.appendChild(it) }
        listOf("ascii", "hAnsi", "cs").forEach { fonts.setAttributeNS(Ooxml.W, "w:$it", name) }
    }

    /** Applies a run-level change to every run of a paragraph. */
    fun forEachRun(p: Element, action: (Element) -> Unit) {
        fun walk(node: Element) {
            for (child in node.childElements(Ooxml.W)) {
                if (child.localName == "r") action(child) else walk(child)
            }
        }
        walk(p)
    }

    fun newParagraph(text: String = "", after: Element? = null): Element {
        val p = dom.createW("p")
        if (text.isNotEmpty()) {
            val r = dom.createW("r")
            val t = dom.createW("t")
            t.textContent = text
            Ooxml.run { t.preserveSpace() }
            r.appendChild(t)
            p.appendChild(r)
        }
        if (after != null && after.parentNode != null) {
            after.parentNode.insertBefore(p, after.nextSibling)
        } else {
            val sectPr = body.w("sectPr")
            if (sectPr != null) body.insertBefore(p, sectPr) else body.appendChild(p)
        }
        return p
    }

    fun deleteParagraph(p: Element) {
        p.parentNode?.removeChild(p)
    }

    fun setList(p: Element, kind: ListKind, level: Int = 0) {
        val pPr = paragraphProperties(p)
        val existing = pPr.w("numPr")
        if (kind == ListKind.NONE) {
            existing?.let { pPr.removeChild(it) }
            return
        }
        val numId = ensureNumbering(kind)
        val numPr = existing ?: dom.createW("numPr").also { pPr.appendChild(it) }
        Ooxml.run {
            numPr.setWVal(dom, "ilvl", level.toString())
            numPr.setWVal(dom, "numId", numId)
        }
    }

    /**
     * Makes sure `numbering.xml` defines a list of the requested kind and returns its
     * numId, creating the part when the document has none.
     */
    private fun ensureNumbering(kind: ListKind): String {
        numberingKinds.entries.firstOrNull { it.value == kind }?.let { return it.key }

        val dom = pkg.xml(DocxPackage.NUMBERING) ?: DocxNumbering.newNumberingDocument()
        val root = dom.documentElement
        val abstractIds = root.childElements(Ooxml.W, "abstractNum")
            .mapNotNull { it.wAttr("abstractNumId")?.toIntOrNull() }
        val numIds = root.childElements(Ooxml.W, "num").mapNotNull { it.wAttr("numId")?.toIntOrNull() }
        val absId = ((abstractIds.maxOrNull() ?: -1) + 1).toString()
        val numId = ((numIds.maxOrNull() ?: 0) + 1).toString()

        root.insertBefore(
            DocxNumbering.abstractNum(dom, absId, kind),
            root.childElements(Ooxml.W, "num").firstOrNull(),
        )
        root.appendChild(DocxNumbering.num(dom, numId, absId))

        pkg.putXml(DocxPackage.NUMBERING, dom)
        DocxContentTypes.ensureNumbering(pkg)
        DocxRelationshipDefaults.ensureNumbering(this)
        numberingKinds = numberingKinds + (numId to kind)
        return numId
    }

    fun setPageSetup(section: SectionInfo) {
        val sectPr = body.w("sectPr") ?: dom.createW("sectPr").also { body.appendChild(it) }
        val pgSz = sectPr.w("pgSz") ?: dom.createW("pgSz").also { sectPr.appendChild(it) }
        pgSz.setAttributeNS(Ooxml.W, "w:w", section.pageWidthTwips.toString())
        pgSz.setAttributeNS(Ooxml.W, "w:h", section.pageHeightTwips.toString())
        if (section.landscape) pgSz.setAttributeNS(Ooxml.W, "w:orient", "landscape")
        val pgMar = sectPr.w("pgMar") ?: dom.createW("pgMar").also { sectPr.appendChild(it) }
        pgMar.setAttributeNS(Ooxml.W, "w:top", section.marginTopTwips.toString())
        pgMar.setAttributeNS(Ooxml.W, "w:bottom", section.marginBottomTwips.toString())
        pgMar.setAttributeNS(Ooxml.W, "w:left", section.marginLeftTwips.toString())
        pgMar.setAttributeNS(Ooxml.W, "w:right", section.marginRightTwips.toString())
    }
}
