package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File

/** Page-level document surgery: insert, delete, rotate, duplicate, reorder, merge, split. */
object PdfPageOps {

    fun addBlankPage(doc: PDDocument, atIndex: Int, template: PDPage? = null): PDPage {
        val size = template?.mediaBox ?: doc.getPage(0.coerceAtMost(doc.numberOfPages - 1))
            ?.mediaBox ?: PDRectangle.A4
        val page = PDPage(PDRectangle(size.width, size.height))
        val pages = doc.pages
        if (atIndex >= doc.numberOfPages) {
            doc.addPage(page)
        } else {
            pages.insertBefore(page, doc.getPage(atIndex.coerceAtLeast(0)))
        }
        return page
    }

    @Throws(DocError::class)
    fun deletePage(doc: PDDocument, index: Int) {
        if (doc.numberOfPages <= 1) {
            throw DocError.EditNotPossible("a PDF must keep at least one page")
        }
        requireIndex(doc, index)
        doc.removePage(index)
    }

    fun rotatePage(doc: PDDocument, index: Int, degrees: Int) {
        requireIndex(doc, index)
        val page = doc.getPage(index)
        page.rotation = ((page.rotation + degrees) % 360 + 360) % 360
    }

    /**
     * Duplicates a page. The copy shares the same content stream objects, which is safe
     * because every editing operation in this app replaces a page's contents wholesale
     * rather than mutating the stream in place.
     */
    fun duplicatePage(doc: PDDocument, index: Int): PDPage {
        requireIndex(doc, index)
        val source = doc.getPage(index)
        val copy = PDPage(com.tom_roush.pdfbox.cos.COSDictionary(source.cosObject))
        doc.pages.insertAfter(copy, source)
        return copy
    }

    fun movePage(doc: PDDocument, from: Int, to: Int) {
        requireIndex(doc, from)
        if (from == to) return
        val target = to.coerceIn(0, doc.numberOfPages - 1)
        val page = doc.getPage(from)
        doc.pages.remove(page)
        val anchor = doc.getPage(target.coerceAtMost(doc.numberOfPages - 1))
        if (target >= doc.numberOfPages) doc.pages.add(page)
        else if (to > from) doc.pages.insertAfter(page, anchor)
        else doc.pages.insertBefore(page, anchor)
    }

    /** Merges several PDFs, preserving page order. */
    @Throws(DocError::class)
    fun merge(sources: List<File>, target: File) {
        if (sources.size < 2) throw DocError.EditNotPossible("merging needs at least two documents")
        val merger = PDFMergerUtility()
        merger.destinationFileName = target.absolutePath
        sources.forEach { merger.addSource(it) }
        try {
            merger.mergeDocuments(null)
        } catch (e: Throwable) {
            throw DocError.Io("could not merge the documents: ${e.message}", e)
        }
    }

    /** Extracts the given 1-based pages into a new document. */
    @Throws(DocError::class)
    fun extractPages(source: PDDocument, pages: List<Int>, fonts: FontLibrary, target: File) {
        val wanted = pages.filter { it in 1..source.numberOfPages }.distinct().sorted()
        if (wanted.isEmpty()) throw DocError.EditNotPossible("no valid pages were selected")
        PDDocument().use { out ->
            wanted.forEach { out.addPage(source.getPage(it - 1)) }
            PdfIo.save(out, fonts, target)
        }
    }

    /**
     * Encrypts with a user password (needed to open) and an owner password (needed to
     * change permissions). Both default to the same value when only one is supplied.
     */
    fun protect(doc: PDDocument, userPassword: String, ownerPassword: String = userPassword) {
        val permissions = AccessPermission()
        val policy = StandardProtectionPolicy(ownerPassword, userPassword, permissions)
        policy.encryptionKeyLength = 128
        doc.protect(policy)
    }

    private fun requireIndex(doc: PDDocument, index: Int) {
        if (index < 0 || index >= doc.numberOfPages) {
            throw DocError.EditNotPossible("page ${index + 1} does not exist")
        }
    }
}
