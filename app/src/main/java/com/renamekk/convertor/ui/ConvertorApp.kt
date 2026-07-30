package com.renamekk.convertor.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import com.renamekk.convertor.R
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.ui.common.BusyOverlay
import com.renamekk.convertor.ui.common.ChoiceDialog
import com.renamekk.convertor.ui.common.ChoiceOption
import com.renamekk.convertor.ui.common.ConfirmDialog
import com.renamekk.convertor.ui.common.ConvertorDialog
import com.renamekk.convertor.ui.common.ErrorDialog
import com.renamekk.convertor.ui.common.WarningsDialog
import com.renamekk.convertor.ui.convert.ConvertScreen
import com.renamekk.convertor.ui.editor.PdfEditorScreen
import com.renamekk.convertor.ui.editor.UnifiedEditorScreen
import com.renamekk.convertor.ui.home.HomeScreen
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons
import com.renamekk.convertor.ui.theme.ConvertorTheme
import kotlinx.coroutines.launch

private val OPEN_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertorApp(vm: MainViewModel) {
    val state by vm.state.collectAsState()
    val recents by vm.recents.entries.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    // Editing mode is deliberately separate from viewing and survives rotation.
    var editing by rememberSaveable { mutableStateOf(false) }
    var showUnsavedGuard by remember { mutableStateOf(false) }
    var pendingSaveAsCopy by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val session = vm.session

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::openUri) }

    val convertSourceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::setConversionSource) }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(session?.format?.mime ?: "application/pdf"),
    ) { uri ->
        val current = vm.session
        if (uri != null && current != null) {
            val name = current.displayName
            if (pendingSaveAsCopy) vm.saveCopy(uri, name) else vm.saveAs(uri, name)
        }
        pendingSaveAsCopy = false
    }

    val saveConversionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(
            state.conversion?.resultMime ?: state.conversion?.target?.mime ?: "application/pdf",
        ),
    ) { uri -> uri?.let(vm::saveConversionResult) }

    val convertImagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(50),
    ) { uris -> if (uris.isNotEmpty()) vm.setConversionImages(uris) }

    val editorImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(vm::insertEditorImage) }

    // Reading the controller's revision here is what makes the toolbar's undo/redo and
    // "unsaved" state follow what happens inside the editor.
    val editorController = session?.editor
    @Suppress("UNUSED_VARIABLE")
    val editorRevision = editorController?.revision ?: 0

    // A freshly created or freshly converted document opens ready to type in.
    LaunchedEffect(state.editModeRequest) {
        if (state.editModeRequest > 0) editing = true
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.dismissMessage()
        }
    }

    ConvertorTheme(state.theme) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                when (state.screen) {
                    Screen.Home, Screen.Scanner, Screen.ScanReview -> Unit
                    Screen.Convert -> TopAppBar(
                        title = { Text(stringResource(R.string.convert_title)) },
                        navigationIcon = {
                            IconButton(onClick = vm::goHome) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.back),
                                )
                            }
                        },
                    )
                    Screen.Editor -> TopAppBar(
                        title = {
                            Column {
                                Text(
                                    session?.displayName ?: "",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    when {
                                        session == null -> ""
                                        session.readOnly -> stringResource(R.string.status_readonly)
                                        session.isDirty -> stringResource(R.string.status_unsaved)
                                        else -> stringResource(R.string.status_saved)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    // One line only: a wrapped status used to push the
                                    // title bar to three rows on a narrow screen.
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = {
                                if (session?.isDirty == true) showUnsavedGuard = true else vm.closeDocument()
                            }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.back),
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = { editing = !editing }) {
                                Icon(
                                    if (editing) Icons.Filled.Visibility else Icons.Filled.Edit,
                                    contentDescription = stringResource(
                                        if (editing) R.string.mode_switch_to_view else R.string.mode_switch_to_edit,
                                    ),
                                )
                            }
                            if (editing) {
                                IconButton(onClick = vm::undo, enabled = session?.canUndo == true) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Undo,
                                        contentDescription = stringResource(R.string.undo),
                                    )
                                }
                                IconButton(onClick = vm::redo, enabled = session?.canRedo == true) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Redo,
                                        contentDescription = stringResource(R.string.redo),
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val current = vm.session ?: return@IconButton
                                    // A document that has no destination yet — a new file,
                                    // or a PDF that was made editable — must go through
                                    // "Save as" so nothing is overwritten by surprise.
                                    if (current.targetUri != null && !current.readOnly) {
                                        vm.save()
                                    } else {
                                        pendingSaveAsCopy = false
                                        saveAsLauncher.launch(current.displayName)
                                    }
                                },
                                enabled = session?.readOnly == false,
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.save))
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.more),
                                    )
                                }
                                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.save_as)) },
                                        onClick = {
                                            menuOpen = false
                                            pendingSaveAsCopy = false
                                            session?.let { saveAsLauncher.launch(it.displayName) }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.save_copy)) },
                                        onClick = {
                                            menuOpen = false
                                            pendingSaveAsCopy = true
                                            session?.let { saveAsLauncher.launch("copy-${it.displayName}") }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.share)) },
                                        onClick = {
                                            menuOpen = false
                                            scope.launch {
                                                vm.exportForSharing()?.let { file ->
                                                    val uri = FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        file,
                                                    )
                                                    val send = Intent(Intent.ACTION_SEND).apply {
                                                        type = session?.format?.mime ?: "*/*"
                                                        putExtra(Intent.EXTRA_STREAM, uri)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(
                                                        Intent.createChooser(send, null),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                    if (session?.format == DocFormat.PDF) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.print)) },
                                            onClick = {
                                                menuOpen = false
                                                scope.launch {
                                                    vm.exportForSharing()?.let { file ->
                                                        printPdf(context, file, session.displayName)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (state.warnings.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.warnings_title)) },
                                            onClick = { menuOpen = false },
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (state.screen) {
                    Screen.Home -> HomeScreen(
                        recents = recents,
                        onOpen = { openLauncher.launch(OPEN_MIME_TYPES) },
                        onCreateDocx = vm::createDocx,
                        onCreatePdf = { size, landscape -> vm.createPdf(size, landscape) },
                        onScan = {
                            // An unfinished scan session is resumed, not silently dropped.
                            if (state.scan.pages.isNotEmpty()) vm.openScanReview() else vm.openScanner()
                        },
                        onConvert = vm::openConvert,
                        onOpenRecent = { vm.openUri(it.parsedUri) },
                        onForgetRecent = { entry -> scope.launch { vm.recents.forget(entry.uri) } },
                        onDeleteRecentFile = vm::deleteRecentFile,
                        onShareRecent = { entry ->
                            scope.launch {
                                val file = vm.prepareRecentForSharing(entry)
                                if (file != null) {
                                    val uri = FileProvider.getUriForFile(
                                        context, "${context.packageName}.fileprovider", file,
                                    )
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = entry.format.mime
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(send, null))
                                } else {
                                    snackbar.showSnackbar(
                                        context.getString(R.string.error_source_unavailable),
                                    )
                                }
                            }
                        },
                    )

                    Screen.Scanner -> com.renamekk.convertor.ui.scan.ScannerScreen(
                        vm = vm,
                        pageCount = state.scan.pages.size,
                        retakeMode = state.scan.retakeIndex != null,
                        mode = state.scan.mode,
                    )

                    Screen.ScanReview -> com.renamekk.convertor.ui.scan.ScanReviewScreen(
                        vm = vm,
                        scan = state.scan,
                    )

                    Screen.Editor -> {
                        val current = vm.session
                        val controller = current?.editor
                        when {
                            // One editor for DOCX, for new PDFs and for PDFs the user
                            // asked to make editable.
                            controller != null -> UnifiedEditorScreen(
                                controller = controller,
                                metrics = vm.metrics,
                                editing = editing,
                                onPickImage = {
                                    editorImageLauncher.launch(
                                        androidx.activity.result.PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                                        ),
                                    )
                                },
                                onExportPdf = vm::convertCurrentDocument,
                            )
                            // A PDF opened for reading keeps the viewer with its
                            // annotation, page and search tools.
                            current != null && current.format == DocFormat.PDF ->
                                PdfEditorScreen(vm, current, state.revision, editing)

                            else -> Unit
                        }
                    }

                    Screen.Convert -> ConvertScreen(
                        state = state.conversion ?: ConversionState(),
                        onPickSource = { convertSourceLauncher.launch(OPEN_MIME_TYPES) },
                        onPickImages = {
                            convertImagesLauncher.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                        onTarget = { format -> vm.updateConversion { it.copy(target = format) } },
                        onToImages = { on -> vm.updateConversion { it.copy(toImages = on) } },
                        onOcr = { on -> vm.updateConversion { it.copy(useOcr = on) } },
                        onFrom = { v -> vm.updateConversion { it.copy(fromPage = v.filter(Char::isDigit)) } },
                        onTo = { v -> vm.updateConversion { it.copy(toPage = v.filter(Char::isDigit)) } },
                        onConvert = vm::runConversion,
                        onSaveResult = {
                            state.conversion?.resultName?.let { saveConversionLauncher.launch(it) }
                        },
                        onOpenResult = vm::openConversionResult,
                        onShareResult = {
                            val conversion = state.conversion
                            val file = conversion?.resultFile
                            if (file != null) {
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.fileprovider", file,
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = conversion.resultMime ?: "*/*"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, null))
                            }
                        },
                    )
                }

                state.busy?.let { BusyOverlay(it, onCancel = vm::cancelRunning) }
            }
        }

        // ---- dialogs ----

        state.error?.let { ErrorDialog(it, onDismiss = vm::dismissError) }

        if (state.warnings.isNotEmpty()) {
            WarningsDialog(state.warnings, onDismiss = vm::dismissWarnings)
        }

        if (showUnsavedGuard) {
            ConfirmDialog(
                title = stringResource(R.string.unsaved_title),
                message = stringResource(R.string.unsaved_message),
                confirmLabel = stringResource(R.string.save),
                onConfirm = {
                    showUnsavedGuard = false
                    val current = vm.session
                    if (current?.readOnly == false && current.targetUri != null) {
                        vm.save()
                    } else {
                        pendingSaveAsCopy = false
                        current?.let { saveAsLauncher.launch(it.displayName) }
                    }
                },
                neutralLabel = stringResource(R.string.unsaved_discard),
                onNeutral = { showUnsavedGuard = false; vm.closeDocument() },
                onDismiss = { showUnsavedGuard = false },
            )
        }

        state.pendingDraft?.let { draft ->
            ConfirmDialog(
                title = stringResource(R.string.draft_title),
                message = stringResource(R.string.draft_message, draft.displayName),
                confirmLabel = stringResource(R.string.draft_restore),
                onConfirm = vm::recoverDraft,
                neutralLabel = stringResource(R.string.draft_discard),
                onNeutral = vm::discardDraft,
                onDismiss = vm::discardDraft,
            )
        }

        state.passwordFor?.let { PasswordDialog(state.passwordWrong, vm::submitPassword, vm::dismissPassword) }

        // Android does not let an app appoint itself as a default handler, so this is
        // honestly framed as an offer to open the system screen rather than a switch that
        // does it. Shown once and remembered either way.
        if (state.askDefaultApp && state.screen == Screen.Home) {
            ConvertorDialog(
                onDismiss = vm::dismissDefaultAppPrompt,
                title = stringResource(R.string.default_app_title),
                icon = ConvertorIcons.Document,
                iconTint = Brand.docx,
                body = {
                    Text(
                        stringResource(R.string.default_app_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                actions = {
                    androidx.compose.material3.TextButton(onClick = vm::dismissDefaultAppPrompt) {
                        Text(stringResource(R.string.default_app_later))
                    }
                    androidx.compose.material3.Button(
                        onClick = {
                            vm.dismissDefaultAppPrompt()
                            if (!openDefaultAppsSettings(context)) {
                                scope.launch {
                                    snackbar.showSnackbar(
                                        context.getString(R.string.default_app_unavailable),
                                    )
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.default_app_open_settings)) }
                },
            )
        }

        // Opening a PDF asks what the user actually wants, instead of guessing.
        state.pdfOpenChoice?.let { name ->
            ChoiceDialog(
                onDismiss = vm::dismissPdfChoice,
                title = stringResource(R.string.pdf_open_choice_title),
                message = stringResource(R.string.pdf_open_choice_message, name),
                dismissLabel = stringResource(R.string.pdf_open_as_is),
                options = listOf(
                    ChoiceOption(
                        title = stringResource(R.string.pdf_open_as_is),
                        description = stringResource(R.string.pdf_open_as_is_desc),
                        icon = ConvertorIcons.Eye,
                        tint = Brand.pdf,
                        onClick = vm::dismissPdfChoice,
                    ),
                    ChoiceOption(
                        title = stringResource(R.string.pdf_open_editable),
                        description = stringResource(R.string.pdf_open_editable_desc),
                        icon = ConvertorIcons.Edit,
                        tint = Brand.docx,
                        onClick = vm::convertOpenPdfToEditable,
                    ),
                ),
            )
        }
    }

    // Autosave: every change in the block editor schedules a debounced draft write, so a
    // crash costs the user seconds of work rather than the whole session.
    LaunchedEffect(editorRevision) {
        if (editorController != null && editorRevision > 0) vm.editorChanged()
    }

    // System back mirrors the in-app back action, including the unsaved-changes guard.
    // The scanner screens install their own handlers (discard confirmation), so they are
    // excluded here — a later-composed handler would otherwise be shadowed by this one.
    BackHandler(
        enabled = state.screen != Screen.Home &&
            state.screen != Screen.Scanner &&
            state.screen != Screen.ScanReview,
    ) {
        when (state.screen) {
            Screen.Editor -> if (session?.isDirty == true) showUnsavedGuard = true else vm.closeDocument()
            else -> vm.goHome()
        }
    }
}

@Composable
private fun PasswordDialog(wrong: Boolean, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.password_title)) },
        text = {
            Column {
                Text(stringResource(R.string.password_message))
                androidx.compose.material3.OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.password_hint)) },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    isError = wrong,
                    supportingText = if (wrong) {
                        { Text(stringResource(R.string.password_wrong)) }
                    } else {
                        null
                    },
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onSubmit(password) }) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Opens the system screen where a default app can be chosen.
 *
 * There is no API for an app to make itself the default document handler — by design —
 * so the most we can do is take the user straight to the right settings page. Returns
 * false when the device has no such screen, so the caller can say so instead of doing
 * nothing.
 */
private fun openDefaultAppsSettings(context: android.content.Context): Boolean {
    val candidates = listOf(
        Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return true
    }
    return false
}

/** Hands the PDF to the Android print framework. */
private fun printPdf(context: android.content.Context, file: java.io.File, name: String) {
    val printManager = context.getSystemService(android.content.Context.PRINT_SERVICE)
        as? android.print.PrintManager ?: return
    val adapter = object : android.print.PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: android.print.PrintAttributes?,
            newAttributes: android.print.PrintAttributes?,
            cancellationSignal: android.os.CancellationSignal?,
            callback: LayoutResultCallback,
            extras: android.os.Bundle?,
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = android.print.PrintDocumentInfo.Builder(name)
                .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out android.print.PageRange>?,
            destination: android.os.ParcelFileDescriptor,
            cancellationSignal: android.os.CancellationSignal?,
            callback: WriteResultCallback,
        ) {
            try {
                file.inputStream().use { input ->
                    java.io.FileOutputStream(destination.fileDescriptor).use { output ->
                        input.copyTo(output)
                    }
                }
                callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            }
        }
    }
    printManager.print(name, adapter, null)
}
