package com.renamekk.convertor.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.renamekk.convertor.convert.ConversionResult
import com.renamekk.convertor.convert.DocToDocx
import com.renamekk.convertor.convert.DocToPdf
import com.renamekk.convertor.convert.DocxToPdf
import com.renamekk.convertor.convert.ImagesToPdf
import com.renamekk.convertor.convert.PdfToDocx
import com.renamekk.convertor.convert.PdfToImagesZip
import com.renamekk.convertor.convert.ScannedPdfToDocx
import com.renamekk.convertor.core.AtomicSave
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.core.SafIo
import com.renamekk.convertor.core.Workspace
import com.renamekk.convertor.data.Draft
import com.renamekk.convertor.data.DraftStore
import com.renamekk.convertor.data.RecentsStore
import com.renamekk.convertor.docx.DocxFactory
import com.renamekk.convertor.docx.DocxFile
import com.renamekk.convertor.ocr.OcrEngine
import com.renamekk.convertor.pdf.AssetFontSource
import com.renamekk.convertor.pdf.FontLibrary
import com.renamekk.convertor.pdf.PdfDocumentInfo
import com.renamekk.convertor.pdf.PdfIo
import com.renamekk.convertor.ui.theme.ThemeChoice
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Home : Screen
    data object Editor : Screen
    data object Convert : Screen
    data object Scanner : Screen
    data object ScanReview : Screen
}

data class Busy(
    val message: String,
    val progress: Float? = null,
    val cancellable: Boolean = false,
)

data class UiState(
    val screen: Screen = Screen.Home,
    val busy: Busy? = null,
    val error: DocError? = null,
    val warnings: List<DocWarning> = emptyList(),
    val message: String? = null,
    /** Bumped whenever the open document changes, to drive recomposition. */
    val revision: Int = 0,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val passwordFor: Uri? = null,
    val passwordWrong: Boolean = false,
    val pendingDraft: Draft? = null,
    val conversion: ConversionState? = null,
    val scan: ScanState = ScanState(),
    /**
     * A PDF was opened and the user has not yet said whether they want to read it or edit
     * its text. Asking is deliberate: converting a PDF into editable blocks is a real
     * conversion with real trade-offs, and it must never happen behind the user's back.
     */
    val pdfOpenChoice: String? = null,
    /**
     * Bumped when the app has just produced a document the user is expected to edit
     * straight away (a new file, or a PDF they asked to make editable), so the editor
     * opens in editing mode instead of read-only.
     */
    val editModeRequest: Int = 0,
    /** First launch: offer to make Convertor the default app for documents. */
    val askDefaultApp: Boolean = false,
)

/** What the scanner produces. */
enum class ScanExportKind { PDF, PDF_SEARCHABLE, DOCX }

data class ScanExportResult(
    val file: File,
    val name: String,
    val format: DocFormat,
)

/**
 * How the camera behaves after a shot.
 *
 * [SINGLE] is the first scan of a session: take one page, show it, decide what to do.
 * [BATCH] is what "Добавить ещё" switches to — the camera stays open and keeps taking
 * pages with a pause between them, until the user says "Далее". Sending someone back to
 * a menu after every page of a ten-page contract is the wrong shape for that job.
 */
enum class ScanMode { SINGLE, BATCH }

data class ScanState(
    val pages: List<com.renamekk.convertor.scan.ScanPage> = emptyList(),
    val currentIndex: Int = 0,
    /** Index of the page being re-shot, or null for a normal capture. */
    val retakeIndex: Int? = null,
    val export: ScanExportResult? = null,
    val mode: ScanMode = ScanMode.SINGLE,
)

enum class PdfPageSize { A4, A5, LETTER }

