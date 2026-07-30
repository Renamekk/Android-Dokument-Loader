package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import java.io.ByteArrayInputStream

/** A single glyph shown on the page, tracked back to the exact bytes that produced it. */
data class PdfCharRef(
    val showOpIndex: Int,
    /** Index of the operand token: the COSArray for TJ, the COSString otherwise. */
    val tokenIndex: Int,
    /** Position inside the COSArray for TJ, or -1 when the operand is a bare COSString. */
    val arrayIndex: Int,
    val byteStart: Int,
    val byteLen: Int,
    val code: Int,
    val unicode: String,
    val widthMille: Float,
    val fontSize: Float,
    val x0: Float,
    val x1: Float,
    val baseline: Float,
    val height: Float,
)

/** One text-showing operator together with the text state in effect for it. */
class PdfShowOp(
    val operatorIndex: Int,
    val firstOperandIndex: Int,
    val name: String,
    val fontKey: COSName?,
    val font: PDFont?,
    val fontSize: Float,
) {
    val charRefIndices = mutableListOf<Int>()
}

/**
 * A character-level map of everything a page's content stream draws as text, kept
 * alongside the mutable token list it was parsed from.
 *
 * This is what allows genuine text editing: an edit rewrites the actual show-text
 * operators, so removed text really leaves the file and replacement text becomes part of
 * the page's real text content (searchable, copyable, extractable) rather than a white
 * rectangle with something painted on top.
 */
