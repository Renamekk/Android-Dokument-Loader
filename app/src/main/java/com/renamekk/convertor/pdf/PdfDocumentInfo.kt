package com.renamekk.convertor.pdf

import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.IOException

/** Everything the UI needs to know about a PDF before deciding what it may offer. */
data class PdfFacts(
    val pageCount: Int,
    val encrypted: Boolean,
    val hasDigitalSignature: Boolean,
    val hasAcroForm: Boolean,
    /** Pages (1-based) that carry no extractable text at all. */
    val pagesWithoutText: List<Int>,
    val textCharacterCount: Int,
    val canModify: Boolean,
) {
    /** A scan is a document where essentially nothing has a text layer. */
    val isScanned: Boolean
        get() = pageCount > 0 && pagesWithoutText.size == pageCount && textCharacterCount < 20

    val isPartiallyScanned: Boolean
        get() = pagesWithoutText.isNotEmpty() && !isScanned

    fun warnings(): List<DocWarning> = buildList {
        if (hasDigitalSignature) {
            add(
                DocWarning(
                    DocWarning.Code.DIGITAL_SIGNATURE,
                    "the document carries a cryptographic digital signature; any change will invalidate it",
                ),
            )
        }
        if (isScanned) {
            add(
                DocWarning(
                    DocWarning.Code.SCANNED_PDF,
                    "this document has no text layer — it is a scan; text recognition is required before the text can be edited",
                ),
            )
        } else if (isPartiallyScanned) {
            add(
                DocWarning(
                    DocWarning.Code.SCANNED_PDF,
                    "pages ${pagesWithoutText.joinToString(", ")} have no text layer",
                ),
            )
        }
        if (!canModify) {
            add(
                DocWarning(
                    DocWarning.Code.ENCRYPTED_PERMISSIONS,
                    "the document's permissions forbid modification",
                ),
            )
        }
    }
}

object PdfDocumentInfo {

    /**
     * Opens a PDF, translating PDFBox's failure modes into precise errors so the UI can
     * ask for a password instead of showing "something went wrong".
     */
    @Throws(DocError::class)
    fun load(file: File, password: String? = null): PDDocument {
        val doc = try {
            PDDocument.load(file, password ?: "")
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            throw DocError.PasswordRequired(wrongPassword = password != null)
        } catch (e: IOException) {
            throw DocError.Corrupted(e.message ?: "unreadable PDF", e)
        } catch (e: OutOfMemoryError) {
            throw DocError.TooLarge(file.length(), file.length())
        } catch (e: Throwable) {
            throw DocError.Corrupted(e.message ?: e.javaClass.simpleName, e)
        }
        // PDFBox has a lenient recovery path that can "succeed" on a badly damaged file and
        // hand back a document with no usable pages. Treat that as corruption here rather
        // than letting the editor open an empty shell.
        val usable = runCatching { doc.numberOfPages > 0 && doc.getPage(0).mediaBox != null }
            .getOrDefault(false)
        if (!usable) {
            runCatching { doc.close() }
            throw DocError.Corrupted("the file could not be recovered as a readable PDF")
        }
        return doc
    }

    fun inspect(doc: PDDocument): PdfFacts {
        val pageCount = doc.numberOfPages
        val emptyPages = ArrayList<Int>()
        var totalChars = 0

        val stripper = PDFTextStripper()
        for (i in 1..pageCount) {
            val text = try {
                stripper.startPage = i
                stripper.endPage = i
                stripper.getText(doc)
            } catch (e: Throwable) {
                ""
            }
            val meaningful = text.count { !it.isWhitespace() }
            totalChars += meaningful
            if (meaningful == 0) emptyPages.add(i)
        }

        val acroForm: PDAcroForm? = runCatching { doc.documentCatalog?.acroForm }.getOrNull()
        val signatures = runCatching { doc.signatureDictionaries }.getOrNull().orEmpty()

        return PdfFacts(
            pageCount = pageCount,
            encrypted = doc.isEncrypted,
            hasDigitalSignature = signatures.isNotEmpty(),
            hasAcroForm = acroForm != null && acroForm.fields.isNotEmpty(),
            pagesWithoutText = emptyPages,
            textCharacterCount = totalChars,
            canModify = !doc.isEncrypted ||
                runCatching { doc.currentAccessPermission.canModify() }.getOrDefault(true),
        )
    }
}
