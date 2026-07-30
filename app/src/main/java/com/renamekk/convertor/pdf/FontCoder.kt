package com.renamekk.convertor.pdf

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import java.io.ByteArrayOutputStream

/**
 * Bidirectional coder for a font that already lives inside a document.
 *
 * PDFBox can decode any embedded font, but it refuses to *encode* with one it did not
 * create. That matters a lot here: if the glyphs we need are already present in the
 * document's own subset, rewriting the text with the original font preserves the exact
 * typeface, and the existing ToUnicode CMap keeps the result searchable and copyable.
 *
 * We therefore rebuild the reverse mapping ourselves from the font's ToUnicode data.
 * Only when the required characters genuinely are not in the subset do we fall back to
 * embedding a new font.
 */
class FontCoder private constructor(
    val font: PDFont,
    private val unicodeToCode: Map<Int, Int>,
    /** Bytes emitted per code. 1 for simple fonts, 2 for Identity-H composite fonts. */
    private val bytesPerCode: Int,
) {

    val canWrite: Boolean get() = bytesPerCode > 0 && unicodeToCode.isNotEmpty()

    fun canEncode(text: String): Boolean {
        if (!canWrite) return false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!unicodeToCode.containsKey(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    /** Returns the raw string bytes for [text], or null when this font cannot represent it. */
    fun encode(text: String): ByteArray? {
        if (!canWrite) return null
        val out = ByteArrayOutputStream(text.length * bytesPerCode)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val code = unicodeToCode[cp] ?: return null
            when (bytesPerCode) {
                1 -> out.write(code and 0xFF)
                2 -> {
                    out.write((code shr 8) and 0xFF)
                    out.write(code and 0xFF)
                }
                else -> return null
            }
            i += Character.charCount(cp)
        }
        return out.toByteArray()
    }

    /** Glyph advance in 1/1000 text-space units. */
    fun widthMille(code: Int): Float = try {
        font.getWidth(code)
    } catch (e: Exception) {
        DEFAULT_WIDTH
    }

    /** Total advance of [text] in 1/1000 units, or null when it cannot be encoded. */
    fun widthOfMille(text: String): Float? {
        if (!canWrite) return null
        var total = 0f
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val code = unicodeToCode[cp] ?: return null
            total += widthMille(code)
            i += Character.charCount(cp)
        }
        return total
    }

    companion object {
        const val DEFAULT_WIDTH = 500f

        private val cache = HashMap<PDFont, FontCoder>()

        @Synchronized
        fun of(font: PDFont): FontCoder = cache.getOrPut(font) { build(font) }

        @Synchronized
        fun clearCache() = cache.clear()

        private fun build(font: PDFont): FontCoder {
            // Type 3 fonts draw glyphs with arbitrary content streams; there is no safe
            // way to synthesise new glyphs, so they are read-only for us.
            if (font is PDType3Font) return FontCoder(font, emptyMap(), 0)

            val bytesPerCode = when {
                font is PDType0Font -> if (isIdentityEncoded(font)) 2 else 0
                font is PDSimpleFont -> 1
                else -> 0
            }
            if (bytesPerCode == 0) return FontCoder(font, emptyMap(), 0)

            val limit = if (bytesPerCode == 1) 0xFF else 0xFFFF
            val map = HashMap<Int, Int>(if (bytesPerCode == 1) 256 else 2048)
            for (code in 0..limit) {
                val unicode = try {
                    font.toUnicode(code)
                } catch (e: Exception) {
                    null
                } ?: continue
                if (unicode.isEmpty()) continue
                // Only single-codepoint mappings are safely reversible; a ligature that
                // decodes to "fi" must not be produced from a bare 'f'.
                val cp = unicode.codePointAt(0)
                if (Character.charCount(cp) != unicode.length) continue
                // Keep the lowest code for a given character for determinism.
                map.putIfAbsent(cp, code)
            }
            return FontCoder(font, map, bytesPerCode)
        }

        /**
         * Identity-H/V map a 2-byte code straight onto the CID, which is the only
         * composite encoding we can safely synthesise bytes for.
         */
        private fun isIdentityEncoded(font: PDType0Font): Boolean {
            val encoding = font.cosObject.getDictionaryObject(COSName.ENCODING)
            val name = (encoding as? COSName)?.name ?: return false
            return name == "Identity-H" || name == "Identity-V"
        }

        /** Heuristics used when we must substitute: read weight/slant out of the font name. */
        fun looksBold(font: PDFont?): Boolean {
            val n = font?.name?.lowercase() ?: return false
            return n.contains("bold") || n.contains("black") || n.contains("heavy") || n.contains("semib")
        }

        fun looksItalic(font: PDFont?): Boolean {
            val n = font?.name?.lowercase() ?: return false
            return n.contains("italic") || n.contains("oblique")
        }
    }
}
