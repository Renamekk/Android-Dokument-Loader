package com.renamekk.convertor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.R
import com.renamekk.convertor.editor.BlockBox
import com.renamekk.convertor.editor.DocLayout
import com.renamekk.convertor.editor.DocMetrics
import com.renamekk.convertor.editor.EdAlign
import com.renamekk.convertor.editor.EdBlock
import com.renamekk.convertor.editor.LaidDoc
import com.renamekk.convertor.ui.common.PageScrubber
import com.renamekk.convertor.ui.common.ToolButton
import com.renamekk.convertor.ui.common.rememberZoomState
import com.renamekk.convertor.ui.common.rememberWindowInfo
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The one editor.
 *
 * DOCX files, new PDFs and PDFs made editable all arrive here as an
 * [com.renamekk.convertor.editor.EditorDoc], so the tools sit in the same places and
 * behave the same way whatever the file started as. Interaction follows the pattern the
 * brief asks for: a tap selects a whole logical paragraph and frames it, a compact menu
 * appears next to it in whichever direction has room, and "Редактировать текст" turns the
 * block into a text field in place on the page — never a separate editing screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedEditorScreen(
    controller: EditorController,
    metrics: DocMetrics,
    editing: Boolean,
    onPickImage: () -> Unit,
    onExportPdf: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val window = rememberWindowInfo()
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var laid by remember { mutableStateOf<LaidDoc?>(null) }
    var laying by remember { mutableStateOf(true) }
    val zoom = rememberZoomState()
    var tab by remember { mutableStateOf(EditorTab.FORMAT) }
    var findState by remember { mutableStateOf(FindState()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var tableDialog by remember { mutableStateOf(false) }

    // Layout runs off the main thread: a 200-page document must not freeze the UI, and a
    // visible progress line is better than a frozen one.
    LaunchedEffect(controller.revision) {
        val doc = controller.doc
        laying = true
        val result = withContext(Dispatchers.Default) {
            runCatching { DocLayout.layout(doc, metrics) }.getOrNull()
        }
        if (result != null) laid = result
        laying = false
    }

    val document = laid
    val selectedBox: BlockBox? = controller.selectedId?.let { document?.boxOf(it) }

    // Keep the block being typed into above the keyboard.
    LaunchedEffect(controller.editingId, document) {
        val id = controller.editingId ?: return@LaunchedEffect
        val box = document?.boxOf(id) ?: return@LaunchedEffect
        runCatching {
            listState.animateScrollToItem(box.pageIndex, 0)
        }
    }

    Column(modifier.fillMaxSize()) {
        if (laying) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (document == null) {
                Box(Modifier.fillMaxSize().background(Brand.canvas))
            } else {
                EditorCanvas(
                    laid = document,
                    metrics = metrics,
                    images = controller.doc.images,
                    selected = selectedBox,
                    selectionEnabled = editing,
                    zoom = zoom,
                    listState = listState,
                    onTapBlock = { box ->
                        if (box == null) {
                            controller.select(null)
                        } else if (controller.selectedId != box.blockId) {
                            controller.select(box.blockId)
                        }
                    },
                    contentPadding = PaddingValues(top = 12.dp, bottom = 120.dp),
                ) { pageIndex, scale ->
                    val box = selectedBox
                    if (editing && box != null && box.pageIndex == pageIndex) {
                        if (controller.editingId == box.blockId) {
                            InlineTextEditor(controller, box, scale)
                        } else {
                            BlockMenuOverlay(
                                box = box,
                                scale = scale,
                                onEdit = { controller.beginEditing() },
                                onCopy = {
                                    controller.copySelection()?.let {
                                        clipboard.setText(AnnotatedString(it))
                                    }
                                },
                                onCut = {
                                    controller.cutSelection()?.let {
                                        clipboard.setText(AnnotatedString(it))
                                    }
                                },
                                onFormat = { tab = EditorTab.FORMAT },
                                onBigger = { controller.changeSize(+1f) },
                                onSmaller = { controller.changeSize(-1f) },
                                onDelete = { confirmDelete = true },
                            )
                        }
                    }
                }
            }

            // While a block is open for typing there has to be an obvious way out of it.
            if (editing && controller.editingId != null) {
                Surface(
                    onClick = { controller.stopEditing() },
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = MaterialTheme.shapes.small,
                    shadowElevation = 4.dp,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            ConvertorIcons.Check,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.done), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Page counter, out of the way in the corner.
            if (document != null && document.pages.size > 1) {
                val page = (listState.firstVisibleItemIndex + 1)
                    .coerceIn(1, document.pages.size)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 52.dp),
                ) {
                    Text(
                        stringResource(R.string.editor_page_of, page, document.pages.size),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                // Dragging the rail beats flicking through a few hundred pages.
                PageScrubber(
                    pageCount = document.pages.size,
                    currentPage = listState.firstVisibleItemIndex,
                    onSeek = { target -> scope.launch { listState.scrollToItem(target) } },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }

        if (editing) {
            EditorBottomBar(
                controller = controller,
                tab = tab,
                onTab = { tab = it },
                onZoomIn = { zoom.zoomBy(1.4f) },
                onZoomOut = { zoom.zoomBy(1f / 1.4f) },
                onZoomReset = zoom::reset,
                findState = findState,
                onFind = { findState = it },
                onPickImage = onPickImage,
                onInsertTable = { tableDialog = true },
                onExportPdf = onExportPdf,
                pageCount = document?.pages?.size ?: 1,
                modifier = Modifier.navigationBarsPadding().imePadding(),
            )
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(ConvertorIcons.ChevronDown, stringResource(R.string.editor_zoom_out), { zoom.zoomBy(1f / 1.4f) })
                ToolButton(ConvertorIcons.Pages, stringResource(R.string.editor_fit_width), zoom::reset)
                ToolButton(ConvertorIcons.ChevronUp, stringResource(R.string.editor_zoom_in), { zoom.zoomBy(1.4f) })
            }
        }
    }

    if (confirmDelete) {
        com.renamekk.convertor.ui.common.DangerConfirmDialog(
            title = stringResource(R.string.editor_delete_block_title),
            message = stringResource(R.string.editor_delete_block_message),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { confirmDelete = false; controller.deleteSelection() },
            onDismiss = { confirmDelete = false },
        )
    }

    if (tableDialog) {
        TableSizeDialog(
            onCreate = { rows, cols -> tableDialog = false; controller.insertTable(rows, cols) },
            onDismiss = { tableDialog = false },
        )
    }
}

/**
 * The compact menu that appears beside a selected block.
 *
 * It measures itself and then picks a side: above the block when there is room, below it
 * otherwise, and it is nudged sideways so it can never hang off the edge of the page.
 * That is the "меню выбирает свободное место" requirement, and it is also what keeps the
 * menu from covering the very text the user is about to edit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockMenuOverlay(
    box: BlockBox,
    scale: Float,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onFormat: () -> Unit,
    onBigger: () -> Unit,
    onSmaller: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidthPx = with(density) { maxWidth.toPx() }
        val gap = with(density) { 8.dp.toPx() }
        val topPx = box.y * scale
        val bottomPx = (box.y + box.height) * scale

        val y = if (topPx - menuSize.height - gap >= 0f) {
            topPx - menuSize.height - gap
        } else {
            bottomPx + gap
        }
        val x = (box.x * scale).coerceIn(0f, (pageWidthPx - menuSize.width).coerceAtLeast(0f))

        Surface(
            modifier = Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .width(minOf(maxWidth, 400.dp))
                .onSizeChanged { menuSize = it },
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
            shadowElevation = 8.dp,
        ) {
            FlowRow(
                Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ToolButton(ConvertorIcons.Edit, stringResource(R.string.editor_edit_text), onEdit, width = 92.dp, maxLines = 3)
                ToolButton(ConvertorIcons.Copy, stringResource(R.string.copy), onCopy, width = 86.dp)
                ToolButton(ConvertorIcons.Cut, stringResource(R.string.cut), onCut, width = 86.dp)
                ToolButton(ConvertorIcons.Text, stringResource(R.string.format), onFormat, width = 86.dp)
                ToolButton(ConvertorIcons.FontSizeUp, stringResource(R.string.editor_size_up), onBigger, width = 92.dp, maxLines = 3)
                ToolButton(ConvertorIcons.FontSizeDown, stringResource(R.string.editor_size_down), onSmaller, width = 92.dp, maxLines = 3)
                ToolButton(
                    ConvertorIcons.Trash, stringResource(R.string.delete), onDelete,
                    width = 86.dp, tint = Brand.danger,
                )
            }
        }
    }
}

/**
 * The block turned into a text field, in place, at the same size and font as the page.
 *
 * The field is deliberately drawn over the block rather than in a dialog: the user keeps
 * seeing the surrounding document while typing, which is the whole point of editing "on
 * the page".
 */
@Composable
private fun InlineTextEditor(controller: EditorController, box: BlockBox, scale: Float) {
    val block = controller.doc.blockAt(box.blockId) as? EdBlock.Text ?: return
    val span = block.leadSpan
    val density = LocalDensity.current
    val family = rememberDocumentFontFamily(span.family)
    val focus = remember { FocusRequester() }

    var value by remember(box.blockId) {
        mutableStateOf(TextFieldValue(block.text, androidx.compose.ui.text.TextRange(block.text.length)))
    }

    LaunchedEffect(box.blockId) { runCatching { focus.requestFocus() } }

    val style = TextStyle(
        fontFamily = family,
        fontSize = with(density) { (span.sizePt * scale).toSp() },
        fontWeight = if (span.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (span.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = when {
            span.underline && span.strike -> TextDecoration.combine(
                listOf(TextDecoration.Underline, TextDecoration.LineThrough),
            )
            span.underline -> TextDecoration.Underline
            span.strike -> TextDecoration.LineThrough
            else -> null
        },
        color = Color(span.colorArgb),
        lineHeight = with(density) { (span.sizePt * scale * block.style.lineSpacing).toSp() },
        textAlign = when (block.style.align) {
            EdAlign.CENTER -> TextAlign.Center
            EdAlign.RIGHT -> TextAlign.Right
            EdAlign.JUSTIFY -> TextAlign.Justify
            EdAlign.LEFT -> TextAlign.Start
        },
    )

    val x = (box.x * scale).roundToInt()
    val y = (box.y * scale).roundToInt()
    val widthDp = with(density) { (box.width * scale).toDp() }

    Surface(
        modifier = Modifier
            .offset { IntOffset(x, y) }
            .width(widthDp.coerceAtLeast(48.dp)),
        color = Brand.paper,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Brand.selection),
        shape = MaterialTheme.shapes.extraSmall,
    ) {
        BasicTextField(
            value = value,
            onValueChange = {
                value = it
                controller.setSelectedText(it.text)
            },
            textStyle = style,
            cursorBrush = SolidColor(Brand.selection),
            modifier = Modifier
                .fillMaxWidth()
                .padding(2.dp)
                .focusRequester(focus),
        )
    }
}

@Composable
private fun TableSizeDialog(onCreate: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var rows by remember { mutableStateOf(3f) }
    var columns by remember { mutableStateOf(3f) }
    com.renamekk.convertor.ui.common.ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.editor_table_dialog),
        icon = ConvertorIcons.Table,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                com.renamekk.convertor.ui.common.LabeledSlider(
                    label = stringResource(R.string.editor_table_rows),
                    value = rows,
                    onValueChange = { rows = it },
                    valueRange = 1f..12f,
                    steps = 10,
                )
                com.renamekk.convertor.ui.common.LabeledSlider(
                    label = stringResource(R.string.editor_table_cols),
                    value = columns,
                    onValueChange = { columns = it },
                    valueRange = 1f..8f,
                    steps = 6,
                )
            }
        },
        actions = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
            androidx.compose.material3.Button(
                onClick = { onCreate(rows.roundToInt(), columns.roundToInt()) },
            ) { Text(stringResource(R.string.add)) }
        },
    )
}
