package com.renamekk.convertor.docx

import com.renamekk.convertor.docx.Ooxml.childElements
import com.renamekk.convertor.docx.Ooxml.createW
import com.renamekk.convertor.docx.Ooxml.setWAttr
import com.renamekk.convertor.docx.Ooxml.w
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.util.Locale

/** Builders for `numbering.xml` fragments. */
object DocxNumbering {

    fun newNumberingDocument(): Document {
        val dom = DocxPackage.documentBuilder().newDocument()
        val root = dom.createElementNS(Ooxml.W, "w:numbering")
        dom.appendChild(root)
        return dom
    }

    fun abstractNum(dom: Document, abstractNumId: String, kind: ListKind): Element {
        val abs = dom.createW("abstractNum")
        abs.setWAttr("abstractNumId", abstractNumId)
        for (level in 0..2) {
            val lvl = dom.createW("lvl")
            lvl.setWAttr("ilvl", level.toString())
            fun add(name: String, value: String) {
                dom.createW(name).also { it.setWAttr("val", value); lvl.appendChild(it) }
            }
            add("start", "1")
            if (kind == ListKind.BULLET) {
                add("numFmt", "bullet")
                add("lvlText", if (level == 0) "•" else "◦")
            } else {
                add("numFmt", "decimal")
                add("lvlText", "%${level + 1}.")
            }
            add("lvlJc", "left")
            val pPr = dom.createW("pPr")
            val ind = dom.createW("ind")
            ind.setWAttr("left", (720 * (level + 1)).toString())
            ind.setWAttr("hanging", "360")
            pPr.appendChild(ind)
            lvl.appendChild(pPr)
            if (kind == ListKind.BULLET) {
                val rPr = dom.createW("rPr")
                val fonts = dom.createW("rFonts")
                fonts.setWAttr("ascii", "Symbol")
                fonts.setWAttr("hAnsi", "Symbol")
                rPr.appendChild(fonts)
                lvl.appendChild(rPr)
            }
            abs.appendChild(lvl)
        }
        return abs
    }

    fun num(dom: Document, numId: String, abstractNumId: String): Element {
        val num = dom.createW("num")
        num.setWAttr("numId", numId)
        val ref = dom.createW("abstractNumId")
        ref.setWAttr("val", abstractNumId)
        num.appendChild(ref)
        return num
    }
}

/** Keeps `[Content_Types].xml` in step with parts we add. */
object DocxContentTypes {

    private fun typesRoot(pkg: DocxPackage): Pair<Document, Element>? {
        val dom = pkg.xml(DocxPackage.CONTENT_TYPES) ?: return null
        val root = dom.documentElement ?: return null
        return dom to root
    }

    fun ensureDefault(pkg: DocxPackage, extension: String, contentType: String) {
        val (dom, root) = typesRoot(pkg) ?: return
        val ext = extension.lowercase(Locale.ROOT)
        val present = root.childElements(Ooxml.CT, "Default")
            .any { it.getAttribute("Extension").equals(ext, ignoreCase = true) }
        if (present) return
        val el = dom.createElementNS(Ooxml.CT, "Default")
        el.setAttribute("Extension", ext)
        el.setAttribute("ContentType", contentType)
        root.insertBefore(el, root.firstChild)
        pkg.putXml(DocxPackage.CONTENT_TYPES, dom)
    }

    fun ensureOverride(pkg: DocxPackage, partName: String, contentType: String) {
        val (dom, root) = typesRoot(pkg) ?: return
        val present = root.childElements(Ooxml.CT, "Override")
            .any { it.getAttribute("PartName") == partName }
        if (present) return
        val el = dom.createElementNS(Ooxml.CT, "Override")
        el.setAttribute("PartName", partName)
        el.setAttribute("ContentType", contentType)
        root.appendChild(el)
        pkg.putXml(DocxPackage.CONTENT_TYPES, dom)
    }

    fun ensureNumbering(pkg: DocxPackage) = ensureOverride(
        pkg,
        "/word/numbering.xml",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml",
    )

    fun ensureImage(pkg: DocxPackage, extension: String) {
        val type = when (extension.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            else -> "application/octet-stream"
        }
        ensureDefault(pkg, extension, type)
    }
}

object DocxRelationshipDefaults {
    private const val NUMBERING_TYPE =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering"

    fun ensureNumbering(docx: DocxFile) {
        if (docx.relationships.values.none { it == "numbering.xml" }) {
            docx.addRelationship(NUMBERING_TYPE, "numbering.xml")
        }
    }
}

/** Table and picture construction. */
object DocxContent {

