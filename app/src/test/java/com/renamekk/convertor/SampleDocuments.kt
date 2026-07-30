package com.renamekk.convertor

import java.io.File

/**
 * Locates the sample documents that ship with the repository.
 *
 * These were produced by Microsoft Word, not by this project, so the parsers are exercised
 * against genuine third-party output rather than against files we generated ourselves.
 */
object SampleDocuments {

    val directory: File by lazy {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "samples")
            if (candidate.isDirectory && File(candidate, "Договор.docx").exists()) return@lazy candidate
            dir = dir.parentFile
        }
        error("samples directory not found from ${File("").absoluteFile}")
    }

    val docx: File get() = File(directory, "Договор.docx")
    val doc: File get() = File(directory, "Договор.doc")
    val pdf: File get() = File(directory, "Договор.pdf")
    val logo: File get() = File(directory, "logo.png")
    val scannedPdf: File get() = File(directory, "Скан.pdf")
}