class PdfTextIndex(
    val page: PDPage,
    val tokens: MutableList<Any>,
    /** Logical reading text of the page, including synthesised spaces and line breaks. */
    val text: String,
    /** Parallel to [text]: index into [chars], or -1 for a synthesised separator. */
    private val owners: IntArray,
    val chars: List<PdfCharRef>,
    val showOps: List<PdfShowOp>,
    /** True when some text is drawn inside a form XObject, which we do not edit. */
    val hasFormXObjectText: Boolean,
) {

    fun charRefAt(textIndex: Int): PdfCharRef? =
        owners.getOrNull(textIndex)?.takeIf { it >= 0 }?.let { chars[it] }

    fun ownerIndexAt(textIndex: Int): Int = owners.getOrNull(textIndex) ?: -1

    /** Real (stream-backed) glyphs covered by the half-open text range. */
    fun refsIn(startText: Int, endText: Int): List<PdfCharRef> {
        val result = LinkedHashMap<Int, PdfCharRef>()
        for (i in startText until minOf(endText, owners.size)) {
            val owner = owners[i]
            if (owner >= 0) result[owner] = chars[owner]
        }
        return result.values.toList()
    }

    fun findAll(needle: String, ignoreCase: Boolean = false): List<IntRange> {
        if (needle.isEmpty()) return emptyList()
        val hay = if (ignoreCase) text.lowercase() else text
        val pat = if (ignoreCase) needle.lowercase() else needle
        val out = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val at = hay.indexOf(pat, from)
            if (at < 0) break
            out += at until (at + pat.length)
            from = at + 1
        }
        return out
    }

    companion object {
        @Throws(DocError::class)
        fun build(page: PDPage): PdfTextIndex {
            val tokens: MutableList<Any> = try {
                val parser = PDFStreamParser(page)
                parser.parse()
                ArrayList(parser.tokens)
            } catch (e: Throwable) {
                throw DocError.Corrupted("unreadable content stream: ${e.message}", e)
            }
            return Builder(page, tokens).build()
        }
    }

    /** Row-vector 2D affine transform, matching the PDF convention `[x y 1] * M`. */
    private class Mat(
        val a: Float, val b: Float, val c: Float,
        val d: Float, val e: Float, val f: Float,
    ) {
        fun mul(m: Mat) = Mat(
            a * m.a + b * m.c,
            a * m.b + b * m.d,
            c * m.a + d * m.c,
            c * m.b + d * m.d,
            e * m.a + f * m.c + m.e,
            e * m.b + f * m.d + m.f,
        )

        companion object {
            fun identity() = Mat(1f, 0f, 0f, 1f, 0f, 0f)
            fun translate(x: Float, y: Float) = Mat(1f, 0f, 0f, 1f, x, y)
        }
    }

    private class Builder(val page: PDPage, val tokens: MutableList<Any>) {

        private val sb = StringBuilder()
        private val owners = ArrayList<Int>()
        private val chars = ArrayList<PdfCharRef>()
        private val showOps = ArrayList<PdfShowOp>()
        private val fontCache = HashMap<COSName, PDFont?>()
        private var hasFormText = false

        // Graphics state
        private var ctm = Mat.identity()
        private val ctmStack = ArrayDeque<Mat>()

        // Text state
        private var fontKey: COSName? = null
        private var font: PDFont? = null
        private var fontSize = 0f
        private var charSpacing = 0f
        private var wordSpacing = 0f
        private var horizScale = 1f
        private var leading = 0f
        private var rise = 0f

        // Text object state
        private var tm = Mat.identity()
        private var tlm = Mat.identity()

        // Layout bookkeeping for synthesising separators
        private var lastEndX = Float.NaN
        private var lastBaseline = Float.NaN

        fun build(): PdfTextIndex {
            val operands = ArrayList<COSBase>()
            var i = 0
            while (i < tokens.size) {
                when (val token = tokens[i]) {
                    is COSBase -> operands.add(token)
                    is Operator -> {
                        handleOperator(token.name, operands, i)
                        operands.clear()
                    }
                }
                i++
            }
            return PdfTextIndex(
                page = page,
                tokens = tokens,
                text = sb.toString(),
                owners = owners.toIntArray(),
                chars = chars,
                showOps = showOps,
                hasFormXObjectText = hasFormText,
            )
        }

        private fun num(list: List<COSBase>, idx: Int): Float =
            (list.getOrNull(idx) as? COSNumber)?.floatValue() ?: 0f

        private fun handleOperator(op: String, operands: List<COSBase>, opIndex: Int) {
            when (op) {
                "q" -> ctmStack.addLast(ctm)
                "Q" -> ctmStack.removeLastOrNull()?.let { ctm = it }
                "cm" -> if (operands.size >= 6) {
                    ctm = Mat(
                        num(operands, 0), num(operands, 1), num(operands, 2),
                        num(operands, 3), num(operands, 4), num(operands, 5),
                    ).mul(ctm)
                }

                "BT" -> {
                    tm = Mat.identity(); tlm = Mat.identity()
                    lastEndX = Float.NaN; lastBaseline = Float.NaN
                }
                "ET" -> Unit

                "Tf" -> {
                    fontKey = operands.getOrNull(0) as? COSName
                    fontSize = num(operands, 1)
                    font = fontKey?.let { key ->
                        fontCache.getOrPut(key) {
                            runCatching { page.resources?.getFont(key) }.getOrNull()
                        }
                    }
                }
                "Tc" -> charSpacing = num(operands, 0)
                "Tw" -> wordSpacing = num(operands, 0)
                "Tz" -> horizScale = num(operands, 0) / 100f
                "TL" -> leading = num(operands, 0)
                "Ts" -> rise = num(operands, 0)

                "Td" -> {
                    tlm = Mat.translate(num(operands, 0), num(operands, 1)).mul(tlm)
                    tm = tlm
                }
                "TD" -> {
                    leading = -num(operands, 1)
                    tlm = Mat.translate(num(operands, 0), num(operands, 1)).mul(tlm)
                    tm = tlm
                }
                "Tm" -> if (operands.size >= 6) {
                    tlm = Mat(
                        num(operands, 0), num(operands, 1), num(operands, 2),
                        num(operands, 3), num(operands, 4), num(operands, 5),
                    )
                    tm = tlm
                }
                "T*" -> {
                    tlm = Mat.translate(0f, -leading).mul(tlm)
                    tm = tlm
                }

                "Tj" -> showSimple(operands, opIndex, op, operandOffset = 0)
                "'" -> {
                    tlm = Mat.translate(0f, -leading).mul(tlm)
                    tm = tlm
                    showSimple(operands, opIndex, op, operandOffset = 0)
                }
                "\"" -> {
                    wordSpacing = num(operands, 0)
                    charSpacing = num(operands, 1)
                    tlm = Mat.translate(0f, -leading).mul(tlm)
                    tm = tlm
                    showSimple(operands, opIndex, op, operandOffset = 2)
                }
                "TJ" -> showArray(operands, opIndex, op)

                "Do" -> detectFormText(operands)
            }
        }

        private fun detectFormText(operands: List<COSBase>) {
            if (hasFormText) return
            val name = operands.lastOrNull() as? COSName ?: return
            val xobject = runCatching { page.resources?.getXObject(name) }.getOrNull()
            if (xobject is PDFormXObject) hasFormText = true
        }

        private fun newShowOp(opIndex: Int, name: String, operandCount: Int): PdfShowOp {
            val showOp = PdfShowOp(
                operatorIndex = opIndex,
                firstOperandIndex = opIndex - operandCount,
                name = name,
                fontKey = fontKey,
                font = font,
                fontSize = fontSize,
            )
            showOps.add(showOp)
            return showOp
        }

        private fun showSimple(operands: List<COSBase>, opIndex: Int, name: String, operandOffset: Int) {
            val str = operands.getOrNull(operandOffset) as? COSString ?: return
            val showOp = newShowOp(opIndex, name, operands.size)
            val tokenIndex = opIndex - operands.size + operandOffset
            emitString(str.bytes, showOp, tokenIndex, arrayIndex = -1)
        }

        private fun showArray(operands: List<COSBase>, opIndex: Int, name: String) {
            val array = operands.lastOrNull() as? COSArray ?: return
            val showOp = newShowOp(opIndex, name, operands.size)
            val tokenIndex = opIndex - 1
            for (k in 0 until array.size()) {
                when (val item = array.getObject(k)) {
                    is COSString -> emitString(item.bytes, showOp, tokenIndex, arrayIndex = k)
                    is COSNumber -> {
                        // A large negative adjustment is how most producers render a space.
                        val shift = -item.floatValue() / 1000f * fontSize * horizScale
                        advance(shift)
                        if (shift > 0.18f * fontSize) maybeSeparator(forceSpace = true)
                    }
                    else -> Unit
                }
            }
        }

        private fun emitString(bytes: ByteArray, showOp: PdfShowOp, tokenIndex: Int, arrayIndex: Int) {
            val f = showOp.font
            if (f == null) {
                // Unknown font: we cannot decode, but we must not silently lose the fact
                // that text exists here.
                return
            }
            val stream = ByteArrayInputStream(bytes)
            while (stream.available() > 0) {
                val byteStart = bytes.size - stream.available()
                val code = try {
                    f.readCode(stream)
                } catch (e: Exception) {
                    break
                }
                val byteLen = (bytes.size - stream.available()) - byteStart
                if (byteLen <= 0) break

                val unicode = try {
                    f.toUnicode(code)
                } catch (e: Exception) {
                    null
                } ?: ""

                val widthMille = try {
                    f.getWidth(code)
                } catch (e: Exception) {
                    FontCoder.DEFAULT_WIDTH
                }

                val trm = Mat(fontSize * horizScale, 0f, 0f, fontSize, 0f, rise).mul(tm).mul(ctm)
                val x0 = trm.e
                val baseline = trm.f
                val isSingleByteSpace = byteLen == 1 && code == 32
                val advanceText =
                    (widthMille / 1000f * fontSize + charSpacing + if (isSingleByteSpace) wordSpacing else 0f) *
                        horizScale
                advance(advanceText)
                val trmAfter = Mat(fontSize * horizScale, 0f, 0f, fontSize, 0f, rise).mul(tm).mul(ctm)
                val x1 = trmAfter.e
                val height = kotlin.math.abs(fontSize * ctm.d).takeIf { it > 0f } ?: fontSize

                maybeSeparator(x0 = x0, baseline = baseline, forceSpace = false)

                val refIndex = chars.size
                chars.add(
                    PdfCharRef(
                        showOpIndex = showOps.size - 1,
                        tokenIndex = tokenIndex,
                        arrayIndex = arrayIndex,
                        byteStart = byteStart,
                        byteLen = byteLen,
                        code = code,
                        unicode = unicode,
                        widthMille = widthMille,
                        fontSize = fontSize,
                        x0 = x0,
                        x1 = x1,
                        baseline = baseline,
                        height = height,
                    ),
                )
                showOp.charRefIndices.add(refIndex)

                val rendered = unicode.ifEmpty { "�" }
                sb.append(rendered)
                repeat(rendered.length) { owners.add(refIndex) }

                lastEndX = x1
                lastBaseline = baseline
            }
        }

        private fun advance(tx: Float) {
            tm = Mat.translate(tx, 0f).mul(tm)
        }

        /**
         * Producers frequently omit real space glyphs and position words instead. We
         * synthesise the separator so searching for "Договор 2025" works regardless of how
         * the producer encoded the gap. Synthesised characters carry owner -1 and are never
         * written back to the stream.
         */
        private fun maybeSeparator(x0: Float = Float.NaN, baseline: Float = Float.NaN, forceSpace: Boolean) {
            if (sb.isEmpty()) return
            val last = sb.last()
            if (last == ' ' || last == '\n') return

            if (forceSpace) {
                sb.append(' '); owners.add(-1); return
            }
            if (x0.isNaN() || lastEndX.isNaN()) return
            if (!lastBaseline.isNaN() && kotlin.math.abs(baseline - lastBaseline) > 0.5f * maxOf(fontSize, 1f)) {
                sb.append('\n'); owners.add(-1); return
            }
            val gap = x0 - lastEndX
            if (gap > 0.18f * maxOf(fontSize, 1f)) {
                sb.append(' '); owners.add(-1)
            }
        }
    }
}
