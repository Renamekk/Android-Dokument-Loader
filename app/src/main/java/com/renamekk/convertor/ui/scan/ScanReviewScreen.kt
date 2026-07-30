package com.renamekk.convertor.ui.scan

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.core.content.FileProvider
import com.renamekk.convertor.R
import com.renamekk.convertor.scan.DocDetector
import com.renamekk.convertor.scan.ImageOps
import com.renamekk.convertor.scan.Quad
import com.renamekk.convertor.scan.ScanFilter
import com.renamekk.convertor.scan.ScanPage
import com.renamekk.convertor.ui.MainViewModel
import com.renamekk.convertor.ui.ScanExportKind
import com.renamekk.convertor.ui.ScanState
import com.renamekk.convertor.ui.common.ChoiceDialog
import com.renamekk.convertor.ui.common.ChoiceOption
import com.renamekk.convertor.ui.common.ConfirmDialog
import com.renamekk.convertor.ui.common.DangerConfirmDialog
import com.renamekk.convertor.ui.common.FullScreenDialog
import com.renamekk.convertor.ui.common.LabeledSlider
import com.renamekk.convertor.ui.common.ToolButton
import com.renamekk.convertor.ui.common.ToolStrip
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ReviewPanel { NONE, FILTERS, OCR, MORE }