    fun createTable(docx: DocxFile, rows: Int, cols: Int, widthTwips: Int = 9360): Element {
        val dom = docx.dom
        val tbl = dom.createW("tbl")

        val tblPr = dom.createW("tblPr")
        val tblW = dom.createW("tblW")
        tblW.setWAttr("w", widthTwips.toString())
        tblW.setWAttr("type", "dxa")
        tblPr.appendChild(tblW)
        tblPr.appendChild(borders(dom))
        tbl.appendChild(tblPr)

        val colWidth = widthTwips / cols.coerceAtLeast(1)
        val grid = dom.createW("tblGrid")
        repeat(cols) {
            val gc = dom.createW("gridCol")
            gc.setWAttr("w", colWidth.toString())
            grid.appendChild(gc)
        }
        tbl.appendChild(grid)

        repeat(rows) { tbl.appendChild(createRow(docx, cols, colWidth)) }
        return tbl
    }

    private fun borders(dom: Document): Element {
        val borders = dom.createW("tblBorders")
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { side ->
            val el = dom.createW(side)
            el.setWAttr("val", "single")
            el.setWAttr("sz", "4")
            el.setWAttr("space", "0")
            el.setWAttr("color", "auto")
            borders.appendChild(el)
        }
        return borders
    }

    fun createRow(docx: DocxFile, cols: Int, cellWidthTwips: Int): Element {
        val dom = docx.dom
        val tr = dom.createW("tr")
        repeat(cols) {
            val tc = dom.createW("tc")
            val tcPr = dom.createW("tcPr")
            val tcW = dom.createW("tcW")
            tcW.setWAttr("w", cellWidthTwips.toString())
            tcW.setWAttr("type", "dxa")
            tcPr.appendChild(tcW)
            tc.appendChild(tcPr)
            tc.appendChild(dom.createW("p"))
            tr.appendChild(tc)
        }
        return tr
    }

    fun addRow(docx: DocxFile, table: Element, afterIndex: Int? = null): Element {
        val rows = table.childElements(Ooxml.W, "tr")
        val cols = rows.firstOrNull()?.childElements(Ooxml.W, "tc")?.size ?: 1
        val width = table.w("tblGrid")?.childElements(Ooxml.W, "gridCol")
            ?.firstOrNull()?.getAttributeNS(Ooxml.W, "w")?.toIntOrNull() ?: 2340
        val tr = createRow(docx, cols, width)
        val anchor = afterIndex?.let { rows.getOrNull(it) }
        if (anchor != null) table.insertBefore(tr, anchor.nextSibling) else table.appendChild(tr)
        return tr
    }

    fun removeRow(table: Element, index: Int) {
        table.childElements(Ooxml.W, "tr").getOrNull(index)?.let { table.removeChild(it) }
    }

    fun addColumn(docx: DocxFile, table: Element) {
        val dom = docx.dom
        val grid = table.w("tblGrid")
        val width = grid?.childElements(Ooxml.W, "gridCol")?.firstOrNull()
            ?.getAttributeNS(Ooxml.W, "w")?.toIntOrNull() ?: 2340
        grid?.appendChild(dom.createW("gridCol").also { it.setWAttr("w", width.toString()) })
        table.childElements(Ooxml.W, "tr").forEach { tr ->
            val tc = dom.createW("tc")
            val tcPr = dom.createW("tcPr")
            val tcW = dom.createW("tcW")
            tcW.setWAttr("w", width.toString())
            tcW.setWAttr("type", "dxa")
            tcPr.appendChild(tcW)
            tc.appendChild(tcPr)
            tc.appendChild(dom.createW("p"))
            tr.appendChild(tc)
        }
    }

    fun removeColumn(table: Element, index: Int) {
        table.w("tblGrid")?.childElements(Ooxml.W, "gridCol")?.getOrNull(index)
            ?.let { table.w("tblGrid")?.removeChild(it) }
        table.childElements(Ooxml.W, "tr").forEach { tr ->
            tr.childElements(Ooxml.W, "tc").getOrNull(index)?.let { tr.removeChild(it) }
        }
    }

