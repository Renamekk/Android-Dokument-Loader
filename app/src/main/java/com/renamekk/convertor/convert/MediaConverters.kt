package com.renamekk.convertor.convert

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfIo
import com.renamekk.convertor.scan.ImageOps
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds a PDF where every input image becomes one page. Pages keep the image's
 * aspect ratio at A4 width; EXIF orientation is honoured.
 */
class ImagesToPdf(private val fonts: FontLibrary) {

    @Throws(DocError::class)
    fun convert(
        images: List<File>,
        target: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        if (images.isEmpty()) throw DocError.EditNotPossible("no images were provided")
        PDDocument().use { doc ->
            images.forEachIndexed { index, file ->
                if (isCancelled()) throw DocError.Cancelled()
                val bitmap = ImageOps.decode(file, MAX_DIM)
                    ?: throw DocError.Io("image ${index + 1} could not be decoded")
                try {
                    val pageWidth = PDRectangle.A4.width
                    val pageHeight = pageWidth * bitmap.height / bitmap.width
                    val page = PDPage(PDRectangle(pageWidth, pageHeight))
                    doc.addPage(page)
                    val jpeg = ByteArrayOutputStream().also {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
                    }.toByteArray()
                    val image = JPEGFactory.createFromByteArray(doc, jpeg)
                    PDPageContentStream(doc, page).use { cs ->
                        cs.drawImage(image, 0f, 0f, pageWidth, pageHeight)
                    }
                } finally {
                    bitmap.recycle()
                }
                onProgress((index + 1f) / images.size)
            }
            PdfIo.save(doc, fonts, target)
        }
        PdfIo.verify(target, expectedPages = images.size)
        return ConversionResult(images.size, emptyList())
    }

    private companion object {
        const val MAX_DIM = 2400
    }
}

/**
 * Renders every PDF page to a PNG and packs them into a ZIP. Rendering uses the
 * platform renderer, so the output matches exactly what the viewer shows.
 */
object PdfToImagesZip {

    @Throws(DocError::class)
    fun convert(
        source: File,
        target: File,
        pageRange: IntRange? = null,
        targetWidthPx: Int = 1600,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ConversionResult {
        val descriptor = try {
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            throw DocError.Io("could not open the PDF: ${e.message}", e)
        }
        var pages = 0
        try {
            PdfRenderer(descriptor).use { renderer ->
                val indices = (0 until renderer.pageCount).filter { index ->
                    pageRange == null || (index + 1) in pageRange
                }
                if (indices.isEmpty()) throw DocError.EditNotPossible("no pages in the selected range")
                ZipOutputStream(target.outputStream().buffered()).use { zip ->
                    indices.forEachIndexed { done, index ->
                        if (isCancelled()) throw DocError.Cancelled()
                        renderer.openPage(index).use { page ->
                            val width = targetWidthPx.coerceIn(320, 2400)
                            val height = (width.toFloat() / page.width * page.height).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            zip.putNextEntry(ZipEntry("page-%03d.png".format(index + 1)))
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)
                            zip.closeEntry()
                            bitmap.recycle()
                        }
                        pages++
                        onProgress((done + 1f) / indices.size)
                    }
                }
            }
        } catch (e: DocError) {
            throw e
        } catch (e: Throwable) {
            throw DocError.Io("could not render the pages: ${e.message}", e)
        } finally {
            runCatching { descriptor.close() }
        }
        if (target.length() == 0L) throw DocError.VerificationFailed("the archive is empty")
        return ConversionResult(pages, emptyList())
    }
}