/**
 * The post-capture screen: page preview, thumbnails, filters, crop/rotate,
 * text extraction and export. Every adjustment is non-destructive — the recipe
 * is replayed from the untouched capture at full quality on export.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanReviewScreen(vm: MainViewModel, scan: ScanState) {
    val context = LocalContext.current
    val pages = scan.pages
    val index = scan.currentIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val page = pages.getOrNull(index)

    var panel by remember { mutableStateOf(ReviewPanel.NONE) }
    var cropping by remember { mutableStateOf(false) }
    var showExportChoice by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }

    val saveExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(scan.export?.format?.mime ?: "application/pdf"),
    ) { uri -> uri?.let(vm::saveScanExport) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.scan_review_title))
                        if (pages.isNotEmpty()) {
                            Text(
                                stringResource(R.string.status_page, index + 1, pages.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { vm.addMoreScans() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    // Debounced: a double tap used to stack two export dialogs.
                    val startExport = com.renamekk.convertor.ui.common.rememberDebounced {
                        showExportChoice = true
                    }
                    Button(
                        onClick = startExport,
                        enabled = pages.isNotEmpty(),
                        modifier = Modifier.padding(end = 12.dp),
                    ) { Text(stringResource(R.string.scan_export)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // ---- big preview ----
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (page == null) {
                    Text(stringResource(R.string.scan_no_pages))
                } else {
                    val preview by producePageBitmap(page, 1200)
                    val current = preview
                    if (current == null) {
                        CircularProgressIndicator()
                    } else {
                        Image(
                            bitmap = current.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_page_thumbnail, index + 1),
                            modifier = Modifier.fillMaxSize().padding(12.dp),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    // Page navigation arrows
                    if (index > 0) {
                        IconButton(
                            onClick = { vm.selectScanPage(index - 1) },
                            modifier = Modifier.align(Alignment.CenterStart),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.scan_prev_page))
                        }
                    }
                    if (index < pages.size - 1) {
                        IconButton(
                            onClick = { vm.selectScanPage(index + 1) },
                            modifier = Modifier.align(Alignment.CenterEnd),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.scan_next_page))
                        }
                    }
                }
            }

            // ---- the two things to do with a fresh scan ----
            //
            // After the first page the question is simply "fix this one, or shoot the
            // next one"; those two answers get large, labelled buttons of their own
            // instead of being hidden among the editing tools.
            if (page != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { cropping = true; panel = ReviewPanel.NONE },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(ConvertorIcons.Crop, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.scan_edit_page))
                    }
                    Button(
                        onClick = { vm.addMoreScans() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(ConvertorIcons.Camera, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.scan_add_more))
                    }
                }
            }

            // ---- thumbnails ----
            LazyRow(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
            ) {
                items(pages, key = { it.id }) { p ->
                    val i = pages.indexOf(p)
                    val thumb by producePageBitmap(p, 200)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(width = 56.dp, height = 76.dp)
                                .background(
                                    if (i == index) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(8.dp),
                                )
                                .padding(2.dp)
                                .clickable { vm.selectScanPage(i) },
                            contentAlignment = Alignment.Center,
                        ) {
                            thumb?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                        Text("${i + 1}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                item {
                    Box(
                        Modifier
                            .size(width = 56.dp, height = 76.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .clickable { vm.addMoreScans() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.scan_add_page))
                    }
                }
            }

            // ---- tool panels ----
            if (page != null) {
                when (panel) {
                    ReviewPanel.FILTERS -> FiltersPanel(vm, index, page)
                    ReviewPanel.OCR -> OcrPanel(vm, index, page, pages.size)
                    ReviewPanel.MORE -> MorePanel(
                        vm = vm,
                        index = index,
                        pageCount = pages.size,
                        onRetake = { vm.retakePage(index) },
                        onDelete = { confirmDelete = true },
                    )
                    ReviewPanel.NONE -> Unit
                }
            }

            // ---- bottom actions ----
            // The strip scrolls sideways and honours the navigation bar, so on a tall
            // narrow phone the last button is reachable instead of clipped off the edge.
            ToolStrip(
                Modifier
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .padding(vertical = 4.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
            ) {
                ToolButton(
                    icon = ConvertorIcons.Crop,
                    label = stringResource(R.string.scan_crop_rotate),
                    selected = cropping,
                    onClick = { cropping = true; panel = ReviewPanel.NONE },
                    width = 84.dp,
                )
                ToolButton(
                    icon = ConvertorIcons.Sliders,
                    label = stringResource(R.string.scan_filters),
                    selected = panel == ReviewPanel.FILTERS,
                    onClick = { panel = if (panel == ReviewPanel.FILTERS) ReviewPanel.NONE else ReviewPanel.FILTERS },
                    width = 84.dp,
                )
                ToolButton(
                    icon = ConvertorIcons.Text,
                    label = stringResource(R.string.scan_extract_text),
                    selected = panel == ReviewPanel.OCR,
                    onClick = { panel = if (panel == ReviewPanel.OCR) ReviewPanel.NONE else ReviewPanel.OCR },
                    width = 92.dp,
                )
                ToolButton(
                    icon = ConvertorIcons.More,
                    label = stringResource(R.string.more),
                    selected = panel == ReviewPanel.MORE,
                    onClick = { panel = if (panel == ReviewPanel.MORE) ReviewPanel.NONE else ReviewPanel.MORE },
                    width = 84.dp,
                )
            }
        }
    }

    // ---- crop overlay ----
    if (cropping && page != null) {
        CropDialog(
            page = page,
            onApply = { quad ->
                vm.updateScanPage(index) { it.copy(quad = quad) }
                cropping = false
            },
            onDismiss = { cropping = false },
        )
    }

    // ---- export choice ----
    if (showExportChoice) {
        ExportChoiceDialog(
            onPick = { kind -> showExportChoice = false; vm.exportScan(kind) },
            onDismiss = { showExportChoice = false },
        )
    }

    // ---- export result ----
    //
    // Four follow-up actions with Russian labels never fitted in an AlertDialog's button
    // row — that is exactly where "Сохранить как…" and "Закрыть" ended up printed on top
    // of one another. Full-width rows cannot collide, whatever the label or font size.
    scan.export?.let { export ->
        ChoiceDialog(
            onDismiss = vm::dismissScanExport,
            title = stringResource(R.string.scan_export_done_title),
            message = stringResource(R.string.scan_export_done_message, export.name),
            options = listOf(
                ChoiceOption(
                    title = stringResource(R.string.scan_open_result),
                    icon = ConvertorIcons.Eye,
                    tint = Brand.docx,
                    onClick = vm::openScanExport,
                ),
                ChoiceOption(
                    title = stringResource(R.string.save_as),
                    icon = ConvertorIcons.SaveAs,
                    tint = Brand.scan,
                    onClick = { saveExportLauncher.launch(export.name) },
                ),
                ChoiceOption(
                    title = stringResource(R.string.share),
                    icon = ConvertorIcons.Share,
                    tint = Brand.image,
                    onClick = {
                        val uri = FileProvider.getUriForFile(
                            context, "${context.packageName}.fileprovider", export.file,
                        )
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = export.format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    },
                ),
                ChoiceOption(
                    title = stringResource(R.string.scan_to_home),
                    icon = ConvertorIcons.FolderOpen,
                    tint = Brand.tool,
                    onClick = { vm.dismissScanExport(); vm.discardScan() },
                ),
            ),
        )
    }

    if (confirmDelete) {
        DangerConfirmDialog(
            title = stringResource(R.string.scan_delete_page_title),
            message = stringResource(R.string.confirm_delete_page, index + 1),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { confirmDelete = false; vm.deleteScanPage(index) },
            onDismiss = { confirmDelete = false },
        )
    }

    if (showDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.scan_discard_title),
            message = stringResource(R.string.scan_discard_message),
            confirmLabel = stringResource(R.string.scan_discard_confirm),
            onConfirm = { showDiscard = false; vm.discardScan() },
            onDismiss = { showDiscard = false },
        )
    }

    BackHandler {
        if (pages.isEmpty()) vm.goHome() else showDiscard = true
    }
}

/** Renders a page through its full recipe off the UI thread. */
@Composable
private fun producePageBitmap(page: ScanPage, maxDim: Int) =
    produceState<Bitmap?>(
        initialValue = null,
        page.id, page.quad, page.rotationDegrees, page.filter, page.brightness, page.contrast, maxDim,
    ) {
        value = withContext(Dispatchers.Default) {
            runCatching { ImageOps.processPage(page, maxDim) }.getOrNull()
        }
    }

