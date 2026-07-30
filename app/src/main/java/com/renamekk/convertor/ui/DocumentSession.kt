package com.renamekk.convertor.ui

import android.content.Context
import android.net.Uri
import com.renamekk.convertor.core.AtomicSave
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.core.DocumentRef
import com.renamekk.convertor.core.SafIo
import com.renamekk.convertor.core.Workspace
import com.renamekk.convertor.data.DraftStore
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfDocumentInfo
import com.renamekk.convertor.pdf.PdfFacts
import com.renamekk.convertor.pdf.PdfIo
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * One open document plus everything the editors need around it: a private working copy,
 * an undo history, dirty tracking and the verified save pipeline.
 *
 * Editing always happens on the working copy in app-private storage. The user's file is
 * only ever touched by an explicit save, and then only through [AtomicSave], so a crash or
 * a failed write cannot damage the original.
 */
class DocumentSession private constructor(
    private val context: Context,
    private val workspace: Workspace,
    private val drafts: DraftStore,
    private val fonts: FontLibrary,
    val id: String,
    val format: DocFormat,
    /** The working copy every edit is applied to. */
    val working: File,
) {

    var source: DocumentRef? = null
        private set

    var displayName: String = "document"
        private set

    /** Null when the document was created in-app and has never been saved. */
    var targetUri: Uri? = null
        private set

    var readOnly: Boolean = false
        private set

    private var fileDirty: Boolean = false

    /** True when either the file or the open block editor has unsaved changes. */
    val isDirty: Boolean get() = fileDirty || editor?.isDirty == true

    /** Metrics used to lay the block editor out; the PDF writer needs the same ones. */
    var editorMetrics: com.renamekk.convertor.editor.DocMetrics? = null

    val warnings = LinkedHashSet<DocWarning>()

    // Loaded engine objects; exactly one is non-null.
    var pdf: PDDocument? = null
        private set
    var pdfFacts: PdfFacts? = null
        private set
    var docx: DocxFile? = null
        private set

    /**
     * The unified block editor over this document, once it has been built.
     *
     * When it is present it — not the engine object — is the source of truth for content,
     * and [flushEngine] writes it back into the working copy before anything is saved.
     * Undo lives in the controller rather than in the file-snapshot stack: snapshotting a
     * whole PDF on every keystroke was never going to be usable.
     */
    var editor: com.renamekk.convertor.ui.editor.EditorController? = null
        private set

    /**
     * True when saving rebuilds the file from the block model instead of patching the
     * original (a PDF made editable). Such a session deliberately starts with no
     * destination, so "Сохранить" cannot silently overwrite the user's original.
     */
    var rebuilt: Boolean = false
        private set

    private val undoStack = ArrayDeque<File>()
    private val redoStack = ArrayDeque<File>()

    // When the block editor is open it owns the history; the file-snapshot stack is only
    // used by the PDF viewer's annotation tools.
    val canUndo: Boolean get() = editor?.canUndo ?: undoStack.isNotEmpty()
    val canRedo: Boolean get() = editor?.canRedo ?: redoStack.isNotEmpty()

    // ------------------------------------------------------------------ lifecycle

    companion object {
        private const val MAX_HISTORY = 20

        suspend fun open(
            context: Context,
            workspace: Workspace,
            drafts: DraftStore,
            fonts: FontLibrary,
            uri: Uri,
            password: String? = null,
        ): DocumentSession = withContext(Dispatchers.IO) {
            val ref = SafIo.resolveDocument(context, uri)
            SafIo.takePersistablePermission(context, uri, ref.writable)

            val id = UUID.randomUUID().toString()
            val working = File(workspace.documents, "$id.${ref.format.extension}")
            SafIo.copyToWorkspace(context, uri, working)

            val session = DocumentSession(context, workspace, drafts, fonts, id, ref.format, working)
            session.source = ref
            session.displayName = ref.displayName
            session.targetUri = uri
            session.readOnly = !ref.writable
            session.load(password)
            session
        }

        /** Opens a document that only exists locally (a new file or a recovered draft). */
        suspend fun fromFile(
            context: Context,
            workspace: Workspace,
            drafts: DraftStore,
            fonts: FontLibrary,
            file: File,
            format: DocFormat,
            displayName: String,
            targetUri: Uri? = null,
        ): DocumentSession = withContext(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val working = File(workspace.documents, "$id.${format.extension}")
            file.copyTo(working, overwrite = true)
            val session = DocumentSession(context, workspace, drafts, fonts, id, format, working)
            session.displayName = displayName
            session.targetUri = targetUri
            session.readOnly = false
            session.load(null)
            session
        }
    }

    @Throws(DocError::class)
    private fun load(password: String?) {
        closeEngines()
        when (format) {
            DocFormat.PDF -> {
                val doc = PdfDocumentInfo.load(working, password)
                pdf = doc
                val facts = PdfDocumentInfo.inspect(doc)
                pdfFacts = facts
                warnings += facts.warnings()
                if (!facts.canModify) readOnly = true
            }
            DocFormat.DOCX -> {
                val file = DocxFile.open(working)
                docx = file
                warnings += file.warnings
            }
            DocFormat.DOC -> throw DocError.UnsupportedFormat(
                "a .doc file must be converted to DOCX before editing",
            )
        }
    }

    private fun closeEngines() {
        runCatching { pdf?.close() }
        pdf?.let { fonts.release(it) }
        pdf = null
        pdfFacts = null
        docx = null
    }

    fun close() {
        closeEngines()
    }

    // ------------------------------------------------------------------ editing

    /**
     * Runs a mutation with undo support: the working copy is snapshotted first, so any
     * failure inside [block] leaves the document exactly as it was.
     */
    suspend fun <T> edit(block: () -> T): T = withContext(Dispatchers.IO) {
        val snapshot = snapshot()
        try {
            val result = block()
            flushEngine()
            pushUndo(snapshot)
            fileDirty = true
            saveDraft()
            result
        } catch (e: Throwable) {
            // Roll the working copy back and reload, so a failed edit cannot leave a
            // half-modified document in front of the user.
            runCatching {
                snapshot.copyTo(working, overwrite = true)
                load(null)
            }
            snapshot.delete()
            throw e
        }
    }

    // ------------------------------------------------------------------ block editor

    /**
     * Builds the format-neutral editable document.
     *
     * A DOCX keeps its DOM alongside the model so untouched paragraphs round-trip
     * byte-for-byte. A PDF is converted: text is grouped into logical paragraphs, pages
     * without a text layer are recognised first, and the caller gets the warnings back so
     * it can tell the user exactly what the conversion could and could not preserve.
     */
    suspend fun buildEditor(
        metrics: com.renamekk.convertor.editor.DocMetrics,
        ocr: com.renamekk.convertor.ocr.OcrEngine? = null,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): com.renamekk.convertor.ui.editor.EditorController = withContext(Dispatchers.IO) {
        val model = when (format) {
            DocFormat.DOCX -> com.renamekk.convertor.editor.DocxBridge.toEditor(
                docx ?: throw DocError.Corrupted("the document is not loaded"),
            )
            DocFormat.PDF -> {
                val imported = com.renamekk.convertor.editor.PdfBridge.toEditor(
                    pdf ?: throw DocError.Corrupted("the document is not loaded"),
                    ocr, onProgress, isCancelled,
                )
                warnings += imported.warnings
                rebuilt = true
                imported.doc
            }
            DocFormat.DOC -> throw DocError.UnsupportedFormat("a .doc must be converted first")
        }
        com.renamekk.convertor.ui.editor.EditorController(model)
            .also { editor = it }
    }

    /** Installs a document that was created in-app rather than read from a file. */
    fun useEditor(controller: com.renamekk.convertor.ui.editor.EditorController, rebuilt: Boolean) {
        editor = controller
        this.rebuilt = rebuilt
    }

    /** A rebuilt document has no destination until the user picks one. */
    fun detachDestination(newName: String) {
        targetUri = null
        displayName = newName
    }

    /** Flushes the editor and writes a recovery draft; called while the user types. */
    suspend fun persistDraft() = withContext(Dispatchers.IO) {
        if (editor?.isDirty != true) return@withContext
        flushEngine()
        fileDirty = true
        saveDraft()
    }

    /** Writes the in-memory engine state back into the working file. */
    private fun flushEngine() {
        val controller = editor
        if (controller != null) {
            when (format) {
                DocFormat.DOCX -> docx?.let { file ->
                    com.renamekk.convertor.editor.DocxBridge.applyTo(controller.doc, file)
                    file.save(working)
                    // Re-read so anchors line up with the document that is now on disk.
                    docx = DocxFile.open(working)
                }
                DocFormat.PDF -> {
                    val metrics = editorMetrics
                        ?: throw DocError.Io("the editor was not initialised with font metrics")
                    val tmp = File(workspace.staging, "editor-${System.nanoTime()}.pdf")
                    com.renamekk.convertor.editor.PdfBridge.writePdf(
                        controller.doc, metrics, fonts, tmp,
                    )
                    runCatching { pdf?.close() }
                    pdf?.let { fonts.release(it) }
                    tmp.copyTo(working, overwrite = true)
                    tmp.delete()
                    pdf = PdfDocumentInfo.load(working)
                }
                DocFormat.DOC -> Unit
            }
            controller.markSaved()
            return
        }
        when (format) {
            DocFormat.PDF -> pdf?.let { doc ->
                val tmp = File(workspace.staging, "flush-${System.nanoTime()}.pdf")
                PdfIo.save(doc, fonts, tmp)
                doc.close()
                fonts.release(doc)
                tmp.copyTo(working, overwrite = true)
                tmp.delete()
                pdf = PdfDocumentInfo.load(working)
            }
            DocFormat.DOCX -> docx?.save(working)
            DocFormat.DOC -> Unit
        }
    }

    private fun snapshot(): File {
        val file = File(workspace.staging, "undo-${System.nanoTime()}.${format.extension}")
        working.copyTo(file, overwrite = true)
        return file
    }

    private fun pushUndo(snapshot: File) {
        undoStack.addLast(snapshot)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst().delete()
        redoStack.forEach { it.delete() }
        redoStack.clear()
    }

    suspend fun undo(): Boolean = withContext(Dispatchers.IO) {
        val previous = undoStack.removeLastOrNull() ?: return@withContext false
        val current = snapshot()
        redoStack.addLast(current)
        previous.copyTo(working, overwrite = true)
        previous.delete()
        load(null)
        fileDirty = true
        saveDraft()
        true
    }

    suspend fun redo(): Boolean = withContext(Dispatchers.IO) {
        val next = redoStack.removeLastOrNull() ?: return@withContext false
        undoStack.addLast(snapshot())
        next.copyTo(working, overwrite = true)
        next.delete()
        load(null)
        fileDirty = true
        saveDraft()
        true
    }

    // ------------------------------------------------------------------ saving

    private fun verifier(): (File) -> Unit = when (format) {
        DocFormat.PDF -> { file -> PdfIo.verify(file) }
        DocFormat.DOCX -> { file -> DocxFile.verify(file) }
        DocFormat.DOC -> { _ -> throw DocError.ReadOnly("DOC files are not written back") }
    }

    /** Saves over the file the document came from. */
    @Throws(DocError::class)
    suspend fun save(): AtomicSave.Outcome = withContext(Dispatchers.IO) {
        val uri = targetUri ?: throw DocError.ReadOnly("this document has no destination yet")
        if (readOnly) throw DocError.ReadOnly("the source file is not writable")
        writeTo(uri)
    }

    /** Saves to a new destination and continues editing that destination. */
    @Throws(DocError::class)
    suspend fun saveAs(uri: Uri, newName: String): AtomicSave.Outcome = withContext(Dispatchers.IO) {
        val outcome = writeTo(uri)
        targetUri = uri
        displayName = newName
        readOnly = false
        outcome
    }

    /** Saves a copy elsewhere and keeps editing the current destination. */
    @Throws(DocError::class)
    suspend fun saveCopy(uri: Uri): AtomicSave.Outcome = withContext(Dispatchers.IO) { writeTo(uri) }

    private fun writeTo(uri: Uri): AtomicSave.Outcome {
        flushEngine()
        val outcome = AtomicSave.writeVerified(
            context = context,
            workspace = workspace,
            target = uri,
            format = format,
            warnings = warnings.toList(),
            produce = { staged -> working.copyTo(staged, overwrite = true) },
            verify = verifier(),
        )
        fileDirty = false
        return outcome
    }

    /** Exports the current state to a plain file, e.g. for sharing or printing. */
    fun exportTo(file: File): File {
        flushEngine()
        working.copyTo(file, overwrite = true)
        return file
    }

    // ------------------------------------------------------------------ drafts

    private suspend fun saveDraft() {
        drafts.save(id, targetUri, displayName, format) { target ->
            working.copyTo(target, overwrite = true)
        }
    }

    suspend fun markClosedCleanly() {
        drafts.markClosed(id)
    }

    suspend fun discardDraft() {
        drafts.discard(id)
    }
}
