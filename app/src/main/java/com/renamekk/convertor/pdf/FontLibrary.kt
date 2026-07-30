package com.renamekk.convertor.pdf

import android.content.res.AssetManager
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap

enum class FontFamily { SANS, SERIF, MONO }

/**
 * Supplies the raw TTF bytes. Backed by APK assets on device and by plain files in
 * JVM unit tests, so the exact same font pipeline is exercised in both.
 */
fun interface FontSource {
    fun open(assetName: String): InputStream
}

class AssetFontSource(private val assets: AssetManager) : FontSource {
    override fun open(assetName: String): InputStream = assets.open("fonts/$assetName")
}

class DirectoryFontSource(private val dir: File) : FontSource {
    override fun open(assetName: String): InputStream = File(dir, assetName).inputStream()
}

/**
 * Every font we embed is a full-coverage Cyrillic TTF (PT Sans / PT Serif / PT Mono,
 * SIL OFL 1.1). Embedding a real font with a generated ToUnicode CMap is what makes
 * edited Russian text render, search and copy correctly instead of turning into boxes.
 *
 * PT Serif and PT Sans are the safest general substitutes for Times New Roman and
 * Arial/Calibri in Russian documents.
 */
class FontLibrary(private val source: FontSource) {

    private val cache: MutableMap<PDDocument, MutableMap<String, PDType0Font>> =
        Collections.synchronizedMap(WeakHashMap())

    /** Fonts we encoded text with ourselves; only these need subsetting driven by us. */
    private val used: MutableMap<PDDocument, MutableSet<PDType0Font>> =
        Collections.synchronizedMap(WeakHashMap())

    /**
     * Fonts handed to a `PDPageContentStream`. PDFBox already schedules those for
     * subsetting, and calling [PDType0Font.subset] twice throws, so we must not touch them.
     */
    private val pdfBoxManaged: MutableMap<PDDocument, MutableSet<PDType0Font>> =
        Collections.synchronizedMap(WeakHashMap())

    private val bytesCache = HashMap<String, ByteArray>()

    fun assetName(family: FontFamily, bold: Boolean, italic: Boolean): String = when (family) {
        FontFamily.SANS -> "PTSans-${styleSuffix(bold, italic)}.ttf"
        FontFamily.SERIF -> "PTSerif-${styleSuffix(bold, italic)}.ttf"
        // PT Mono ships a single weight; bold/italic fall back to it.
        FontFamily.MONO -> "PTMono-Regular.ttf"
    }

    private fun styleSuffix(bold: Boolean, italic: Boolean): String = when {
        bold && italic -> "BoldItalic"
        bold -> "Bold"
        italic -> "Italic"
        else -> "Regular"
    }

    @Synchronized
    fun rawBytes(family: FontFamily, bold: Boolean, italic: Boolean): ByteArray {
        val name = assetName(family, bold, italic)
        return bytesCache.getOrPut(name) {
            source.open(name).use { it.readBytes() }
        }
    }

    /**
     * Loads (and caches per document) an embedded Type0 font.
     *
     * [subset] must be true only when the font is written through a
     * `PDPageContentStream`, because PDFBox then owns the whole subsetting step and keeps
     * the emitted codes and the generated ToUnicode CMap consistent (both GID based).
     *
     * When we emit content-stream tokens ourselves we pass false and embed the full font.
     * Driving `subset()` by hand renumbers the CIDs to code points while `encode()` has
     * already handed us GID based codes, and the two no longer agree — the saved text then
     * extracts as mojibake. Full embedding costs a few hundred KB per substituted face and
     * is always correct.
     */
    fun embed(
        doc: PDDocument,
        family: FontFamily,
        bold: Boolean = false,
        italic: Boolean = false,
        subset: Boolean = true,
    ): PDType0Font {
        val key = assetName(family, bold, italic) + if (subset) "" else "#full"
        val perDoc = cache.getOrPut(doc) { Collections.synchronizedMap(HashMap()) }
        return perDoc.getOrPut(key) {
            PDType0Font.load(doc, ByteArrayInputStream(rawBytes(family, bold, italic)), subset)
        }
    }

    /**
     * Encodes text with an embedded font and records the font as used.
     *
     * Always go through this instead of [PDType0Font.encode] directly: PDFBox only builds
     * the ToUnicode CMap for a subsetting font when [PDType0Font.subset] runs, and it
     * normally schedules that from `PDPageContentStream.setFont`. We write content-stream
     * tokens ourselves, so nothing would schedule it and the saved text would carry no
     * Unicode mapping at all — the classic "edited Cyrillic turns into boxes" failure.
     */
    fun encode(doc: PDDocument, font: PDType0Font, text: String): ByteArray {
        val bytes = font.encode(text)
        used.getOrPut(doc) { Collections.synchronizedSet(HashSet()) }.add(font)
        return bytes
    }

    /**
     * Records that PDFBox itself will subset this font, because it was given to a
     * `PDPageContentStream`. Call this from every content-stream based writer.
     */
    fun markManagedByPdfBox(doc: PDDocument, font: PDType0Font) {
        pdfBoxManaged.getOrPut(doc) { Collections.synchronizedSet(HashSet()) }.add(font)
    }

    /** Must run immediately before [PDDocument.save] for any document we embedded into. */
    fun finalizeSubsets(doc: PDDocument) {
        val fonts = used[doc]?.toList() ?: return
        val managed = pdfBoxManaged[doc].orEmpty()
        fonts.forEach { font ->
            if (font !in managed && font.willBeSubset()) {
                runCatching { font.subset() }
            }
        }
    }

    fun release(doc: PDDocument) {
        cache.remove(doc)
        used.remove(doc)
        pdfBoxManaged.remove(doc)
    }

    /** Maps a Word font name onto the closest family we can embed. */
    fun resolveFamily(name: String?): FontFamily {
        val n = name?.lowercase(Locale.ROOT)?.trim() ?: return FontFamily.SANS
        return when {
            MONO_HINTS.any { n.contains(it) } -> FontFamily.MONO
            SERIF_HINTS.any { n.contains(it) } -> FontFamily.SERIF
            else -> FontFamily.SANS
        }
    }

    private companion object {
        val SERIF_HINTS = listOf(
            "times", "serif", "georgia", "garamond", "book antiqua", "palatino",
            "cambria", "constantia", "minion", "pt serif", "droid serif", "noto serif",
            "liberation serif",
        )
        val MONO_HINTS = listOf("courier", "mono", "consolas", "menlo", "monaco")
    }
}