@Composable
private fun ReviewAction(
    icon: @Composable () -> Unit,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Surface(
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            shape = RoundedCornerShape(12.dp),
        ) {
            Box(Modifier.padding(6.dp)) { icon() }
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

// ------------------------------------------------------------------ panels

@Composable
private fun FiltersPanel(vm: MainViewModel, index: Int, page: ScanPage) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterOption(R.string.filter_original, page.filter == ScanFilter.ORIGINAL) {
                    vm.updateScanPage(index) { it.copy(filter = ScanFilter.ORIGINAL) }
                }
                FilterOption(R.string.filter_auto, page.filter == ScanFilter.AUTO) {
                    vm.updateScanPage(index) { it.copy(filter = ScanFilter.AUTO) }
                }
                FilterOption(R.string.filter_color, page.filter == ScanFilter.COLOR) {
                    vm.updateScanPage(index) { it.copy(filter = ScanFilter.COLOR) }
                }
                FilterOption(R.string.filter_gray, page.filter == ScanFilter.GRAY) {
                    vm.updateScanPage(index) { it.copy(filter = ScanFilter.GRAY) }
                }
                FilterOption(R.string.filter_bw, page.filter == ScanFilter.BLACK_WHITE) {
                    vm.updateScanPage(index) { it.copy(filter = ScanFilter.BLACK_WHITE) }
                }
            }
            LabeledSlider(
                label = stringResource(R.string.scan_brightness),
                value = page.brightness.toFloat(),
                onValueChange = { v -> vm.updateScanPage(index) { it.copy(brightness = v.toInt()) } },
                valueRange = -100f..100f,
                onReset = { vm.updateScanPage(index) { it.copy(brightness = 0) } },
            )
            LabeledSlider(
                label = stringResource(R.string.scan_contrast),
                value = page.contrast.toFloat(),
                onValueChange = { v -> vm.updateScanPage(index) { it.copy(contrast = v.toInt()) } },
                valueRange = -100f..100f,
                onReset = { vm.updateScanPage(index) { it.copy(contrast = 0) } },
            )
            ToolStrip(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) {
                OutlinedButton(onClick = {
                    vm.updateScanPage(index) { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
                }) {
                    Icon(ConvertorIcons.Rotate, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.page_rotate))
                }
                OutlinedButton(onClick = {
                    vm.updateScanPage(index) { it.copy(brightness = 0, contrast = 0, filter = ScanFilter.AUTO) }
                }) { Text(stringResource(R.string.scan_reset_adjust)) }
            }
        }
    }
}

