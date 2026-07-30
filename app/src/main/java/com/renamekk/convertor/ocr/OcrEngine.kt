package com.renamekk.convertor.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.Workspace
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline text recognition.
 *
 * The Russian and English language models ship inside the APK, so recognition never
 * touches the network — it works in airplane mode and no page image ever leaves the
 * device. Recognition is inherently approximate; callers must surface
 * `DocWarning.Code.OCR_APPROXIMATE` to the user.
 */
class OcrEngine(private val context: Context, private val workspace: Workspace) {

    enum class Language(val tessCode: String, val assetNames: List<String>) {
        RUSSIAN("rus", listOf("rus.traineddata")),
        ENGLISH("eng", listOf("eng.traineddata")),
        RUSSIAN_AND_ENGLISH("rus+eng", listOf("rus.traineddata", "eng.traineddata")),
    }

    private val cancelled = AtomicBoolean(false)
    @Volatile
    private var api: TessBaseAPI? = null

    /**
     * Tesseract needs a real filesystem path containing a `tessdata` directory, so the
     * bundled models are unpacked once into app-private storage.
     */
    @Throws(DocError::class)
    private fun ensureData(language: Language): File {
        val root = workspace.tessdata
        val tessdata = File(root, "tessdata").apply { mkdirs() }
        for (asset in language.assetNames) {
            val target = File(tessdata, asset)
            if (target.exists() && target.length() > 0) continue
            try {
                context.assets.open("tessdata/$asset").use { input ->
                    val tmp = File(tessdata, "$asset.tmp")
                    tmp.outputStream().use { input.copyTo(it, 64 * 1024) }
                    if (!tmp.renameTo(target)) {
                        tmp.delete()
                        throw DocError.Io("could not install the '$asset' language model")
                    }
                }
            } catch (e: DocError) {
                throw e
            } catch (e: Exception) {
                throw DocError.Io("could not unpack the language model '$asset': ${e.message}", e)
            }
        }
        return root
    }

    fun cancel() {
        cancelled.set(true)
        runCatching { api?.stop() }
    }

    fun recognize(
        bitmaps: List<Bitmap>,
        language: Language = Language.RUSSIAN_AND_ENGLISH,
        onProgress: (Float) -> Unit = {},
    ): List<String> = recognizePages(bitmaps.size, language, onProgress) { bitmaps[it] }

    /** One recognised word with its bounding box in source-bitmap pixels. */
    data class OcrWord(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    data class PageResult(val text: String, val words: List<OcrWord>)

    /**
     * Recognises a single page and returns both the plain text and per-word boxes.
     * The boxes are what make an exported PDF searchable: each word is placed
     * invisibly at its true position on the page image.
     */
    @Throws(DocError::class)
    fun recognizeWithBoxes(
        bitmap: Bitmap,
        language: Language = Language.RUSSIAN_AND_ENGLISH,
    ): PageResult {
        cancelled.set(false)
        val dataPath = ensureData(language)
        val tess = TessBaseAPI()
        api = tess
        try {
            if (!tess.init(dataPath.absolutePath, language.tessCode)) {
                throw DocError.Io("the recognition engine could not be initialised")
            }
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            tess.setImage(bitmap)
            val text = tess.getUTF8Text() ?: ""
            val words = ArrayList<OcrWord>()
            val iterator = tess.resultIterator
            if (iterator != null) {
                iterator.begin()
                do {
                    if (cancelled.get()) throw DocError.Cancelled()
                    val word = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    if (!word.isNullOrBlank()) {
                        val box = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                        words.add(OcrWord(word, box.left, box.top, box.right, box.bottom))
                    }
                } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            }
            return PageResult(text, words)
        } catch (e: DocError) {
            throw e
        } catch (e: UnsatisfiedLinkError) {
            throw DocError.Io("the recognition engine is unavailable on this device")
        } catch (e: Throwable) {
            throw DocError.Io("recognition failed: ${e.message}", e)
        } finally {
            api = null
            runCatching { tess.recycle() }
        }
    }

    /**
     * Recognises [count] images produced one at a time by [render].
     *
     * Pages are rendered lazily and released immediately: a 200 dpi A4 bitmap is ~15 MB,
     * so materialising a whole scanned document at once would kill the process on most
     * phones.
     *
     * @param onProgress receives 0..1 across the whole batch.
     */
    @Throws(DocError::class)
    fun recognizePages(
        count: Int,
        language: Language = Language.RUSSIAN_AND_ENGLISH,
        onProgress: (Float) -> Unit = {},
        render: (Int) -> Bitmap?,
    ): List<String> {
        cancelled.set(false)
        val dataPath = ensureData(language)
        val tess = TessBaseAPI()
        api = tess
        try {
            if (!tess.init(dataPath.absolutePath, language.tessCode)) {
                throw DocError.Io("the recognition engine could not be initialised")
            }
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO_OSD
            val results = ArrayList<String>(count)
            for (index in 0 until count) {
                if (cancelled.get()) throw DocError.Cancelled()
                val bitmap = render(index)
                if (bitmap == null) {
                    results.add("")
                    onProgress((index + 1f) / count)
                    continue
                }
                val text = try {
                    tess.setImage(bitmap)
                    tess.getUTF8Text() ?: ""
                } catch (e: Throwable) {
                    Log.w(TAG, "recognition failed on page ${index + 1}", e)
                    ""
                } finally {
                    runCatching { tess.clear() }
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                results.add(text)
                onProgress((index + 1f) / count)
            }
            if (cancelled.get()) throw DocError.Cancelled()
            return results
        } catch (e: DocError) {
            throw e
        } catch (e: UnsatisfiedLinkError) {
            throw DocError.Io("the recognition engine is unavailable on this device")
        } catch (e: Throwable) {
            throw DocError.Io("recognition failed: ${e.message}", e)
        } finally {
            api = null
            runCatching { tess.recycle() }
        }
    }

    private companion object {
        const val TAG = "OcrEngine"
    }
}
