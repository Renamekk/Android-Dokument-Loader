package com.renamekk.convertor.editor

import android.content.res.AssetManager
import android.graphics.Paint
import android.graphics.Typeface
import java.util.concurrent.ConcurrentHashMap

/**
 * Text measurement for the editor, backed by the very fonts the PDF writer embeds.
 *
 * This is what makes the editor honestly WYSIWYG. The same PT Sans / PT Serif / PT Mono
 * TTFs that go into the PDF are loaded here as Android typefaces, so a line that fits on
 * screen fits in the exported file: both sides read advance widths out of the same `hmtx`
 * table. Measuring with a system font and writing with an embedded one is exactly how
 * "it looked right in the app" turns into a broken PDF.
 */
class DocFonts(private val assets: AssetManager?) {

    private val cache = ConcurrentHashMap<String, Typeface>()

    fun assetName(family: EdFont, bold: Boolean, italic: Boolean): String = when (family) {
        EdFont.SANS -> "PTSans-${suffix(bold, italic)}.ttf"
        EdFont.SERIF -> "PTSerif-${suffix(bold, italic)}.ttf"
        // PT Mono ships one weight; bold and italic fall back to it, as in the PDF writer.
        EdFont.MONO -> "PTMono-Regular.ttf"
    }

    private fun suffix(bold: Boolean, italic: Boolean): String = when {
        bold && italic -> "BoldItalic"
        bold -> "Bold"
        italic -> "Italic"
        else -> "Regular"
    }

    fun typeface(family: EdFont, bold: Boolean, italic: Boolean): Typeface {
        val name = assetName(family, bold, italic)
        return cache.getOrPut(name) {
            val loaded = assets?.let { runCatching { Typeface.createFromAsset(it, "fonts/$name") }.getOrNull() }
            loaded ?: fallback(family, bold, italic)
        }
    }

    /** Unit tests and previews run without an AssetManager; system faces keep them working. */
    private fun fallback(family: EdFont, bold: Boolean, italic: Boolean): Typeface {
        val base = when (family) {
            EdFont.SANS -> Typeface.SANS_SERIF
            EdFont.SERIF -> Typeface.SERIF
            EdFont.MONO -> Typeface.MONOSPACE
        }
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(base, style)
    }
}

/**
 * Measures and configures paints for a [EdSpan].
 *
 * Layout runs off the main thread while the canvas draws on it, so the working `Paint` is
 * thread-local rather than shared: two threads configuring one Paint produced text that
 * measured at one size and drew at another.
 */
open class DocMetrics(val fonts: DocFonts) {

    private val local = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG) }

    /**
     * A paint ready to draw [span] at [scale] screen pixels per point.
     *
     * The returned instance is reused on the calling thread; configure, draw, forget.
     */
    fun paint(span: EdSpan, scale: Float = 1f): Paint {
        val p = local.get()!!
        p.reset()
        p.isAntiAlias = true
        p.typeface = fonts.typeface(span.family, span.bold, span.italic)
        p.textSize = span.sizePt * scale
        p.color = span.colorArgb
        p.isSubpixelText = true
        return p
    }

    // The three measurement calls are open so tests can substitute deterministic numbers:
    // the JVM test runtime has no real text shaper and reports every string as zero wide,
    // which would silently turn any layout assertion into a tautology.

    open fun width(text: String, span: EdSpan): Float {
        if (text.isEmpty()) return 0f
        return paint(span).measureText(text)
    }

    /** Distance from the baseline to the top of the tallest glyph, positive. */
    open fun ascent(span: EdSpan): Float = -paint(span).fontMetrics.ascent

    /** Distance from the baseline to the bottom of the deepest glyph, positive. */
    open fun descent(span: EdSpan): Float = paint(span).fontMetrics.descent
}
