package com.renamekk.convertor.core

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * App-private scratch areas. Everything here is excluded from cloud backup by the
 * manifest's backup rules.
 */
class Workspace(private val context: Context) {

    val root: File get() = File(context.filesDir, "workspace").ensure()
    val cache: File get() = File(context.cacheDir, "convertor").ensure()

    /** Working copies of opened documents. */
    val documents: File get() = File(root, "documents").ensure()

    /** Crash-recovery drafts plus their metadata. */
    val drafts: File get() = File(root, "drafts").ensure()

    /** Staging area for saves; never contains the only copy of anything. */
    val staging: File get() = File(cache, "staging").ensure()

    /** Pre-overwrite backups of originals, used to roll back a failed write. */
    val backups: File get() = File(cache, "backups").ensure()

    /** Files exposed through FileProvider for share/print. */
    val shared: File get() = File(context.cacheDir, "shared").ensure()

    /** Conversion outputs before the user picks a destination. */
    val exports: File get() = File(context.cacheDir, "exports").ensure()

    /** Tesseract traineddata unpacked from assets. */
    val tessdata: File get() = File(root, "tess").ensure()

    fun temp(prefix: String, extension: String): File =
        File(staging, "$prefix-${UUID.randomUUID()}.$extension")

    fun clearTransient() {
        listOf(staging, backups, shared, exports).forEach { dir ->
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun File.ensure(): File = apply { if (!exists()) mkdirs() }
}