    /** Adds the image bytes as a package part and returns a run containing the drawing. */
    fun createPictureRun(
        docx: DocxFile,
        imageBytes: ByteArray,
        extension: String,
        widthEmu: Long,
        heightEmu: Long,
        name: String = "Picture",
    ): Element {
        val dom = docx.dom
        var n = 1
        while (docx.pkg.has("word/media/image$n.$extension")) n++
        val partName = "word/media/image$n.$extension"
        docx.pkg.put(partName, imageBytes)
        DocxContentTypes.ensureImage(docx.pkg, extension)
        val relId = docx.addRelationship(Ooxml.REL_IMAGE, "media/image$n.$extension")

        val run = dom.createW("r")
        val drawing = dom.createW("drawing")
        val inline = dom.createElementNS(Ooxml.WP, "wp:inline")
        listOf("distT", "distB", "distL", "distR").forEach { inline.setAttribute(it, "0") }

        val extent = dom.createElementNS(Ooxml.WP, "wp:extent")
        extent.setAttribute("cx", widthEmu.toString())
        extent.setAttribute("cy", heightEmu.toString())
        inline.appendChild(extent)

        val docPr = dom.createElementNS(Ooxml.WP, "wp:docPr")
        docPr.setAttribute("id", n.toString())
        docPr.setAttribute("name", "$name $n")
        inline.appendChild(docPr)

        val graphic = dom.createElementNS(Ooxml.A, "a:graphic")
        val graphicData = dom.createElementNS(Ooxml.A, "a:graphicData")
        graphicData.setAttribute("uri", Ooxml.PIC)

        val pic = dom.createElementNS(Ooxml.PIC, "pic:pic")
        val nvPicPr = dom.createElementNS(Ooxml.PIC, "pic:nvPicPr")
        val cNvPr = dom.createElementNS(Ooxml.PIC, "pic:cNvPr")
        cNvPr.setAttribute("id", "0")
        cNvPr.setAttribute("name", "$name $n")
        nvPicPr.appendChild(cNvPr)
        nvPicPr.appendChild(dom.createElementNS(Ooxml.PIC, "pic:cNvPicPr"))
        pic.appendChild(nvPicPr)

        val blipFill = dom.createElementNS(Ooxml.PIC, "pic:blipFill")
        val blip = dom.createElementNS(Ooxml.A, "a:blip")
        blip.setAttributeNS(Ooxml.R, "r:embed", relId)
        blipFill.appendChild(blip)
        val stretch = dom.createElementNS(Ooxml.A, "a:stretch")
        stretch.appendChild(dom.createElementNS(Ooxml.A, "a:fillRect"))
        blipFill.appendChild(stretch)
        pic.appendChild(blipFill)

        val spPr = dom.createElementNS(Ooxml.PIC, "pic:spPr")
        val xfrm = dom.createElementNS(Ooxml.A, "a:xfrm")
        val off = dom.createElementNS(Ooxml.A, "a:off")
        off.setAttribute("x", "0"); off.setAttribute("y", "0")
        val ext = dom.createElementNS(Ooxml.A, "a:ext")
        ext.setAttribute("cx", widthEmu.toString())
        ext.setAttribute("cy", heightEmu.toString())
        xfrm.appendChild(off); xfrm.appendChild(ext)
        spPr.appendChild(xfrm)
        val geom = dom.createElementNS(Ooxml.A, "a:prstGeom")
        geom.setAttribute("prst", "rect")
        geom.appendChild(dom.createElementNS(Ooxml.A, "a:avLst"))
        spPr.appendChild(geom)
        pic.appendChild(spPr)

        graphicData.appendChild(pic)
        graphic.appendChild(graphicData)
        inline.appendChild(graphic)
        drawing.appendChild(inline)
        run.appendChild(drawing)
        return run
    }

    /** Resizes an existing inline picture. */
    fun resizePicture(run: Element, widthEmu: Long, heightEmu: Long) {
        Ooxml.run {
            run.descendants(Ooxml.WP, "extent").forEach {
                it.setAttribute("cx", widthEmu.toString())
                it.setAttribute("cy", heightEmu.toString())
            }
            run.descendants(Ooxml.A, "ext").forEach {
                it.setAttribute("cx", widthEmu.toString())
                it.setAttribute("cy", heightEmu.toString())
            }
        }
    }

    /** Wraps text in a `w:hyperlink` pointing at an external URL. */
    fun createHyperlink(docx: DocxFile, text: String, url: String): Element {
        val dom = docx.dom
        val relId = docx.addRelationship(Ooxml.REL_HYPERLINK, url, external = true)
        val link = dom.createW("hyperlink")
        link.setAttributeNS(Ooxml.R, "r:id", relId)
        val run = dom.createW("r")
        val rPr = dom.createW("rPr")
        val style = dom.createW("rStyle")
        style.setWAttr("val", "Hyperlink")
        rPr.appendChild(style)
        val color = dom.createW("color")
        color.setWAttr("val", "0563C1")
        rPr.appendChild(color)
        val u = dom.createW("u")
        u.setWAttr("val", "single")
        rPr.appendChild(u)
        run.appendChild(rPr)
        val t = dom.createW("t")
        t.textContent = text
        Ooxml.run { t.preserveSpace() }
        run.appendChild(t)
        link.appendChild(run)
        return link
    }
}