@Composable
private fun FilterOption(labelRes: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(stringResource(labelRes)) })
}

@Composable
private fun OcrPanel(vm: MainViewModel, index: Int, page: ScanPage, pageCount: Int) {
    val clipboard = LocalClipboardManager.current
    var text by remember(page.id, page.ocrText) { mutableStateOf(page.ocrText.orEmpty()) }

    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.recognizeScan(index) }) {
                    Text(
                        stringResource(
                            if (page.ocrText == null) R.string.scan_ocr_this_page else R.string.scan_ocr_again,
                        ),
                    )
                }
                if (pageCount > 1) {
                    OutlinedButton(onClick = { vm.recognizeScan(null) }) {
                        Text(stringResource(R.string.scan_ocr_all_pages))
                    }
                }
            }
            if (page.ocrText != null) {
                Text(
                    stringResource(R.string.scan_ocr_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        vm.setScanOcrText(index, it)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 200.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.scan_copy_text))
                    }
                }
            } else {
                Text(
                    stringResource(R.string.scan_ocr_explain),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MorePanel(
    vm: MainViewModel,
    index: Int,
    pageCount: Int,
    onRetake: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        ToolStrip(Modifier.padding(vertical = 8.dp)) {
            OutlinedButton(onClick = onRetake) {
                Icon(ConvertorIcons.Camera, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.scan_retake))
            }
            OutlinedButton(onClick = { vm.duplicateScanPage(index) }) {
                Icon(ConvertorIcons.Copy, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.page_duplicate))
            }
            OutlinedButton(
                onClick = onDelete,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                    contentColor = Brand.danger,
                ),
            ) {
                Icon(ConvertorIcons.Trash, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.delete))
            }
            OutlinedButton(
                onClick = { vm.moveScanPage(index, index - 1) },
                enabled = index > 0,
            ) { Text(stringResource(R.string.scan_move_left)) }
            OutlinedButton(
                onClick = { vm.moveScanPage(index, index + 1) },
                enabled = index < pageCount - 1,
            ) { Text(stringResource(R.string.scan_move_right)) }
        }
    }
}

// ------------------------------------------------------------------ crop editor

/**
 * Manual four-corner adjustment with automatic re-detection.
 *
 * This is a full-screen editor rather than a dialog. In a dialog the picture was squeezed
 * into the platform's default width, the Russian title was clipped to "Обрезка и", and —
 * worst of all — the draggable corner handles landed underneath the dialog's own buttons.
 * Here the image owns the middle of the screen and every control sits outside it.
 */