data class ConversionState(
    val sourceUri: Uri? = null,
    /** A local file source (an open document or scan export); takes priority over [sourceUri]. */
    val sourceFile: File? = null,
    val sourceName: String? = null,
    val sourceFormat: DocFormat? = null,
    val target: DocFormat = DocFormat.PDF,
    /** PDF source only: produce a ZIP of page images instead of a document. */
    val toImages: Boolean = false,
    /** Images-to-PDF source: the pictures picked from the gallery. */
    val imageUris: List<Uri> = emptyList(),
    val useOcr: Boolean = false,
    val fromPage: String = "",
    val toPage: String = "",
    val resultFile: File? = null,
    val resultName: String? = null,
    /** MIME of the produced file; differs from [target] for image archives. */
    val resultMime: String? = null,
) {
    /** Only the conversions the app genuinely implements are offered. */
    val availableTargets: List<DocFormat>
        get() = when {
            sourceFormat == null && imageUris.isNotEmpty() -> listOf(DocFormat.PDF)
            sourceFormat == DocFormat.DOC -> listOf(DocFormat.DOCX, DocFormat.PDF)
            sourceFormat == DocFormat.DOCX -> listOf(DocFormat.PDF)
            sourceFormat == DocFormat.PDF -> listOf(DocFormat.DOCX)
            else -> emptyList()
        }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val workspace = Workspace(app)
    val recents = RecentsStore(app)
    private val drafts = DraftStore(workspace)
    val fonts = FontLibrary(AssetFontSource(app.assets))
    private val ocr by lazy { OcrEngine(app, workspace) }

    /**
     * Shared text metrics for the block editor, built on the same TTFs the PDF writer
     * embeds. One instance for the whole app: the typeface cache is what keeps re-layout
     * cheap while the user types.
     */
    val metrics = com.renamekk.convertor.editor.DocMetrics(
        com.renamekk.convertor.editor.DocFonts(app.assets),
    )

    private var draftJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    var session: DocumentSession? = null
        private set

    /** Last viewed page per document session; keeps the reading position across reopen. */
    val readingPositions = HashMap<String, Int>()

    private var runningJob: Job? = null

    private val prefs = app.getSharedPreferences("convertor", android.content.Context.MODE_PRIVATE)

    init {
        // Asked once, ever. A prompt that returns on every launch is nagging, not helping.
        if (!prefs.getBoolean(KEY_ASKED_DEFAULT_APP, false)) {
            _state.value = _state.value.copy(askDefaultApp = true)
        }
        viewModelScope.launch {
            workspace.clearTransient()
            val pending = drafts.pendingRecoveries().firstOrNull()
            if (pending != null) _state.value = _state.value.copy(pendingDraft = pending)
            drafts.purgeClosed()
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun update(block: (UiState) -> UiState) {
        _state.value = block(_state.value)
    }

    private fun bump() = update { it.copy(revision = it.revision + 1) }

    fun dismissDefaultAppPrompt() {
        prefs.edit().putBoolean(KEY_ASKED_DEFAULT_APP, true).apply()
        update { it.copy(askDefaultApp = false) }
    }

    fun dismissError() = update { it.copy(error = null) }
    fun dismissWarnings() = update { it.copy(warnings = emptyList()) }
    fun dismissMessage() = update { it.copy(message = null) }
    fun setTheme(choice: ThemeChoice) = update { it.copy(theme = choice) }

    fun cancelRunning() {
        ocr.cancel()
        runningJob?.cancel()
        update { it.copy(busy = null) }
    }

    private fun fail(e: Throwable) {
        val error = e as? DocError ?: DocError.Io(e.message ?: e.javaClass.simpleName, e)
        update { it.copy(busy = null, error = error) }
    }

    private inline fun runTask(
        busy: Busy,
        crossinline block: suspend () -> Unit,
    ) {
        runningJob?.cancel()
        update { it.copy(busy = busy, error = null) }
        runningJob = viewModelScope.launch {
            try {
                block()
                update { it.copy(busy = null) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                update { it.copy(busy = null) }
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    // ------------------------------------------------------------------ opening

    fun openUri(uri: Uri, password: String? = null) {
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            // A .doc must become a .docx before it can be edited; offer conversion instead.
            val ref = withContext(Dispatchers.IO) { SafIo.resolveDocument(app, uri) }
            if (ref.format == DocFormat.DOC) {
                update {
                    it.copy(
                        screen = Screen.Convert,
                        conversion = ConversionState(
                            sourceUri = uri,
                            sourceName = ref.displayName,
                            sourceFormat = DocFormat.DOC,
                            target = DocFormat.DOCX,
                        ),
                        busy = null,
                    )
                }
                return@runTask
            }
            closeSessionQuietly()
            val opened = DocumentSession.open(app, workspace, drafts, fonts, uri, password)
            opened.editorMetrics = metrics
            session = opened
            recents.record(uri, opened.displayName, opened.format, ref.sizeBytes)
            // A Word document goes straight into the block editor; a PDF first asks
            // whether the user wants to read it or rewrite its text.
            if (opened.format == DocFormat.DOCX) opened.buildEditor(metrics)
            update {
                it.copy(
                    screen = Screen.Editor,
                    warnings = opened.warnings.toList(),
                    passwordFor = null,
                    passwordWrong = false,
                    revision = it.revision + 1,
                    // Offered for read-only files too: making a PDF editable never
                    // touches the original, it produces a new document.
                    pdfOpenChoice = opened.displayName.takeIf { opened.format == DocFormat.PDF },
                )
            }
        }
        // Password prompts are surfaced separately so the busy indicator does not linger.
        viewModelScope.launch {
            runningJob?.join()
            val error = _state.value.error
            if (error is DocError.PasswordRequired) {
                update {
                    it.copy(error = null, passwordFor = uri, passwordWrong = error.wrongPassword)
                }
            }
        }
    }

    fun submitPassword(password: String) {
        val uri = _state.value.passwordFor ?: return
        openUri(uri, password)
    }

    fun dismissPassword() = update { it.copy(passwordFor = null, passwordWrong = false) }

    fun createDocx() {
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            closeSessionQuietly()
            val file = withContext(Dispatchers.IO) {
                val f = File(workspace.staging, "new-${System.nanoTime()}.docx")
                DocxFile.open(DocxFactory.createBlank()).save(f)
                f
            }
            val opened = DocumentSession.fromFile(
                app, workspace, drafts, fonts, file, DocFormat.DOCX, "Документ.docx",
            )
            opened.editorMetrics = metrics
            opened.buildEditor(metrics)?.startOnFirstParagraph()
            session = opened
            file.delete()
            update {
                it.copy(
                    screen = Screen.Editor,
                    revision = it.revision + 1,
                    warnings = emptyList(),
                    editModeRequest = it.editModeRequest + 1,
                )
            }
        }
    }

    /**
     * A new PDF is a document in the shared editor that happens to be saved as a PDF.
     *
     * The user types paragraphs, applies formatting and inserts pictures exactly as they
     * would in a Word document; only at save time does the block model become a PDF. That
     * is why there is no separate "PDF creation" interface to learn.
     */
    fun createPdf(pageSize: PdfPageSize = PdfPageSize.A4, landscape: Boolean = false) {
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            closeSessionQuietly()
            val base = when (pageSize) {
                PdfPageSize.A4 -> PDRectangle.A4
                PdfPageSize.A5 -> PDRectangle.A5
                PdfPageSize.LETTER -> PDRectangle.LETTER
            }
            val rect = if (landscape) PDRectangle(base.height, base.width) else base
            val file = withContext(Dispatchers.IO) {
                val f = File(workspace.staging, "new-${System.nanoTime()}.pdf")
                PDDocument().use { doc ->
                    doc.addPage(PDPage(rect))
                    PdfIo.save(doc, fonts, f)
                }
                f
            }
            val opened = DocumentSession.fromFile(
                app, workspace, drafts, fonts, file, DocFormat.PDF, "Документ.pdf",
            )
            opened.editorMetrics = metrics
            opened.useEditor(
                com.renamekk.convertor.ui.editor.EditorController(
                    com.renamekk.convertor.editor.EditorDoc(
                        page = com.renamekk.convertor.editor.EdPageSetup(
                            widthPt = rect.width,
                            heightPt = rect.height,
                        ),
                        layout = com.renamekk.convertor.editor.EdLayoutMode.FLOW,
                        fidelity = com.renamekk.convertor.editor.EdFidelity.REBUILT,
                    ),
                ),
                rebuilt = true,
            )
            opened.editor?.startOnFirstParagraph()
            session = opened
            file.delete()
            update {
                it.copy(
                    screen = Screen.Editor,
                    revision = it.revision + 1,
                    warnings = emptyList(),
                    editModeRequest = it.editModeRequest + 1,
                )
            }
        }
    }

    // ------------------------------------------------------------------ PDF: read or edit

    fun dismissPdfChoice() = update { it.copy(pdfOpenChoice = null) }

    /**
     * Turns the open PDF into an editable block document.
     *
     * Nothing about the user's file changes: the conversion runs on the private working
     * copy, and the session deliberately loses its destination afterwards so the first
     * save has to be a "Сохранить как…" into a new file. If the conversion fails the
     * original session is left exactly as it was.
     */
    fun convertOpenPdfToEditable() {
        val app = getApplication<Application>()
        val current = session ?: return
        update { it.copy(pdfOpenChoice = null) }
        runTask(
            Busy(app.getString(com.renamekk.convertor.R.string.pdf_converting), 0f, cancellable = true),
        ) {
            val cancelled = { runningJob?.isCancelled == true }
            current.editorMetrics = metrics
            current.buildEditor(
                metrics = metrics,
                ocr = ocr,
                onProgress = { p -> update { it.copy(busy = it.busy?.copy(progress = p)) } },
                isCancelled = cancelled,
            )
            val base = current.displayName.substringBeforeLast('.', current.displayName)
            current.detachDestination("$base (редактируемый).pdf")
            update {
                it.copy(
                    revision = it.revision + 1,
                    warnings = current.warnings.toList(),
                    editModeRequest = it.editModeRequest + 1,
                    message = app.getString(
                        com.renamekk.convertor.R.string.pdf_convert_result_message, base,
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------ block editor

    /** Debounced autosave of the block editor into the crash-recovery draft. */
    fun scheduleDraftSave() {
        val current = session ?: return
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            kotlinx.coroutines.delay(2500)
            runCatching { current.persistDraft() }
            bump()
        }
    }

    fun editorChanged() {
        scheduleDraftSave()
    }

    /** Adds a picture from the gallery to the open block document. */
    fun insertEditorImage(uri: Uri) {
        val app = getApplication<Application>()
        val controller = session?.editor ?: return
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@runCatching null
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    Triple(bytes, options.outWidth, options.outHeight)
                }.getOrNull()
            } ?: return@launch
            val (bytes, w, h) = loaded
            if (w <= 0 || h <= 0) return@launch
            val page = controller.doc.page
            val maxWidth = page.contentWidthPt.takeIf { it > 40f } ?: (page.widthPt * 0.8f)
            val width = minOf(maxWidth, w.toFloat())
            val height = width * h / w
            controller.insertImage("user-${System.nanoTime()}.png", bytes, width, height)
            scheduleDraftSave()
            bump()
        }
    }

    // ------------------------------------------------------------------ drafts

    fun recoverDraft() {
        val draft = _state.value.pendingDraft ?: return
        val app = getApplication<Application>()
        update { it.copy(pendingDraft = null) }
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            closeSessionQuietly()
            session = DocumentSession.fromFile(
                app, workspace, drafts, fonts,
                draft.payload, draft.format, draft.displayName, draft.parsedSourceUri,
            )
            drafts.discard(draft.id)
            update { it.copy(screen = Screen.Editor, revision = it.revision + 1) }
        }
    }

    fun discardDraft() {
        val draft = _state.value.pendingDraft ?: return
        update { it.copy(pendingDraft = null) }
        viewModelScope.launch { drafts.discard(draft.id) }
    }

    // ------------------------------------------------------------------ editing

    /** Applies a mutation to the open document with undo support. */
    fun edit(block: (DocumentSession) -> Unit) {
        val current = session ?: return
        viewModelScope.launch {
            try {
                current.edit { block(current) }
                bump()
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    fun undo() {
        val current = session ?: return
        current.editor?.let { it.undo(); scheduleDraftSave(); bump(); return }
        viewModelScope.launch {
            runCatching { current.undo() }.onSuccess { bump() }.onFailure { fail(it) }
        }
    }

    fun redo() {
        val current = session ?: return
        current.editor?.let { it.redo(); scheduleDraftSave(); bump(); return }
        viewModelScope.launch {
            runCatching { current.redo() }.onSuccess { bump() }.onFailure { fail(it) }
        }
    }

    // ------------------------------------------------------------------ recents

    /**
     * Deletes the file itself, not just the history entry.
     *
     * These are two genuinely different actions and the UI keeps them apart: forgetting a
     * recent document must never touch the user's storage, and deleting the file is only
     * ever reached through an explicit confirmation.
     */
    fun deleteRecentFile(entry: com.renamekk.convertor.data.RecentEntry) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching {
                    android.provider.DocumentsContract.deleteDocument(
                        app.contentResolver, entry.parsedUri,
                    )
                }.getOrDefault(false)
            }
            if (deleted) {
                recents.forget(entry.uri)
                update {
                    it.copy(message = app.getString(com.renamekk.convertor.R.string.file_deleted))
                }
            } else {
                update {
                    it.copy(
                        message = app.getString(com.renamekk.convertor.R.string.file_delete_failed),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ saving

    fun save() {
        val app = getApplication<Application>()
        val current = session ?: return
        if (current.targetUri == null || current.readOnly) {
            update { it.copy(error = DocError.ReadOnly("no writable destination")) }
            return
        }
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_saving))) {
            val outcome = current.save()
            reportSaved(outcome)
        }
    }

    fun saveAs(uri: Uri, name: String) {
        val app = getApplication<Application>()
        val current = session ?: return
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_saving))) {
            val actualName = destinationName(uri, name)
            val outcome = current.saveAs(uri, actualName)
            rememberDestination(uri)
            recents.record(uri, actualName, current.format, outcome.bytes)
            reportSaved(outcome)
        }
    }

    fun saveCopy(uri: Uri, name: String) {
        val app = getApplication<Application>()
        val current = session ?: return
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_saving))) {
            val outcome = current.saveCopy(uri)
            rememberDestination(uri)
            // The copy is a separate file, so the history entry must carry the name the
            // user actually chose rather than the name of the document still being edited.
            recents.record(uri, destinationName(uri, name), current.format, outcome.bytes)
            reportSaved(outcome)
        }
    }

    /**
     * Persists the read/write grant for a destination the user picked, so the entry the
     * save adds to the recent list can still be opened after the app restarts. Without
     * this the one-shot grant from ACTION_CREATE_DOCUMENT expires and reopening fails.
     */
    private fun rememberDestination(uri: Uri) {
        SafIo.takePersistablePermission(getApplication(), uri, writable = true)
    }

    /** Reads the provider's display name for a freshly created document. */
    private suspend fun destinationName(uri: Uri, fallback: String): String =
        withContext(Dispatchers.IO) {
            runCatching { SafIo.resolveDocument(getApplication(), uri).displayName }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: fallback
        }

    private fun reportSaved(outcome: AtomicSave.Outcome) {
        val app = getApplication<Application>()
        update {
            it.copy(
                message = app.getString(com.renamekk.convertor.R.string.status_saved),
                revision = it.revision + 1,
            )
        }
    }

    /** Produces a shareable copy in cache and returns it. */
    suspend fun exportForSharing(): File? = withContext(Dispatchers.IO) {
        val current = session ?: return@withContext null
        val target = File(workspace.shared, SafIo.ensureExtension(current.displayName, current.format))
        runCatching { current.exportTo(target) }.getOrNull()
    }

    /** Copies a recent document into cache so it can be handed to the share sheet. */
    suspend fun prepareRecentForSharing(entry: com.renamekk.convertor.data.RecentEntry): File? =
        withContext(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val target = File(workspace.shared, SafIo.ensureExtension(entry.displayName, entry.format))
                app.contentResolver.openInputStream(entry.parsedUri)?.use { input ->
                    target.outputStream().use { input.copyTo(it) }
                } ?: return@runCatching null
                target
            }.getOrNull()
        }

    // ------------------------------------------------------------------ navigation

    fun goHome() {
        update { it.copy(screen = Screen.Home, pdfOpenChoice = null) }
    }

    fun closeDocument() {
        draftJob?.cancel()
        viewModelScope.launch {
            session?.markClosedCleanly()
            closeSessionQuietly()
            update {
                it.copy(
                    screen = Screen.Home,
                    warnings = emptyList(),
                    pdfOpenChoice = null,
                    revision = it.revision + 1,
                )
            }
        }
    }

    private suspend fun closeSessionQuietly() {
        session?.let { existing ->
            runCatching { existing.markClosedCleanly() }
            runCatching { existing.close() }
        }
        session = null
    }

    // ------------------------------------------------------------------ conversion

    fun openConvert() {
        update { it.copy(screen = Screen.Convert, conversion = it.conversion ?: ConversionState()) }
    }

    /** Opens the converter with the currently open document preselected as the source. */
    fun convertCurrentDocument() {
        val current = session ?: return
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            val staged = withContext(Dispatchers.IO) {
                val f = File(workspace.staging, "convert-src-${System.nanoTime()}.${current.format.extension}")
                current.exportTo(f)
            }
            val targets = ConversionState(sourceFormat = current.format).availableTargets
            update {
                it.copy(
                    screen = Screen.Convert,
                    conversion = ConversionState(
                        sourceFile = staged,
                        sourceName = current.displayName,
                        sourceFormat = current.format,
                        target = targets.firstOrNull() ?: DocFormat.PDF,
                    ),
                )
            }
        }
    }

    fun setConversionSource(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val ref = withContext(Dispatchers.IO) { SafIo.resolveDocument(app, uri) }
                val targets = ConversionState(sourceFormat = ref.format).availableTargets
                update {
                    // A file source replaces any previous image selection outright, so the
                    // offered directions always describe the source actually chosen.
                    it.copy(
                        conversion = ConversionState(
                            sourceUri = uri,
                            sourceName = ref.displayName,
                            sourceFormat = ref.format,
                            target = targets.firstOrNull() ?: DocFormat.PDF,
                        ),
                    )
                }
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    fun updateConversion(block: (ConversionState) -> ConversionState) {
        update { it.copy(conversion = block(it.conversion ?: ConversionState())) }
    }

    /** Selects a set of gallery images as the conversion source (images → PDF). */
    fun setConversionImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        update {
            it.copy(
                conversion = ConversionState(
                    imageUris = uris,
                    sourceName = getApplication<Application>().getString(
                        com.renamekk.convertor.R.string.convert_images_source, uris.size,
                    ),
                    target = DocFormat.PDF,
                ),
            )
        }
    }

    fun runConversion() {
        val app = getApplication<Application>()
        val config = _state.value.conversion ?: return
        val isImagesSource = config.imageUris.isNotEmpty()
        val sourceFormat = config.sourceFormat
        if (!isImagesSource && sourceFormat == null) return
        if (!isImagesSource && config.sourceUri == null && config.sourceFile == null) return

        val label = if (config.useOcr) {
            app.getString(com.renamekk.convertor.R.string.status_recognizing)
        } else {
            app.getString(com.renamekk.convertor.R.string.status_converting)
        }

        runTask(Busy(label, progress = 0f, cancellable = true)) {
            val range = pageRange(config)
            val progress: (Float) -> Unit = { p ->
                update { it.copy(busy = it.busy?.copy(progress = p)) }
            }
            val cancelled = { runningJob?.isCancelled == true }

            val baseName = (config.sourceName ?: "document").substringBeforeLast('.', "document")
            val outName: String
            val outMime: String
            when {
                isImagesSource -> {
                    outName = "Изображения-${System.currentTimeMillis() / 1000}.pdf"
                    outMime = DocFormat.PDF.mime
                }
                config.toImages -> {
                    outName = "$baseName-страницы.zip"
                    outMime = "application/zip"
                }
                else -> {
                    outName = "$baseName.${config.target.extension}"
                    outMime = config.target.mime
                }
            }
            val output = File(workspace.exports, outName)

            val result: ConversionResult = withContext(Dispatchers.IO) {
                if (isImagesSource) {
                    // Copy the picked pictures into staging, then build the PDF.
                    val files = config.imageUris.mapIndexedNotNull { i, uri ->
                        runCatching {
                            val f = File(workspace.staging, "img-${System.nanoTime()}-$i.bin")
                            app.contentResolver.openInputStream(uri)?.use { input ->
                                f.outputStream().use { input.copyTo(it) }
                            } ?: return@runCatching null
                            f
                        }.getOrNull()
                    }
                    if (files.isEmpty()) throw DocError.Io("no image could be read")
                    try {
                        ImagesToPdf(fonts).convert(files, output, progress, cancelled)
                    } finally {
                        files.forEach { it.delete() }
                    }
                } else {
                    val input = File(
                        workspace.staging,
                        "convert-in-${System.nanoTime()}.${sourceFormat!!.extension}",
                    )
                    val local = config.sourceFile
                    if (local != null) {
                        local.copyTo(input, overwrite = true)
                    } else {
                        SafIo.copyToWorkspace(app, config.sourceUri!!, input)
                    }
                    try {
                        when {
                            sourceFormat == DocFormat.PDF && config.toImages ->
                                PdfToImagesZip.convert(
                                    input, output, range,
                                    onProgress = progress, isCancelled = cancelled,
                                )

                            sourceFormat == DocFormat.DOC && config.target == DocFormat.DOCX ->
                                DocToDocx().convert(input, output, progress)

                            sourceFormat == DocFormat.DOC && config.target == DocFormat.PDF ->
                                DocToPdf(fonts).convert(
                                    input, output, workspace.staging, range, progress, cancelled,
                                )

                            sourceFormat == DocFormat.DOCX && config.target == DocFormat.PDF ->
                                DocxToPdf(fonts).convert(
                                    DocxFile.open(input), output, range, progress, cancelled,
                                )

                            sourceFormat == DocFormat.PDF && config.target == DocFormat.DOCX -> {
                                PdfDocumentInfo.load(input).use { pdf ->
                                    val facts = PdfDocumentInfo.inspect(pdf)
                                    if (config.useOcr || facts.isScanned) {
                                        ScannedPdfToDocx(ocr).convert(
                                            pdf, output,
                                            pageRange = range,
                                            onProgress = progress,
                                            isCancelled = cancelled,
                                        )
                                    } else {
                                        PdfToDocx().convert(pdf, output, range, progress, cancelled)
                                    }
                                }
                            }

                            else -> throw DocError.UnsupportedFormat(
                                "${sourceFormat.displayName} → ${config.target.displayName}",
                            )
                        }
                    } finally {
                        input.delete()
                    }
                }
            }

            update {
                it.copy(
                    conversion = it.conversion?.copy(
                        resultFile = output,
                        resultName = outName,
                        resultMime = outMime,
                    ),
                    warnings = result.warnings,
                    message = app.getString(com.renamekk.convertor.R.string.convert_done, outName),
                )
            }
        }
    }

    private fun pageRange(config: ConversionState): IntRange? {
        val from = config.fromPage.toIntOrNull()
        val to = config.toPage.toIntOrNull()
        return when {
            from != null && to != null && to >= from -> from..to
            from != null -> from..Int.MAX_VALUE
            else -> null
        }
    }

    /** Writes the finished conversion to the destination the user picked. */
    fun saveConversionResult(uri: Uri) {
        val app = getApplication<Application>()
        val config = _state.value.conversion ?: return
        val produced = config.resultFile ?: return
        val format = config.target
        val isZip = config.resultMime == "application/zip"
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_saving))) {
            withContext(Dispatchers.IO) {
                if (isZip) {
                    // Archives are not a document format; a plain checked stream copy is enough.
                    SafIo.openOutput(app, uri, truncate = true).use { out ->
                        produced.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                        out.flush()
                    }
                    val written = SafIo.openInput(app, uri).use { SafIo.sha256(it) }
                    if (written != SafIo.sha256(produced)) {
                        throw DocError.VerificationFailed("checksum mismatch after write")
                    }
                } else {
                    AtomicSave.writeVerified(
                        context = app,
                        workspace = workspace,
                        target = uri,
                        format = format,
                        produce = { staged -> produced.copyTo(staged, overwrite = true) },
                        verify = { file ->
                            when (format) {
                                DocFormat.PDF -> PdfIo.verify(file)
                                DocFormat.DOCX -> DocxFile.verify(file)
                                DocFormat.DOC -> throw DocError.ReadOnly("DOC is never written")
                            }
                        },
                    )
                }
            }
            if (!isZip) {
                rememberDestination(uri)
                recents.record(uri, config.resultName ?: "result", format, produced.length())
            }
            update {
                it.copy(message = app.getString(com.renamekk.convertor.R.string.status_saved))
            }
        }
    }

    /** Opens the freshly converted document in the editor. */
    fun openConversionResult() {
        val app = getApplication<Application>()
        val config = _state.value.conversion ?: return
        val produced = config.resultFile ?: return
        if (config.resultMime == "application/zip") return // archives have no in-app editor
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            closeSessionQuietly()
            session = DocumentSession.fromFile(
                app, workspace, drafts, fonts, produced, config.target, config.resultName ?: "result",
            )
            update { it.copy(screen = Screen.Editor, revision = it.revision + 1) }
        }
    }

    // ------------------------------------------------------------------ scanner

    private val scanDir: File get() = File(workspace.root, "scans").apply { mkdirs() }
    private var scanPageId = System.currentTimeMillis()

    val ocrEngine: OcrEngine get() = ocr

    private fun updateScan(block: (ScanState) -> ScanState) {
        update { it.copy(scan = block(it.scan)) }
    }

    fun openScanner(mode: ScanMode = ScanMode.SINGLE) {
        updateScan { it.copy(retakeIndex = null, mode = mode) }
        update { it.copy(screen = Screen.Scanner) }
    }

    /** "Добавить ещё": reopen the camera in continuous mode. */
    fun addMoreScans() = openScanner(ScanMode.BATCH)

    fun openScanReview() {
        update { it.copy(screen = Screen.ScanReview) }
    }

    /** Re-shoot one page: the next capture replaces it. */
    fun retakePage(index: Int) {
        updateScan { it.copy(retakeIndex = index) }
        update { it.copy(screen = Screen.Scanner) }
    }

    /** Called by the camera screen once a JPEG has been written to [file]. */
    fun onScanCaptured(file: File, detected: com.renamekk.convertor.scan.Quad?) {
        val page = com.renamekk.convertor.scan.ScanPage(
            id = ++scanPageId,
            original = file,
            quad = detected ?: com.renamekk.convertor.scan.Quad.FULL,
        )
        val retake = _state.value.scan.retakeIndex
        updateScan { scan ->
            if (retake != null && retake in scan.pages.indices) {
                val old = scan.pages[retake]
                runCatching { old.original.delete() }
                scan.copy(
                    pages = scan.pages.toMutableList().also { it[retake] = page },
                    currentIndex = retake,
                    retakeIndex = null,
                )
            } else {
                scan.copy(pages = scan.pages + page, currentIndex = scan.pages.size)
            }
        }
        if (retake != null) openScanReview()
    }

    /** Imports images picked from the gallery as scan pages. */
    fun importScanImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.scan_importing))) {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val file = File(scanDir, "import-${++scanPageId}.jpg")
                        app.contentResolver.openInputStream(uri)?.use { input ->
                            file.outputStream().use { input.copyTo(it) }
                        } ?: return@runCatching null
                        val preview = com.renamekk.convertor.scan.ImageOps.decode(file, 1100)
                        val quad = preview?.let { bmp ->
                            com.renamekk.convertor.scan.DocDetector.detect(bmp, thorough = true)?.quad.also { bmp.recycle() }
                        }
                        com.renamekk.convertor.scan.ScanPage(
                            id = scanPageId,
                            original = file,
                            quad = quad ?: com.renamekk.convertor.scan.Quad.FULL,
                        )
                    }.getOrNull()
                }
            }
            if (added.isEmpty()) throw DocError.Io("no image could be imported")
            updateScan { it.copy(pages = it.pages + added, currentIndex = it.pages.size) }
            update { it.copy(screen = Screen.ScanReview) }
        }
    }

    fun updateScanPage(index: Int, transform: (com.renamekk.convertor.scan.ScanPage) -> com.renamekk.convertor.scan.ScanPage) {
        updateScan { scan ->
            if (index !in scan.pages.indices) return@updateScan scan
            scan.copy(pages = scan.pages.toMutableList().also { it[index] = transform(it[index]) })
        }
    }

    fun selectScanPage(index: Int) {
        updateScan { it.copy(currentIndex = index.coerceIn(0, (it.pages.size - 1).coerceAtLeast(0))) }
    }

    fun moveScanPage(from: Int, to: Int) {
        updateScan { scan ->
            if (from !in scan.pages.indices || to !in scan.pages.indices) return@updateScan scan
            val pages = scan.pages.toMutableList()
            val page = pages.removeAt(from)
            pages.add(to, page)
            scan.copy(pages = pages, currentIndex = to)
        }
    }

    fun deleteScanPage(index: Int) {
        updateScan { scan ->
            if (index !in scan.pages.indices) return@updateScan scan
            runCatching { scan.pages[index].original.delete() }
            val pages = scan.pages.toMutableList().also { it.removeAt(index) }
            scan.copy(
                pages = pages,
                currentIndex = scan.currentIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
            )
        }
        if (_state.value.scan.pages.isEmpty()) {
            update { it.copy(screen = Screen.Scanner) }
        }
    }

    fun duplicateScanPage(index: Int) {
        updateScan { scan ->
            if (index !in scan.pages.indices) return@updateScan scan
            val source = scan.pages[index]
            val copyFile = File(scanDir, "dup-${++scanPageId}.jpg")
            runCatching { source.original.copyTo(copyFile, overwrite = true) }
                .onFailure { return@updateScan scan }
            val copy = source.copy(id = scanPageId, original = copyFile)
            scan.copy(
                pages = scan.pages.toMutableList().also { it.add(index + 1, copy) },
                currentIndex = index + 1,
            )
        }
    }

    /** OCR for one page or every page ([index] == null). */
    fun recognizeScan(index: Int?) {
        val app = getApplication<Application>()
        val scan = _state.value.scan
        val targets = if (index != null) listOf(index) else scan.pages.indices.toList()
        if (targets.isEmpty()) return
        runTask(
            Busy(app.getString(com.renamekk.convertor.R.string.status_recognizing), progress = 0f, cancellable = true),
        ) {
            withContext(Dispatchers.IO) {
                targets.forEachIndexed { done, pageIndex ->
                    val page = _state.value.scan.pages.getOrNull(pageIndex) ?: return@forEachIndexed
                    val bitmap = com.renamekk.convertor.scan.ImageOps.processPage(page, 1800)
                        ?: throw DocError.Io("could not read page ${pageIndex + 1}")
                    val text = try {
                        ocr.recognize(listOf(bitmap)).firstOrNull().orEmpty()
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    updateScanPageInternal(pageIndex) { it.copy(ocrText = text) }
                    update { st ->
                        st.copy(busy = st.busy?.copy(progress = (done + 1f) / targets.size))
                    }
                }
            }
            update {
                it.copy(
                    warnings = it.warnings + DocWarning(DocWarning.Code.OCR_APPROXIMATE, "scan OCR"),
                )
            }
        }
    }

    private fun updateScanPageInternal(index: Int, transform: (com.renamekk.convertor.scan.ScanPage) -> com.renamekk.convertor.scan.ScanPage) {
        updateScan { scan ->
            if (index !in scan.pages.indices) return@updateScan scan
            scan.copy(pages = scan.pages.toMutableList().also { it[index] = transform(it[index]) })
        }
    }

    fun setScanOcrText(index: Int, text: String) {
        updateScanPageInternal(index) { it.copy(ocrText = text) }
    }

    fun exportScan(kind: ScanExportKind) {
        val app = getApplication<Application>()
        val pages = _state.value.scan.pages
        if (pages.isEmpty()) return
        val exporter = com.renamekk.convertor.scan.ScanExporter(fonts, ocr)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        val (name, format) = when (kind) {
            ScanExportKind.PDF -> "Скан-$stamp.pdf" to DocFormat.PDF
            ScanExportKind.PDF_SEARCHABLE -> "Скан-$stamp.pdf" to DocFormat.PDF
            ScanExportKind.DOCX -> "Скан-$stamp.docx" to DocFormat.DOCX
        }
        val label = when (kind) {
            ScanExportKind.PDF -> app.getString(com.renamekk.convertor.R.string.scan_exporting_pdf)
            ScanExportKind.PDF_SEARCHABLE -> app.getString(com.renamekk.convertor.R.string.scan_exporting_searchable)
            ScanExportKind.DOCX -> app.getString(com.renamekk.convertor.R.string.scan_exporting_docx)
        }
        runTask(Busy(label, progress = 0f, cancellable = true)) {
            val output = File(workspace.exports, name)
            val progress: (Float) -> Unit = { p ->
                update { it.copy(busy = it.busy?.copy(progress = p)) }
            }
            val cancelled = { runningJob?.isCancelled == true }
            withContext(Dispatchers.IO) {
                when (kind) {
                    ScanExportKind.PDF -> exporter.exportPdf(pages, output, progress, cancelled)
                    ScanExportKind.PDF_SEARCHABLE ->
                        exporter.exportSearchablePdf(pages, output, progress, cancelled)
                    ScanExportKind.DOCX -> {
                        // Make sure every page has text before building the DOCX.
                        pages.forEachIndexed { i, page ->
                            if (page.ocrText == null) {
                                val bitmap = com.renamekk.convertor.scan.ImageOps.processPage(page, 1800)
                                    ?: throw DocError.Io("could not read page ${i + 1}")
                                val text = try {
                                    ocr.recognize(listOf(bitmap)).firstOrNull().orEmpty()
                                } finally {
                                    if (!bitmap.isRecycled) bitmap.recycle()
                                }
                                updateScanPageInternal(i) { it.copy(ocrText = text) }
                                progress((i + 1f) / (pages.size + 1))
                            }
                        }
                        exporter.exportDocx(_state.value.scan.pages, output, progress)
                    }
                }
            }
            updateScan { it.copy(export = ScanExportResult(output, name, format)) }
        }
    }

    fun dismissScanExport() = updateScan { it.copy(export = null) }

    /** Opens the exported document in the matching editor. */
    fun openScanExport() {
        val export = _state.value.scan.export ?: return
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_opening))) {
            closeSessionQuietly()
            session = DocumentSession.fromFile(
                app, workspace, drafts, fonts, export.file, export.format, export.name,
            )
            updateScan { it.copy(export = null) }
            update { it.copy(screen = Screen.Editor, revision = it.revision + 1) }
        }
    }

    /** Saves the exported scan to a user-picked destination. */
    fun saveScanExport(uri: Uri) {
        val export = _state.value.scan.export ?: return
        val app = getApplication<Application>()
        runTask(Busy(app.getString(com.renamekk.convertor.R.string.status_saving))) {
            withContext(Dispatchers.IO) {
                AtomicSave.writeVerified(
                    context = app,
                    workspace = workspace,
                    target = uri,
                    format = export.format,
                    produce = { staged -> export.file.copyTo(staged, overwrite = true) },
                    verify = { file ->
                        when (export.format) {
                            DocFormat.PDF -> PdfIo.verify(file)
                            DocFormat.DOCX -> DocxFile.verify(file)
                            DocFormat.DOC -> throw DocError.ReadOnly("DOC is never written")
                        }
                    },
                )
            }
            rememberDestination(uri)
            recents.record(uri, export.name, export.format, export.file.length())
            update { it.copy(message = app.getString(com.renamekk.convertor.R.string.status_saved)) }
        }
    }

    /** Discards the scan session and all its captured files. */
    fun discardScan() {
        val pages = _state.value.scan.pages
        viewModelScope.launch(Dispatchers.IO) {
            pages.forEach { runCatching { it.original.delete() } }
        }
        updateScan { ScanState() }
        update { it.copy(screen = Screen.Home) }
    }

    fun scanCaptureFile(): File = File(scanDir, "cap-${System.nanoTime()}.jpg")

    override fun onCleared() {
        super.onCleared()
        runCatching { session?.close() }
    }

    private companion object {
        const val KEY_ASKED_DEFAULT_APP = "asked_default_app"
    }
}
