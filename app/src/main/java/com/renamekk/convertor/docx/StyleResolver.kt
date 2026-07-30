package com.renamekk.convertor.docx

import com.renamekk.convertor.docx.Ooxml.boolProp
import com.renamekk.convertor.docx.Ooxml.childElements
import com.renamekk.convertor.docx.Ooxml.w
import com.renamekk.convertor.docx.Ooxml.wAttr
import com.renamekk.convertor.docx.Ooxml.wVal
import org.w3c.dom.Element

/** Fully resolved character formatting for one run. */
data class EffectiveRunStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val fontName: String? = null,
    val sizePt: Float = 12f,
    val colorHex: String? = null,
)

/** Fully resolved paragraph formatting. */
data class EffectiveParagraphStyle(
    val align: Align = Align.LEFT,
    val indentLeftTwips: Int = 0,
    val indentFirstLineTwips: Int = 0,
    val spacingBeforeTwips: Int = 0,
    val spacingAfterTwips: Int = 120,
    val lineSpacingMultiple: Float = 1.15f,
    val run: EffectiveRunStyle = EffectiveRunStyle(),
)

/**
 * Resolves the Word style cascade: document defaults, then the paragraph style chain
 * (`w:basedOn`), then direct formatting.
 *
 * Without this, a converted heading would come out at body size and everything styled
 * only through named styles would lose its appearance.
 */
class StyleResolver(pkg: DocxPackage) {

    private val styleElements = HashMap<String, Element>()
    private var defaultRun = EffectiveRunStyle()
    private var defaultPara = EffectiveParagraphStyle()

    init {
        val dom = runCatching { pkg.xml(DocxPackage.STYLES) }.getOrNull()
        val root = dom?.documentElement
        root?.childElements(Ooxml.W, "style")?.forEach { style ->
            style.wAttr("styleId")?.let { styleElements[it] = style }
        }
        root?.w("docDefaults")?.let { defaults ->
            defaults.w("rPrDefault")?.w("rPr")?.let { defaultRun = applyRun(defaultRun, it) }
            defaults.w("pPrDefault")?.w("pPr")?.let {
                defaultPara = applyParagraph(defaultPara.copy(run = defaultRun), it)
            }
        }
        defaultPara = defaultPara.copy(run = defaultRun)
    }

    fun resolveParagraph(p: ParagraphInfo): EffectiveParagraphStyle {
        var style = defaultPara
        p.styleId?.let { style = applyStyleChain(style, it, HashSet()) }
        p.element.w("pPr")?.let { style = applyParagraph(style, it) }
        return style
    }

    fun resolveRun(run: RunInfo, paragraphStyle: EffectiveParagraphStyle): EffectiveRunStyle {
        var style = paragraphStyle.run
        // Character styles referenced by the run (for example Hyperlink).
        run.element.w("rPr")?.wVal("rStyle")?.let { id ->
            styleElements[id]?.w("rPr")?.let { style = applyRun(style, it) }
        }
        run.element.w("rPr")?.let { style = applyRun(style, it) }
        return style
    }

    private fun applyStyleChain(base: EffectiveParagraphStyle, styleId: String, seen: MutableSet<String>): EffectiveParagraphStyle {
        if (!seen.add(styleId)) return base // guard against cyclic basedOn
        val style = styleElements[styleId] ?: return base
        var result = base
        style.wVal("basedOn")?.let { result = applyStyleChain(result, it, seen) }
        style.w("pPr")?.let { result = applyParagraph(result, it) }
        style.w("rPr")?.let { result = result.copy(run = applyRun(result.run, it)) }
        return result
    }

    private fun applyParagraph(base: EffectiveParagraphStyle, pPr: Element): EffectiveParagraphStyle {
        var result = base
        pPr.wVal("jc")?.let {
            result = result.copy(
                align = when (it) {
                    "center" -> Align.CENTER
                    "right", "end" -> Align.RIGHT
                    "both", "distribute" -> Align.JUSTIFY
                    else -> Align.LEFT
                },
            )
        }
        pPr.w("ind")?.let { ind ->
            (ind.wAttr("left") ?: ind.wAttr("start"))?.toIntOrNull()?.let {
                result = result.copy(indentLeftTwips = it)
            }
            ind.wAttr("firstLine")?.toIntOrNull()?.let { result = result.copy(indentFirstLineTwips = it) }
            ind.wAttr("hanging")?.toIntOrNull()?.let { result = result.copy(indentFirstLineTwips = -it) }
        }
        pPr.w("spacing")?.let { sp ->
            sp.wAttr("before")?.toIntOrNull()?.let { result = result.copy(spacingBeforeTwips = it) }
            sp.wAttr("after")?.toIntOrNull()?.let { result = result.copy(spacingAfterTwips = it) }
            if (sp.wAttr("lineRule") != "exact") {
                sp.wAttr("line")?.toIntOrNull()?.let {
                    // w:line is in 240ths of a line when the rule is "auto".
                    result = result.copy(lineSpacingMultiple = (it / 240f).coerceIn(0.5f, 4f))
                }
            }
        }
        pPr.w("rPr")?.let { result = result.copy(run = applyRun(result.run, it)) }
        return result
    }

    private fun applyRun(base: EffectiveRunStyle, rPr: Element): EffectiveRunStyle {
        var result = base
        rPr.boolProp("b")?.let { result = result.copy(bold = it) }
        rPr.boolProp("i")?.let { result = result.copy(italic = it) }
        rPr.boolProp("strike")?.let { result = result.copy(strike = it) }
        rPr.w("u")?.let { result = result.copy(underline = it.wAttr("val") != "none") }
        rPr.w("rFonts")?.let { fonts ->
            (fonts.wAttr("ascii") ?: fonts.wAttr("hAnsi") ?: fonts.wAttr("cs"))?.let {
                result = result.copy(fontName = it)
            }
        }
        rPr.wVal("sz")?.toFloatOrNull()?.let { result = result.copy(sizePt = (it / 2f).coerceIn(4f, 200f)) }
        rPr.wVal("color")?.takeIf { it != "auto" }?.let { result = result.copy(colorHex = it) }
        return result
    }
}