@Composable
private fun CropDialog(
    page: ScanPage,
    onApply: (Quad) -> Unit,
    onDismiss: () -> Unit,
) {
    var quad by remember(page.id) { mutableStateOf(page.quad) }
    val original by produceState<Bitmap?>(initialValue = null, page.id) {
        value = withContext(Dispatchers.Default) {
            runCatching { ImageOps.decode(page.original, 1200) }.getOrNull()
        }
    }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var dragCorner by remember { mutableStateOf(-1) }

    FullScreenDialog(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(ConvertorIcons.Close, contentDescription = stringResource(R.string.cancel))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.scan_crop_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.scan_crop_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Button(onClick = { onApply(quad) }, modifier = Modifier.padding(start = 8.dp)) {
                    Text(stringResource(R.string.done))
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    // Room for the handles to be grabbed even at the very edge of the sheet.
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                    val bitmap = original
                    if (bitmap == null) {
                        CircularProgressIndicator()
                    } else {
                        val aspect = bitmap.width.toFloat() / bitmap.height
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspect)
                                .onSizeChanged { viewSize = it },
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds,
                            )
                            Canvas(
                                Modifier
                                    .fillMaxSize()
                                    .pointerInput(page.id) {
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                val p = quad.points()
                                                var best = -1
                                                var bestDist = Float.MAX_VALUE
                                                for (i in 0 until 4) {
                                                    val cx = p[i * 2] * size.width
                                                    val cy = p[i * 2 + 1] * size.height
                                                    val dx = offset.x - cx
                                                    val dy = offset.y - cy
                                                    val d = dx * dx + dy * dy
                                                    if (d < bestDist) { bestDist = d; best = i }
                                                }
                                                // Accept the grab within ~48 dp of a corner.
                                                dragCorner = if (bestDist < (48.dp.toPx() * 48.dp.toPx())) best else -1
                                            },
                                            onDrag = { change, _ ->
                                                if (dragCorner < 0) return@detectDragGestures
                                                val nx = (change.position.x / size.width).coerceIn(0f, 1f)
                                                val ny = (change.position.y / size.height).coerceIn(0f, 1f)
                                                quad = when (dragCorner) {
                                                    0 -> quad.copy(x0 = nx, y0 = ny)
                                                    1 -> quad.copy(x1 = nx, y1 = ny)
                                                    2 -> quad.copy(x2 = nx, y2 = ny)
                                                    else -> quad.copy(x3 = nx, y3 = ny)
                                                }
                                            },
                                            onDragEnd = { dragCorner = -1 },
                                        )
                                    },
                            ) {
                                val p = quad.points()
                                val path = Path().apply {
                                    moveTo(p[0] * size.width, p[1] * size.height)
                                    lineTo(p[2] * size.width, p[3] * size.height)
                                    lineTo(p[4] * size.width, p[5] * size.height)
                                    lineTo(p[6] * size.width, p[7] * size.height)
                                    close()
                                }
                                drawPath(path, Color(0x3300BCD4))
                                drawPath(path, Color(0xFF00BCD4), style = Stroke(width = 2.dp.toPx()))
                                for (i in 0 until 4) {
                                    drawCircle(
                                        Color.White,
                                        radius = 10.dp.toPx(),
                                        center = Offset(p[i * 2] * size.width, p[i * 2 + 1] * size.height),
                                    )
                                    drawCircle(
                                        Color(0xFF00BCD4),
                                        radius = 7.dp.toPx(),
                                        center = Offset(p[i * 2] * size.width, p[i * 2 + 1] * size.height),
                                    )
                                }
                            }
                        }
                    }
            }

            // Controls live below the picture, so nothing can sit on a corner handle.
            ToolStrip(
                Modifier.padding(vertical = 10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            ) {
                OutlinedButton(onClick = {
                    original?.let { bmp ->
                        DocDetector.detect(bmp)?.let { quad = it.quad }
                    }
                }) {
                    Icon(ConvertorIcons.Auto, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.scan_crop_auto))
                }
                OutlinedButton(onClick = { quad = Quad.FULL }) {
                    Text(stringResource(R.string.scan_crop_full))
                }
                OutlinedButton(onClick = { quad = page.quad }) {
                    Text(stringResource(R.string.scan_crop_reset))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ export choice

@Composable
private fun ExportChoiceDialog(onPick: (ScanExportKind) -> Unit, onDismiss: () -> Unit) {
    ChoiceDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.scan_export_title),
        dismissLabel = stringResource(R.string.cancel),
        options = listOf(
            ChoiceOption(
                title = stringResource(R.string.scan_export_pdf),
                description = stringResource(R.string.scan_export_pdf_desc),
                icon = ConvertorIcons.Pdf,
                tint = Brand.pdf,
                onClick = { onPick(ScanExportKind.PDF) },
            ),
            ChoiceOption(
                title = stringResource(R.string.scan_export_pdf_searchable),
                description = stringResource(R.string.scan_export_pdf_searchable_desc),
                icon = ConvertorIcons.Search,
                tint = Brand.pdf,
                onClick = { onPick(ScanExportKind.PDF_SEARCHABLE) },
            ),
            ChoiceOption(
                title = stringResource(R.string.scan_export_docx),
                description = stringResource(R.string.scan_export_docx_desc),
                icon = ConvertorIcons.Docx,
                tint = Brand.docx,
                onClick = { onPick(ScanExportKind.DOCX) },
            ),
        ),
    )
}
