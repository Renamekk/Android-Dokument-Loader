package com.renamekk.convertor.docx

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/** WordprocessingML namespaces and small DOM helpers shared by the reader and the editor. */
object Ooxml {
    const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    const val WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
    const val PIC = "http://schemas.openxmlformats.org/drawingml/2006/picture"
    const val REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    const val XML = "http://www.w3.org/XML/1998/namespace"

    const val REL_IMAGE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"
    const val REL_HYPERLINK = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"

    /** Twentieths of a point, the unit Word uses for indents and spacing. */
    const val TWIPS_PER_INCH = 1440
    /** English Metric Units per inch, used by DrawingML. */
    const val EMU_PER_INCH = 914400L
    const val EMU_PER_TWIP = EMU_PER_INCH / TWIPS_PER_INCH

    fun Element.w(name: String): Element? = firstChild(W, name)

    fun Node.firstChild(ns: String, name: String): Element? {
        var n = firstChild
        while (n != null) {
            if (n is Element && n.localName == name && n.namespaceURI == ns) return n
            n = n.nextSibling
        }
        return null
    }

    fun Node.childElements(ns: String? = null, name: String? = null): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element &&
                (ns == null || n.namespaceURI == ns) &&
                (name == null || n.localName == name)
            ) {
                out.add(n)
            }
            n = n.nextSibling
        }
        return out
    }

    /** Depth-first search, used for drawings and other deeply nested constructs. */
    fun Node.descendants(ns: String, name: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(node: Node) {
            var n = node.firstChild
            while (n != null) {
                if (n is Element) {
                    if (n.localName == name && n.namespaceURI == ns) out.add(n)
                    walk(n)
                }
                n = n.nextSibling
            }
        }
        walk(this)
        return out
    }

    fun Element.wAttr(name: String): String? =
        getAttributeNS(W, name).takeIf { it.isNotEmpty() }
            ?: getAttribute("w:$name").takeIf { it.isNotEmpty() }

    fun Element.rAttr(name: String): String? =
        getAttributeNS(R, name).takeIf { it.isNotEmpty() }
            ?: getAttribute("r:$name").takeIf { it.isNotEmpty() }

    fun Element.setWAttr(name: String, value: String) = setAttributeNS(W, "w:$name", value)

    fun Document.createW(name: String): Element = createElementNS(W, "w:$name")

    /** `<w:x w:val="..."/>` is the dominant shape of Word properties. */
    fun Element.wVal(name: String): String? = w(name)?.wAttr("val")

    fun Element.boolProp(name: String): Boolean? {
        val el = w(name) ?: return null
        val v = el.wAttr("val") ?: return true // presence means "on"
        return v == "1" || v == "true" || v == "on"
    }

    /** Replaces (or removes) a simple `w:val` property inside a properties element. */
    fun Element.setWVal(doc: Document, name: String, value: String?) {
        val existing = w(name)
        if (value == null) {
            existing?.let { removeChild(it) }
            return
        }
        val el = existing ?: doc.createW(name).also { appendChild(it) }
        el.setWAttr("val", value)
    }

    fun Element.setToggle(doc: Document, name: String, on: Boolean) {
        val existing = w(name)
        if (!on) {
            existing?.let { removeChild(it) }
            return
        }
        if (existing == null) {
            appendChild(doc.createW(name))
        } else {
            existing.removeAttributeNS(W, "val")
        }
    }

    /** Word keeps significant leading/trailing spaces only with xml:space="preserve". */
    fun Element.preserveSpace() = setAttributeNS(XML, "xml:space", "preserve")
}
