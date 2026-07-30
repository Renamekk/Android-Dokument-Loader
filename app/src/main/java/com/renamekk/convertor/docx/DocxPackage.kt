package com.renamekk.convertor.docx

import com.renamekk.convertor.core.DocError
import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * A .docx is an OPC (ZIP) package. This class keeps every part exactly as it was read and
 * only replaces the specific parts we edit.
 *
 * That is the mechanism behind the guarantee that untouched content — styles, headers,
 * footers, footnotes, embedded objects, custom XML, anything we do not model — survives a
 * save byte-for-byte instead of being silently dropped by a "parse to text, write fresh
 * file" round trip.
 */
class DocxPackage private constructor(
    private val parts: LinkedHashMap<String, ByteArray>,
) {

    val partNames: Set<String> get() = parts.keys

    fun bytes(name: String): ByteArray? = parts[name]

    fun put(name: String, data: ByteArray) {
        parts[name] = data
    }

    fun remove(name: String) {
        parts.remove(name)
    }

    fun has(name: String): Boolean = parts.containsKey(name)

    /** Parses a part as namespace-aware XML. */
    fun xml(name: String): Document? {
        val data = parts[name] ?: return null
        return try {
            documentBuilder().parse(ByteArrayInputStream(data))
        } catch (e: Exception) {
            throw DocError.Corrupted("part '$name' is not valid XML: ${e.message}", e)
        }
    }

    fun putXml(name: String, doc: Document) {
        put(name, serialize(doc))
    }

    fun write(target: File) {
        target.outputStream().use { write(it) }
    }

    fun write(out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            // [Content_Types].xml must be the first part of an OPC package.
            val ordered = parts.keys.sortedBy { if (it == CONTENT_TYPES) 0 else 1 }
            for (name in ordered) {
                val data = parts[name] ?: continue
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
            zip.finish()
        }
    }

    fun copy(): DocxPackage = DocxPackage(LinkedHashMap(parts))

    companion object {
        const val DOCUMENT = "word/document.xml"
        const val DOCUMENT_RELS = "word/_rels/document.xml.rels"
        const val CONTENT_TYPES = "[Content_Types].xml"
        const val STYLES = "word/styles.xml"
        const val NUMBERING = "word/numbering.xml"

        /** Guards against zip-bombs and traversal in maliciously crafted files. */
        private const val MAX_TOTAL_BYTES = 400L * 1024 * 1024
        private const val MAX_PARTS = 5000

        @Throws(DocError::class)
        fun read(file: File): DocxPackage = file.inputStream().use { read(it.readBytes()) }

        @Throws(DocError::class)
        fun read(data: ByteArray): DocxPackage {
            val parts = LinkedHashMap<String, ByteArray>()
            var total = 0L
            try {
                ZipInputStream(ByteArrayInputStream(data)).use { zip ->
                    while (true) {
                        val entry: ZipEntry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val name = entry.name
                        if (name.contains("..") || name.startsWith("/") || name.contains('\\')) {
                            throw DocError.Corrupted("unsafe entry name '$name'")
                        }
                        if (parts.size >= MAX_PARTS) {
                            throw DocError.Corrupted("package has too many parts")
                        }
                        val buffer = ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(chunk)
                            if (n < 0) break
                            total += n
                            if (total > MAX_TOTAL_BYTES) {
                                throw DocError.TooLarge(total, MAX_TOTAL_BYTES)
                            }
                            buffer.write(chunk, 0, n)
                        }
                        parts[name] = buffer.toByteArray()
                    }
                }
            } catch (e: DocError) {
                throw e
            } catch (e: ZipException) {
                throw DocError.Corrupted("not a readable DOCX package: ${e.message}", e)
            } catch (e: Exception) {
                throw DocError.Corrupted("could not read the DOCX package: ${e.message}", e)
            }

            if (!parts.containsKey(DOCUMENT)) {
                throw DocError.Corrupted("missing $DOCUMENT — this is not a Word document")
            }
            return DocxPackage(parts)
        }

        fun empty(): DocxPackage = DocxPackage(LinkedHashMap())

        fun documentBuilder() = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            // A Word document never needs external entities; refusing them blocks XXE.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }.newDocumentBuilder()

        fun serialize(doc: Document): ByteArray {
            val out = ByteArrayOutputStream()
            val transformer = TransformerFactory.newInstance().newTransformer().apply {
                setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                setOutputProperty(OutputKeys.INDENT, "no")
                setOutputProperty(OutputKeys.STANDALONE, "yes")
            }
            transformer.transform(DOMSource(doc), StreamResult(out))
            return out.toByteArray()
        }
    }
}
