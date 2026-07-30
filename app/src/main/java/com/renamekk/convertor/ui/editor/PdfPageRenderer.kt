package com.renamekk.convertor.ui.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.Closeable
import java.io.File

/**
 * Renders PDF pages for display using the platform renderer, which is hardware-accelerated
 * and far faster than rasterising through PDFBox.
 *
 * Only one page can be open at a time in [PdfRenderer], so every access is serialised.
 * Rendered bitmaps go into a memory-bounded cache, which is what keeps a 500-page document
 * from exhausting the heap.
 */
class PdfPageRenderer(file: File) : Closeable {

    private val descriptor: ParcelFileDescriptor =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(descriptor)
    private val lock = Any()

    val pageCount: Int get() = renderer.pageCount

    private data class Key(val page: Int, val width: Int)

    // Evicted/closed bitmaps are NOT recycled here: Compose may still be drawing them
    // in the current frame (the editor swaps renderers after every edit), and drawing a
    // recycled bitmap is a fatal RuntimeException. Since API 26 bitmap pixels live on
    // the Java heap, so dropping the reference lets the GC reclaim them safely.
    private val cache = object : LruCache<Key, Bitmap>(cacheBudgetBytes()) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.byteCount
    }

    /** Page size in PDF points. */
    fun pageSize(index: Int): Pair<Int, Int> = synchronized(lock) {
        renderer.openPage(index).use { it.width to it.height }
    }

    /**
     * Renders a page to [targetWidthPx]. Returns null if rendering fails (a damaged page
     * must not take the whole viewer down).
     */
    fun render(index: Int, targetWidthPx: Int): Bitmap? {
        if (index < 0 || index >= pageCount) return null
        val width = targetWidthPx.coerceIn(64, MAX_WIDTH_PX)
        val key = Key(index, width)
        cache.get(key)?.let { if (!it.isRecycled) return it }

        return synchronized(lock) {
            cache.get(key)?.let { if (!it.isRecycled) return it }
            try {
                renderer.openPage(index).use { page ->
                    val height = (width.toFloat() / page.width * page.height).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    // PdfRenderer composites onto whatever is already there; pages must
                    // start white or transparent regions come out black.
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    cache.put(key, bitmap)
                    bitmap
                }
            } catch (e: Throwable) {
                null
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            cache.evictAll()
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
    }

    private companion object {
        const val MAX_WIDTH_PX = 2400

        /** A quarter of the heap, capped, leaves room for editing buffers. */
        fun cacheBudgetBytes(): Int {
            val max = Runtime.getRuntime().maxMemory()
            return (max / 4).coerceAtMost(96L * 1024 * 1024).toInt()
        }
    }
}
