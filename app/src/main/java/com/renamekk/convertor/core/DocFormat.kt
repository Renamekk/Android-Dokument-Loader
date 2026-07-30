package com.renamekk.convertor.core

import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * The three document formats this application supports. Nothing else is ever claimed,
 * opened or produced.
 */
enum class DocFormat(val mime: String, val extension: String, val displayName: String) {
    PDF("application/pdf", "pdf", "PDF"),
    DOC("application/msword", "doc", "DOC"),
    DOCX(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "docx",
        "DOCX",
    );

    val isWord: Boolean get() = this == DOC || this == DOCX

    companion object {
        private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46) // %PDF
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B) // PK
        private val OLE2_MAGIC = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
        )

        fun fromExtension(name: String?): DocFormat? {
            val ext = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.extension == ext }
        }

        fun fromMime(mime: String?): DocFormat? {
            if (mime == null) return null
            val normalized = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { it.mime == normalized }
        }

        /**
         * Content sniffing. This is authoritative: file managers routinely hand out
         * `application/octet-stream`, and extensions lie.
         *
         * Reads at most [SNIFF_LEN] bytes and never throws on malformed input.
         */
        const val SNIFF_LEN = 8 * 1024

        fun sniff(head: ByteArray, length: Int = head.size): DocFormat? {
            if (length <= 0) return null
            if (startsWith(head, length, OLE2_MAGIC)) return DOC
            // A PDF header is allowed to sit behind a small amount of junk.
            val pdfAt = indexOf(head, minOf(length, 1024), PDF_MAGIC)
            if (pdfAt >= 0) return PDF
            if (startsWith(head, length, ZIP_MAGIC)) {
                // Distinguish a WordprocessingML package from any other ZIP.
                return if (looksLikeWordZip(head, length)) DOCX else null
            }
            return null
        }

        fun sniff(stream: InputStream): DocFormat? {
            val buf = ByteArray(SNIFF_LEN)
            var read = 0
            while (read < buf.size) {
                val n = stream.read(buf, read, buf.size - read)
                if (n <= 0) break
                read += n
            }
            return sniff(buf, read)
        }

        fun sniff(file: File): DocFormat? =
            runCatching { file.inputStream().use { sniff(it) } }.getOrNull()

        /**
         * Best-effort resolution combining content, MIME and file name. Content wins;
         * the other two only fill in when sniffing is inconclusive.
         *
         * A ZIP that is not a Word package deliberately resolves to `null` so we never
         * advertise support for XLSX/PPTX/ODT.
         */
        fun resolve(head: ByteArray?, headLength: Int, mime: String?, name: String?): DocFormat? {
            val sniffed = head?.let { sniff(it, headLength) }
            if (sniffed != null) return sniffed
            if (head != null && headLength >= 2 && startsWith(head, headLength, ZIP_MAGIC)) {
                // A ZIP whose local headers did not reveal `word/` within the sniff window.
                // Only trust the declared type, never the bare extension.
                return if (fromMime(mime) == DOCX) DOCX else null
            }
            return fromMime(mime) ?: fromExtension(name)
        }

        /**
         * ZIP local file headers store the entry name in clear text right after the
         * 30-byte header, so the first entries of an OOXML package are visible in the
         * sniff window. Word packages always carry `word/document.xml`.
         */
        private fun looksLikeWordZip(head: ByteArray, length: Int): Boolean {
            val text = String(head, 0, length, Charsets.ISO_8859_1)
            if (text.contains("word/document.xml")) return true
            if (text.contains("word/_rels/document.xml.rels")) return true
            // Reject the sibling OOXML formats explicitly.
            if (text.contains("xl/workbook.xml") || text.contains("ppt/presentation.xml")) return false
            if (text.contains("mimetypeapplication/vnd.oasis.opendocument")) return false
            return false
        }

        private fun startsWith(data: ByteArray, length: Int, prefix: ByteArray): Boolean {
            if (length < prefix.size) return false
            for (i in prefix.indices) if (data[i] != prefix[i]) return false
            return true
        }

        private fun indexOf(data: ByteArray, length: Int, needle: ByteArray): Int {
            if (length < needle.size) return -1
            outer@ for (i in 0..length - needle.size) {
                for (j in needle.indices) if (data[i + j] != needle[j]) continue@outer
                return i
            }
            return -1
        }
    }
}
