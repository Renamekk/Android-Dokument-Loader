package com.renamekk.convertor.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.renamekk.convertor.R
import com.renamekk.convertor.ui.common.PageScrubber
import com.renamekk.convertor.ui.common.rememberZoomState
import com.renamekk.convertor.ui.common.zoomLayer
import com.renamekk.convertor.ui.common.zoomable
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.pdf.PdfAnnotationReader
import com.renamekk.convertor.pdf.PdfMarkup
import com.renamekk.convertor.pdf.PdfPageOps
import com.renamekk.convertor.pdf.PdfRect
import com.renamekk.convertor.pdf.PdfTextEditor
import com.renamekk.convertor.pdf.PdfTextIndex
import com.renamekk.convertor.pdf.Rgb
import com.renamekk.convertor.ui.DocumentSession
import com.renamekk.convertor.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- model

enum class PdfSection { EDIT, ANNOTATE, VIEW, CONVERT, MORE }

enum class PdfTool {
    NONE,
    SELECT_TEXT, ADD_TEXT,
    PEN, HIGHLIGHTER, UNDERLINE, STRIKEOUT, NOTE, RECT, CIRCLE, LINE, ARROW, ERASER,
}

/** A selected run of page text with its display rectangles (PDF user space). */
private data class TextSelection(
    val page: Int,
    val start: Int,
    val end: Int,
    val text: String,
    val rects: List<PdfRect>,
)

/** New text waiting to be placed; the user drags it into position first. */
private data class PendingText(
    val page: Int,
    val text: String,
    val sizePt: Float,
    val bold: Boolean,
    val italic: Boolean,
    val color: Int,
    /** Position in PDF user space (baseline of the first line). */
    val x: Float,
    val y: Float,
)

private val ANNOTATION_COLORS = listOf(
    0xFFF3C623.toInt(), // amber
    0xFFC62828.toInt(), // red
    0xFF1565C0.toInt(), // blue
    0xFF2E7D32.toInt(), // green
    0xFF000000.toInt(), // black
)

/**
 * PDF viewing and editing, WPS-style: the document fills the screen, a mode strip
 * sits at the bottom, and the active mode opens a rounded tool panel above it that
 * never hides the whole page.
 */
@Composable
fun PdfEditorScreen(
    vm: MainViewModel,
    session: DocumentSession,
    revision: Int,
    editing: Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // Pinch gesture state; the separate `zoom` float below is the fit-width factor.
    val pinch = rememberZoomState()
    val workingFile = session.working

    val renderer = remember(workingFile, revision) {
        runCatching { PdfPageRenderer(workingFile) }.getOrNull()
    }
    DisposableEffect(renderer) { onDispose { renderer?.close() } }

    var section by remember { mutableStateOf<PdfSection?>(null) }
    var tool by remember { mutableStateOf(PdfTool.NONE) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var nightMode by remember { mutableStateOf(false) }
    var singlePageMode by remember { mutableStateOf(false) }
    var annotationColor by remember { mutableIntStateOf(ANNOTATION_COLORS[0]) }
    var annotationWidth by remember { mutableFloatStateOf(3f) }
    var selection by remember(revision) { mutableStateOf<TextSelection?>(null) }
    var pendingText by remember { mutableStateOf<PendingText?>(null) }
    var showAddTextDialog by remember { mutableStateOf(false) }
    var addTextAt by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showGoToPage by remember { mutableStateOf(false) }
    var showPagesManager by remember { mutableStateOf(false) }
    var noteAt by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }

    // Search state
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Pair<Int, IntRange>>>(emptyList()) }
    var searchCurrent by remember { mutableIntStateOf(0) }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = vm.readingPositions[session.id] ?: 0,
    )
    var containerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }

    val pageCount = renderer?.pageCount ?: 0
    val pagerState = rememberPagerState(
        initialPage = (vm.readingPositions[session.id] ?: 0).coerceAtMost((pageCount - 1).coerceAtLeast(0)),
    ) { pageCount }
    val currentPage = if (singlePageMode) {
        pagerState.currentPage
    } else {
        listState.firstVisibleItemIndex
    }.coerceIn(0, (pageCount - 1).coerceAtLeast(0))

    // Remember the reading position across close/reopen within this app run.
    LaunchedEffect(currentPage) { vm.readingPositions[session.id] = currentPage }

    // Recompute search hits when the query or the document changes.
    LaunchedEffect(searchQuery, revision) {
        if (searchQuery.isBlank()) {
            searchResults = emptyList()
            return@LaunchedEffect
        }
        val results = withContext(Dispatchers.Default) {
            runCatching {
                val doc = session.pdf ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until doc.numberOfPages) {
                        PdfTextIndex.build(doc.getPage(i)).findAll(searchQuery, ignoreCase = true)
                            .forEach { add(i to it) }
                    }
                }
            }.getOrDefault(emptyList())
        }
        searchResults = results
        searchCurrent = 0
        results.firstOrNull()?.let { (page, _) ->
            if (singlePageMode) pagerState.scrollToPage(page) else listState.scrollToItem(page)
        }
    }

    fun jumpToPage(page: Int) {
        scope.launch {
            if (singlePageMode) pagerState.animateScrollToPage(page)
            else listState.animateScrollToItem(page)
        }
    }

    // Selecting a text line near the tapped point runs off the UI thread.
    fun selectTextAt(pageIndex: Int, px: Float, py: Float) {
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                runCatching {
                    val doc = session.pdf ?: return@runCatching null
                    val index = PdfTextIndex.build(doc.getPage(pageIndex))
                    findLineAt(index, px, py)?.let { (start, end) ->
                        val refs = index.refsIn(start, end)
                        if (refs.isEmpty()) return@let null
                        TextSelection(
                            page = pageIndex,
                            start = start,
                            end = end,
                            text = index.text.substring(start, end),
                            rects = lineRects(refs),
                        )
                    }
                }.getOrNull()
            }
            selection = found
        }
    }

    Column(modifier.fillMaxSize()) {
        // ------------------------------------------------ document area
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (nightMode) Color(0xFF17191C) else MaterialTheme.colorScheme.surfaceVariant)
                .onSizeChanged { containerSize = it }
                .pointerInput(tool) {
                    if (tool == PdfTool.NONE) {
                        detectTransformGestures { _, _, gestureZoom, _ ->
                            zoom = (zoom * gestureZoom).coerceIn(0.5f, 5f)
                        }
                    }
                },
        ) {
            if (renderer == null || pageCount == 0) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val pageContent: @Composable (Int) -> Unit = { index ->
                    PdfPageView(
                        vm = vm,
                        session = session,
                        renderer = renderer,
                        index = index,
                        targetWidthPx = (containerSize.width * zoom).toInt(),
                        tool = tool,
                        nightMode = nightMode,
                        annotationColor = annotationColor,
                        annotationWidth = annotationWidth,
                        selection = selection?.takeIf { it.page == index },
                        pendingText = pendingText?.takeIf { it.page == index },
                        onMovePendingText = { x, y ->
                            pendingText = pendingText?.copy(x = x, y = y)
                        },
                        searchRects = if (searchQuery.isNotBlank()) searchQuery to revision else null,
                        onTap = { px, py ->
                            when (tool) {
                                PdfTool.SELECT_TEXT -> selectTextAt(index, px, py)
                                PdfTool.ADD_TEXT -> {
                                    addTextAt = Triple(index, px, py)
                                    showAddTextDialog = true
                                }
                                PdfTool.NOTE -> noteAt = Triple(index, px, py)
                                PdfTool.ERASER -> vm.edit { s ->
                                    val doc = s.pdf ?: return@edit
                                    val page = doc.getPage(index)
                                    val hit = PdfMarkup.annotationAt(page, px, py)
                                        ?: throw DocError.EditNotPossible("no annotation at this point")
                                    PdfMarkup.removeAnnotation(page, hit)
                                }
                                else -> Unit
                            }
                        },
                    )
                }

                // Pinch to magnify, drag to move — the same gesture as a photo gallery,
                // done on the GPU so a dense page does not re-render while you pinch.
                Box(
                    Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .zoomable(pinch) { overscroll ->
                            if (!singlePageMode) {
                                scope.launch { listState.scrollBy(-overscroll / pinch.scale) }
                            }
                        },
                ) {
                    if (singlePageMode) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize().zoomLayer(pinch),
                            userScrollEnabled = !pinch.isZoomed,
                        ) { index ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                pageContent(index)
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().zoomLayer(pinch),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            userScrollEnabled = !pinch.isZoomed,
                        ) {
                            items(pageCount) { index ->
                                pageContent(index)
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }

            if (pageCount > 0) {
                Card(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .clickable { showPagesManager = true },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        stringResource(R.string.status_page, currentPage + 1, pageCount),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                if (!singlePageMode) {
                    PageScrubber(
                        pageCount = pageCount,
                        currentPage = currentPage,
                        onSeek = { target -> scope.launch { listState.scrollToItem(target) } },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }
        }

        // ------------------------------------------------ selection bar
        selection?.let { sel ->
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        sel.text.trim().take(28) + if (sel.text.trim().length > 28) "…" else "",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { showEditDialog = true }) {
                        Text(stringResource(R.string.pdf_edit_block))
                    }
                    TextButton(onClick = { selection = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }

        // ------------------------------------------------ pending-text placement bar
        pendingText?.let { pending ->
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.pdf_place_text_hint),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        vm.edit { s ->
                            val doc = s.pdf ?: return@edit
                            PdfMarkup.addTextBox(
                                doc, doc.getPage(pending.page), pending.text,
                                pending.x, pending.y, vm.fonts,
                                sizePt = pending.sizePt,
                                bold = pending.bold,
                                italic = pending.italic,
                                color = Rgb.fromArgb(pending.color),
                            )
                        }
                        pendingText = null
                    }) { Text(stringResource(R.string.pdf_place_text)) }
                    TextButton(onClick = { pendingText = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }

        // ------------------------------------------------ tool panel
        section?.let { active ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                tonalElevation = 3.dp,
            ) {
                when (active) {
                    PdfSection.EDIT -> EditPanel(
                        vm = vm,
                        session = session,
                        revision = revision,
                        tool = tool,
                        onTool = { tool = if (tool == it) PdfTool.NONE else it },
                    )
                    PdfSection.ANNOTATE -> AnnotatePanel(
                        tool = tool,
                        onTool = { tool = if (tool == it) PdfTool.NONE else it },
                        color = annotationColor,
                        onColor = { annotationColor = it },
                        width = annotationWidth,
                        onWidth = { annotationWidth = it },
                        canUndo = session.canUndo,
                        canRedo = session.canRedo,
                        onUndo = vm::undo,
                        onRedo = vm::redo,
                    )
                    PdfSection.VIEW -> ViewPanel(
                        query = searchQuery,
                        onQuery = { searchQuery = it },
                        matches = searchResults.size,
                        current = searchCurrent,
                        onPrev = {
                            if (searchResults.isNotEmpty()) {
                                searchCurrent =
                                    (searchCurrent - 1 + searchResults.size) % searchResults.size
                                jumpToPage(searchResults[searchCurrent].first)
                            }
                        },
                        onNext = {
                            if (searchResults.isNotEmpty()) {
                                searchCurrent = (searchCurrent + 1) % searchResults.size
                                jumpToPage(searchResults[searchCurrent].first)
                            }
                        },
                        zoom = zoom,
                        onFitWidth = { zoom = 1f },
                        onFitPage = {
                            if (renderer != null && pageCount > 0 && containerSize.width > 0) {
                                val (pw, ph) = renderer.pageSize(currentPage)
                                val targetWidth = minOf(
                                    containerSize.width.toFloat(),
                                    containerSize.height.toFloat() * pw / ph,
                                )
                                zoom = (targetWidth / containerSize.width).coerceIn(0.5f, 5f)
                            }
                        },
                        nightMode = nightMode,
                        onNightMode = { nightMode = it },
                        singlePage = singlePageMode,
                        onSinglePage = { on ->
                            singlePageMode = on
                            scope.launch {
                                if (on) pagerState.scrollToPage(currentPage)
                                else listState.scrollToItem(currentPage)
                            }
                        },
                        onGoToPage = { showGoToPage = true },
                        onThumbnails = { showPagesManager = true },
                    )
                    PdfSection.CONVERT -> ConvertPanel(vm)
                    PdfSection.MORE -> MorePanel(vm, session)
                }
            }
        }

        // ------------------------------------------------ bottom mode strip
        //
        // Five Russian section names do not fit across a narrow phone once the system
        // font grows, so the strip scrolls sideways instead of squeezing them.
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(vertical = 2.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SectionTab(stringResource(R.string.section_edit), section == PdfSection.EDIT) {
                    section = if (section == PdfSection.EDIT) null else PdfSection.EDIT
                    tool = PdfTool.NONE
                }
                SectionTab(stringResource(R.string.section_annotate), section == PdfSection.ANNOTATE) {
                    section = if (section == PdfSection.ANNOTATE) null else PdfSection.ANNOTATE
                    tool = PdfTool.NONE
                }
                SectionTab(stringResource(R.string.section_view), section == PdfSection.VIEW) {
                    section = if (section == PdfSection.VIEW) null else PdfSection.VIEW
                    tool = PdfTool.NONE
                }
                SectionTab(stringResource(R.string.section_convert), section == PdfSection.CONVERT) {
                    section = if (section == PdfSection.CONVERT) null else PdfSection.CONVERT
                    tool = PdfTool.NONE
                }
                SectionTab(stringResource(R.string.section_more), section == PdfSection.MORE) {
                    section = if (section == PdfSection.MORE) null else PdfSection.MORE
                    tool = PdfTool.NONE
                }
            }
        }
    }

    // ------------------------------------------------ dialogs

    if (showEditDialog) {
        selection?.let { sel ->
            EditTextBlockDialog(
                initial = sel.text,
                onDismiss = { showEditDialog = false },
                onApply = { newText ->
                    showEditDialog = false
                    vm.edit { s ->
                        val doc = s.pdf ?: return@edit
                        val page = doc.getPage(sel.page)
                        val index = PdfTextIndex.build(page)
                        PdfTextEditor.replaceRange(doc, page, index, sel.start, sel.end, newText, vm.fonts)
                    }
                    selection = null
                },
                onOverlay = { newText ->
                    // Fallback for PDFs whose text objects cannot be rewritten safely:
                    // white out the original area and draw the corrected text on top.
                    showEditDialog = false
                    val rect = sel.rects.firstOrNull() ?: return@EditTextBlockDialog
                    vm.edit { s ->
                        val doc = s.pdf ?: return@edit
                        val page = doc.getPage(sel.page)
                        val union = PdfRect(
                            x = sel.rects.minOf { it.x } - 1f,
                            y = sel.rects.minOf { it.y } - 1f,
                            width = sel.rects.maxOf { it.right } - sel.rects.minOf { it.x } + 2f,
                            height = sel.rects.maxOf { it.top } - sel.rects.minOf { it.y } + 2f,
                        )
                        com.tom_roush.pdfbox.pdmodel.PDPageContentStream(
                            doc, page,
                            com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode.APPEND,
                            true, true,
                        ).use { cs ->
                            cs.setNonStrokingColor(1f, 1f, 1f)
                            cs.addRect(union.x, union.y, union.width, union.height)
                            cs.fill()
                        }
                        PdfMarkup.addTextBox(
                            doc, page, newText, rect.x, rect.y + rect.height * 0.2f, vm.fonts,
                            sizePt = rect.height.coerceIn(8f, 32f),
                        )
                    }
                    selection = null
                },
            )
        }
    }

    if (showAddTextDialog) {
        AddTextDialog(
            onDismiss = { showAddTextDialog = false },
            onConfirm = { text, sizePt, bold, italic, color ->
                showAddTextDialog = false
                addTextAt?.let { (page, x, y) ->
                    pendingText = PendingText(page, text, sizePt, bold, italic, color, x, y)
                }
                addTextAt = null
                tool = PdfTool.NONE
            },
        )
    }

    noteAt?.let { (page, x, y) ->
        NoteDialog(
            onDismiss = { noteAt = null },
            onConfirm = { text ->
                vm.edit { s ->
                    val doc = s.pdf ?: return@edit
                    PdfMarkup.note(doc.getPage(page), x, y, contents = text)
                }
                noteAt = null
            },
        )
    }

    if (showGoToPage) {
        GoToPageDialog(
            pageCount = pageCount,
            onDismiss = { showGoToPage = false },
            onGo = { page ->
                showGoToPage = false
                jumpToPage(page)
            },
        )
    }

    if (showPagesManager && renderer != null) {
        PagesManagerDialog(
            vm = vm,
            session = session,
            revision = revision,
            currentPage = currentPage,
            onDismiss = { showPagesManager = false },
            onJump = { page ->
                showPagesManager = false
                jumpToPage(page)
            },
        )
    }
}

// ---------------------------------------------------------------- page view

/**
 * One rendered page with every overlay: search highlights, the active text
 * selection, in-progress ink strokes, shape previews and pending new text.
 */
@Composable
private fun PdfPageView(
    vm: MainViewModel,
    session: DocumentSession,
    renderer: PdfPageRenderer,
    index: Int,
    targetWidthPx: Int,
    tool: PdfTool,
    nightMode: Boolean,
    annotationColor: Int,
    annotationWidth: Float,
    selection: TextSelection?,
    pendingText: PendingText?,
    onMovePendingText: (Float, Float) -> Unit,
    searchRects: Pair<String, Int>?,
    onTap: (Float, Float) -> Unit,
) {
    val width = targetWidthPx.coerceAtLeast(200)
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, index, width) {
        value = withContext(Dispatchers.Default) { renderer.render(index, width) }
    }

    // Freehand strokes being drawn right now (image-space points).
    val strokes = remember(index, tool) { mutableStateListOf<List<Pair<Float, Float>>>() }
    var active by remember(index, tool) { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    // Drag-rectangle in image space for markup/shape tools.
    var dragStart by remember(index, tool) { mutableStateOf<Offset?>(null) }
    var dragEnd by remember(index, tool) { mutableStateOf<Offset?>(null) }

    // The platform PdfRenderer never paints annotations, so the editor reads their
    // geometry and draws them itself on top of the page bitmap. Keyed by the renderer
    // instance, which is replaced after every edit.
    val annotations by produceState(
        initialValue = emptyList<PdfAnnotationReader.Shape>(), renderer, index,
    ) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                session.pdf?.getPage(index)?.let { PdfAnnotationReader.read(it) }
            }.getOrNull() ?: emptyList()
        }
    }

    // Search-match rectangles for this page, in PDF space.
    val matches by produceState(initialValue = emptyList<PdfRect>(), searchRects, index) {
        value = if (searchRects == null) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    val doc = session.pdf ?: return@runCatching emptyList()
                    val pageIndex = PdfTextIndex.build(doc.getPage(index))
                    pageIndex.findAll(searchRects.first, ignoreCase = true).flatMap { range ->
                        lineRects(pageIndex.refsIn(range.first, range.last + 1))
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    val scroll = rememberScrollState()

    Box(Modifier.fillMaxWidth().horizontalScroll(scroll), contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current == null) {
            Box(
                Modifier
                    .width(with(LocalDensity.current) { width.toDp() })
                    .aspectRatio(0.707f)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
            return@Box
        }

        val imgW = current.width
        val imgH = current.height
        val density = LocalDensity.current
        val box = remember(index, session.pdf) {
            runCatching { session.pdf?.getPage(index)?.mediaBox }.getOrNull()
        }

        fun toPdf(x: Float, y: Float): Pair<Float, Float> {
            val b = box ?: return 0f to 0f
            return b.lowerLeftX + x / imgW * b.width to b.upperRightY - y / imgH * b.height
        }

        fun pdfRectToImage(r: PdfRect): androidx.compose.ui.geometry.Rect? {
            val b = box ?: return null
            val left = (r.x - b.lowerLeftX) / b.width * imgW
            val top = (b.upperRightY - r.top) / b.height * imgH
            return androidx.compose.ui.geometry.Rect(
                left, top,
                left + r.width / b.width * imgW,
                top + r.height / b.height * imgH,
            )
        }

        Box {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = stringResource(R.string.cd_page_thumbnail, index + 1),
                modifier = Modifier
                    .width(with(density) { imgW.toDp() })
                    .height(with(density) { imgH.toDp() }),
                contentScale = ContentScale.FillBounds,
                colorFilter = if (nightMode) ColorFilter.colorMatrix(InvertMatrix) else null,
            )

            Canvas(
                Modifier
                    .width(with(density) { imgW.toDp() })
                    .height(with(density) { imgH.toDp() })
                    .pointerInput(tool, index, pendingText != null) {
                        when {
                            pendingText != null -> {
                                // Dragging repositions the not-yet-applied text.
                                detectDragGestures { change, _ ->
                                    val (px, py) = toPdf(
                                        change.position.x / size.width * imgW,
                                        change.position.y / size.height * imgH,
                                    )
                                    onMovePendingText(px, py)
                                }
                            }
                            tool == PdfTool.PEN -> {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        active = listOf(
                                            offset.x / size.width * imgW to offset.y / size.height * imgH,
                                        )
                                    },
                                    onDrag = { change, _ ->
                                        active = active + (
                                            change.position.x / size.width * imgW to
                                                change.position.y / size.height * imgH
                                            )
                                    },
                                    onDragEnd = {
                                        if (active.size > 1) strokes.add(active)
                                        active = emptyList()
                                    },
                                )
                            }
                            tool in setOf(
                                PdfTool.HIGHLIGHTER, PdfTool.UNDERLINE, PdfTool.STRIKEOUT,
                                PdfTool.RECT, PdfTool.CIRCLE, PdfTool.LINE, PdfTool.ARROW,
                            ) -> {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        dragStart = offset
                                        dragEnd = offset
                                    },
                                    onDrag = { change, _ -> dragEnd = change.position },
                                    onDragEnd = {
                                        val start = dragStart
                                        val end = dragEnd
                                        dragStart = null
                                        dragEnd = null
                                        if (start != null && end != null &&
                                            (start - end).getDistance() > 12f
                                        ) {
                                            applyDragTool(
                                                vm, session, index, tool,
                                                startImg = Offset(
                                                    start.x / size.width * imgW,
                                                    start.y / size.height * imgH,
                                                ),
                                                endImg = Offset(
                                                    end.x / size.width * imgW,
                                                    end.y / size.height * imgH,
                                                ),
                                                imgW = imgW, imgH = imgH,
                                                color = annotationColor,
                                                lineWidth = annotationWidth,
                                            )
                                        }
                                    },
                                )
                            }
                            tool != PdfTool.NONE -> {
                                detectTapGestures { offset ->
                                    val (px, py) = toPdf(
                                        offset.x / size.width * imgW,
                                        offset.y / size.height * imgH,
                                    )
                                    onTap(px, py)
                                }
                            }
                        }
                    },
            ) {
                val sx = size.width / imgW
                val sy = size.height / imgH

                // ---- saved annotations (PdfRenderer leaves them invisible) ----
                val b = box
                if (b != null) {
                    fun ix(x: Float) = (x - b.lowerLeftX) / b.width * imgW * sx
                    fun iy(y: Float) = (b.upperRightY - y) / b.height * imgH * sy
                    fun iw(w: Float) = (w / b.width * imgW * sx).coerceAtLeast(1f)

                    annotations.forEach { shape ->
                        when (shape) {
                            is PdfAnnotationReader.Ink -> shape.strokes.forEach { stroke ->
                                for (i in 1 until stroke.size) {
                                    drawLine(
                                        color = Color(shape.color),
                                        start = Offset(ix(stroke[i - 1].first), iy(stroke[i - 1].second)),
                                        end = Offset(ix(stroke[i].first), iy(stroke[i].second)),
                                        strokeWidth = iw(shape.width),
                                        cap = StrokeCap.Round,
                                    )
                                }
                            }
                            is PdfAnnotationReader.Line -> {
                                val start = Offset(ix(shape.x1), iy(shape.y1))
                                val end = Offset(ix(shape.x2), iy(shape.y2))
                                drawLine(
                                    color = Color(shape.color),
                                    start = start, end = end,
                                    strokeWidth = iw(shape.width),
                                    cap = StrokeCap.Round,
                                )
                                if (shape.arrow) {
                                    val angle = kotlin.math.atan2(
                                        (end.y - start.y).toDouble(), (end.x - start.x).toDouble(),
                                    )
                                    val head = iw(shape.width) * 5f
                                    val spread = Math.PI / 7
                                    listOf(angle - spread, angle + spread).forEach { a ->
                                        drawLine(
                                            color = Color(shape.color),
                                            start = end,
                                            end = Offset(
                                                (end.x - head * kotlin.math.cos(a)).toFloat(),
                                                (end.y - head * kotlin.math.sin(a)).toFloat(),
                                            ),
                                            strokeWidth = iw(shape.width),
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                }
                            }
                            is PdfAnnotationReader.Box -> {
                                val topLeft = Offset(ix(shape.rect.x), iy(shape.rect.top))
                                val boxSize = androidx.compose.ui.geometry.Size(
                                    shape.rect.width / b.width * imgW * sx,
                                    shape.rect.height / b.height * imgH * sy,
                                )
                                if (shape.circle) {
                                    drawOval(
                                        color = Color(shape.color),
                                        topLeft = topLeft, size = boxSize,
                                        style = Stroke(width = iw(shape.width)),
                                    )
                                } else {
                                    drawRect(
                                        color = Color(shape.color),
                                        topLeft = topLeft, size = boxSize,
                                        style = Stroke(width = iw(shape.width)),
                                    )
                                }
                            }
                            is PdfAnnotationReader.Markup -> shape.quads.forEach { quad ->
                                val left = ix(quad.x)
                                val right = ix(quad.right)
                                when (shape.kind) {
                                    PdfAnnotationReader.MarkupKind.HIGHLIGHT -> drawRect(
                                        color = Color(shape.color).copy(alpha = 0.35f),
                                        topLeft = Offset(left, iy(quad.top)),
                                        size = androidx.compose.ui.geometry.Size(
                                            right - left,
                                            quad.height / b.height * imgH * sy,
                                        ),
                                    )
                                    PdfAnnotationReader.MarkupKind.UNDERLINE -> drawLine(
                                        color = Color(shape.color),
                                        start = Offset(left, iy(quad.y)),
                                        end = Offset(right, iy(quad.y)),
                                        strokeWidth = iw(1.2f),
                                    )
                                    PdfAnnotationReader.MarkupKind.STRIKEOUT -> drawLine(
                                        color = Color(shape.color),
                                        start = Offset(left, iy(quad.y + quad.height / 2)),
                                        end = Offset(right, iy(quad.y + quad.height / 2)),
                                        strokeWidth = iw(1.2f),
                                    )
                                }
                            }
                            is PdfAnnotationReader.Note -> {
                                val cx = ix(shape.x) + 8.dp.toPx()
                                val cy = iy(shape.y) - 8.dp.toPx()
                                drawCircle(Color(shape.color), radius = 9.dp.toPx(), center = Offset(cx, cy))
                                drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(cx, cy))
                            }
                        }
                    }
                }

                // Search highlights
                matches.forEach { r ->
                    pdfRectToImage(r)?.let { rect ->
                        drawRect(
                            color = Color(0x66FFC107),
                            topLeft = Offset(rect.left * sx, rect.top * sy),
                            size = androidx.compose.ui.geometry.Size(
                                rect.width * sx, rect.height * sy,
                            ),
                        )
                    }
                }

                // Active text selection with visible bounds
                selection?.rects?.forEach { r ->
                    pdfRectToImage(r)?.let { rect ->
                        drawRect(
                            color = Color(0x331565C0),
                            topLeft = Offset(rect.left * sx, rect.top * sy),
                            size = androidx.compose.ui.geometry.Size(rect.width * sx, rect.height * sy),
                        )
                        drawRect(
                            color = Color(0xFF1565C0),
                            topLeft = Offset(rect.left * sx, rect.top * sy),
                            size = androidx.compose.ui.geometry.Size(rect.width * sx, rect.height * sy),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }

                // In-progress ink
                val allStrokes = strokes + listOf(active)
                allStrokes.forEach { stroke ->
                    for (i in 1 until stroke.size) {
                        drawLine(
                            color = Color(annotationColor),
                            start = Offset(stroke[i - 1].first * sx, stroke[i - 1].second * sy),
                            end = Offset(stroke[i].first * sx, stroke[i].second * sy),
                            strokeWidth = (annotationWidth * 2).dp.toPx() / 2,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // Drag preview for shapes and text markup
                val start = dragStart
                val end = dragEnd
                if (start != null && end != null) {
                    when (tool) {
                        PdfTool.LINE, PdfTool.ARROW -> drawLine(
                            color = Color(annotationColor),
                            start = start, end = end,
                            strokeWidth = annotationWidth.dp.toPx() / 2,
                        )
                        else -> drawRect(
                            color = Color(annotationColor).copy(alpha = 0.25f),
                            topLeft = Offset(minOf(start.x, end.x), minOf(start.y, end.y)),
                            size = androidx.compose.ui.geometry.Size(
                                kotlin.math.abs(end.x - start.x),
                                kotlin.math.abs(end.y - start.y),
                            ),
                        )
                    }
                }

                // Pending text marker
                pendingText?.let { pending ->
                    val b = box
                    if (b != null) {
                        val x = (pending.x - b.lowerLeftX) / b.width * imgW * sx
                        val y = (b.upperRightY - pending.y) / b.height * imgH * sy
                        drawCircle(Color(0xFF1565C0), radius = 6.dp.toPx(), center = Offset(x, y))
                    }
                }
            }

            // Pen confirm/cancel overlay
            if (tool == PdfTool.PEN && strokes.isNotEmpty()) {
                Row(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    TextButton(onClick = { strokes.clear() }) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(onClick = {
                        val converted = strokes.map { stroke ->
                            stroke.map { (x, y) -> toPdf(x, y) }
                        }
                        vm.edit { s ->
                            val doc = s.pdf ?: return@edit
                            PdfMarkup.ink(
                                doc, doc.getPage(index), converted,
                                color = Rgb.fromArgb(annotationColor),
                                lineWidth = annotationWidth,
                            )
                        }
                        strokes.clear()
                    }) { Text(stringResource(R.string.done)) }
                }
            }

            // Pending text preview label
            pendingText?.let { pending ->
                val b = box
                if (b != null) {
                    val xDp = with(density) { ((pending.x - b.lowerLeftX) / b.width * imgW).toDp() }
                    val yDp = with(density) { ((b.upperRightY - pending.y) / b.height * imgH).toDp() }
                    Text(
                        pending.text,
                        color = Color(pending.color),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(start = xDp, top = (yDp - 18.dp).coerceAtLeast(0.dp))
                            .background(Color(0x22FFC107)),
                    )
                }
            }
        }
    }
}

/** Applies a completed drag for markup/shape tools. */
private fun applyDragTool(
    vm: MainViewModel,
    session: DocumentSession,
    pageIndex: Int,
    tool: PdfTool,
    startImg: Offset,
    endImg: Offset,
    imgW: Int,
    imgH: Int,
    color: Int,
    lineWidth: Float,
) {
    vm.edit { s ->
        val doc = s.pdf ?: return@edit
        val page = doc.getPage(pageIndex)
        val box = page.mediaBox
        fun toPdf(o: Offset): Pair<Float, Float> =
            box.lowerLeftX + o.x / imgW * box.width to box.upperRightY - o.y / imgH * box.height

        val (x1, y1) = toPdf(startImg)
        val (x2, y2) = toPdf(endImg)
        val rgb = Rgb.fromArgb(color)
        val rect = PdfRect(
            x = minOf(x1, x2),
            y = minOf(y1, y2),
            width = kotlin.math.abs(x2 - x1),
            height = kotlin.math.abs(y2 - y1),
        )

        when (tool) {
            PdfTool.HIGHLIGHTER, PdfTool.UNDERLINE, PdfTool.STRIKEOUT -> {
                val index = PdfTextIndex.build(page)
                val refs = index.chars.filter { ref ->
                    val cx = (ref.x0 + ref.x1) / 2
                    val cy = ref.baseline + ref.height / 2
                    cx >= rect.x && cx <= rect.right && cy >= rect.y && cy <= rect.top
                }
                val rects = if (refs.isEmpty()) listOf(rect) else lineRects(refs)
                when (tool) {
                    PdfTool.HIGHLIGHTER -> PdfMarkup.highlight(doc, page, rects, rgb)
                    PdfTool.UNDERLINE -> PdfMarkup.underline(doc, page, rects, rgb)
                    else -> PdfMarkup.strikeout(doc, page, rects, rgb)
                }
            }
            PdfTool.RECT -> PdfMarkup.shape(doc, page, rect, circle = false, color = rgb, lineWidth = lineWidth)
            PdfTool.CIRCLE -> PdfMarkup.shape(doc, page, rect, circle = true, color = rgb, lineWidth = lineWidth)
            PdfTool.LINE -> PdfMarkup.line(doc, page, x1, y1, x2, y2, rgb, lineWidth, arrow = false)
            PdfTool.ARROW -> PdfMarkup.line(doc, page, x1, y1, x2, y2, rgb, lineWidth, arrow = true)
            else -> Unit
        }
    }
}

// ---------------------------------------------------------------- text geometry

/**
 * Finds the text line closest to a tapped point: the nearest glyph anchors the line,
 * then the range grows in both directions while glyphs share that baseline.
 */
private fun findLineAt(index: PdfTextIndex, px: Float, py: Float): Pair<Int, Int>? {
    if (index.text.isEmpty()) return null
    var bestIndex = -1
    var bestDist = Float.MAX_VALUE
    for (i in index.text.indices) {
        val ref = index.charRefAt(i) ?: continue
        val cx = (ref.x0 + ref.x1) / 2
        val cy = ref.baseline + ref.height / 2
        val dx = cx - px
        val dy = cy - py
        val d = dx * dx + dy * dy
        if (d < bestDist) {
            bestDist = d
            bestIndex = i
        }
    }
    if (bestIndex < 0) return null
    val anchor = index.charRefAt(bestIndex) ?: return null
    // Reject taps that are nowhere near text (more than ~3 line heights away).
    val threshold = (anchor.height * 3).coerceAtLeast(24f)
    if (bestDist > threshold * threshold) return null

    fun sameLine(i: Int): Boolean {
        val ref = index.charRefAt(i) ?: return true // synthetic separators stay inside the line
        if (index.text[i] == '\n') return false
        return kotlin.math.abs(ref.baseline - anchor.baseline) < anchor.height * 0.6f
    }

    var start = bestIndex
    while (start > 0 && index.text[start - 1] != '\n' && sameLine(start - 1)) start--
    var end = bestIndex + 1
    while (end < index.text.length && index.text[end] != '\n' && sameLine(end)) end++
    if (end <= start) return null
    return start to end
}

/** Groups character boxes into per-line rectangles for display and markup. */
private fun lineRects(refs: List<com.renamekk.convertor.pdf.PdfCharRef>): List<PdfRect> {
    if (refs.isEmpty()) return emptyList()
    val lines = LinkedHashMap<Int, MutableList<com.renamekk.convertor.pdf.PdfCharRef>>()
    refs.forEach { ref ->
        val key = (ref.baseline / (ref.height * 0.6f).coerceAtLeast(1f)).toInt()
        lines.getOrPut(key) { mutableListOf() }.add(ref)
    }
    return lines.values.map { line ->
        PdfRect(
            x = line.minOf { minOf(it.x0, it.x1) },
            y = line.minOf { it.baseline } - 2f,
            width = line.maxOf { maxOf(it.x0, it.x1) } - line.minOf { minOf(it.x0, it.x1) },
            height = line.maxOf { it.height }.coerceAtLeast(8f) + 2f,
        )
    }
}

private val InvertMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

// ---------------------------------------------------------------- panels

@Composable
private fun SectionTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (selected) {
            Box(
                Modifier
                    .padding(top = 3.dp)
                    .size(width = 28.dp, height = 3.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
private fun ToolChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun ToolChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun EditPanel(
    vm: MainViewModel,
    session: DocumentSession,
    revision: Int,
    tool: PdfTool,
    onTool: (PdfTool) -> Unit,
) {
    var showReplace by remember { mutableStateOf(false) }
    Column {
        ToolChipRow {
            ToolChip(stringResource(R.string.pdf_tool_select_text), tool == PdfTool.SELECT_TEXT) {
                onTool(PdfTool.SELECT_TEXT)
            }
            ToolChip(stringResource(R.string.pdf_tool_add_text), tool == PdfTool.ADD_TEXT) {
                onTool(PdfTool.ADD_TEXT)
            }
            ToolChip(stringResource(R.string.pdf_tool_replace), showReplace) {
                showReplace = !showReplace
            }
            IconButton(onClick = vm::undo, enabled = session.canUndo) {
                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.undo))
            }
            IconButton(onClick = vm::redo, enabled = session.canRedo) {
                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.redo))
            }
        }
        Text(
            stringResource(
                when (tool) {
                    PdfTool.SELECT_TEXT -> R.string.pdf_hint_select_text
                    PdfTool.ADD_TEXT -> R.string.pdf_hint_add_text
                    else -> R.string.pdf_hint_edit_default
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        if (showReplace) {
            ReplacePanel(vm, session, revision)
        }
    }
}

@Composable
private fun ReplacePanel(vm: MainViewModel, session: DocumentSession, revision: Int) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var matches by remember { mutableIntStateOf(-1) }

    LaunchedEffect(query, revision) {
        matches = if (query.isBlank()) {
            -1
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    val doc = session.pdf ?: return@runCatching 0
                    (0 until doc.numberOfPages).sumOf { i ->
                        PdfTextIndex.build(doc.getPage(i)).findAll(query).size
                    }
                }.getOrDefault(0)
            }
        }
    }

    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.search)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                supportingText = if (matches >= 0) {
                    { Text(stringResource(R.string.pdf_matches, matches)) }
                } else {
                    null
                },
            )
            OutlinedTextField(
                value = replacement,
                onValueChange = { replacement = it },
                label = { Text(stringResource(R.string.replace)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row {
            TextButton(
                enabled = query.isNotBlank() && matches > 0,
                onClick = {
                    vm.edit { s ->
                        val doc = s.pdf ?: return@edit
                        var applied = 0
                        for (i in 0 until doc.numberOfPages) {
                            applied += PdfTextEditor
                                .replaceOnPage(doc, doc.getPage(i), query, replacement, vm.fonts)
                                .replacements
                        }
                        if (applied == 0) {
                            throw DocError.EditNotPossible("no editable occurrence was found")
                        }
                    }
                },
            ) { Text(stringResource(R.string.replace_all)) }
        }
    }
}

@Composable
private fun AnnotatePanel(
    tool: PdfTool,
    onTool: (PdfTool) -> Unit,
    color: Int,
    onColor: (Int) -> Unit,
    width: Float,
    onWidth: (Float) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    Column {
        ToolChipRow {
            ToolChip(stringResource(R.string.tool_pen), tool == PdfTool.PEN) { onTool(PdfTool.PEN) }
            ToolChip(stringResource(R.string.tool_highlight), tool == PdfTool.HIGHLIGHTER) {
                onTool(PdfTool.HIGHLIGHTER)
            }
            ToolChip(stringResource(R.string.tool_note), tool == PdfTool.NOTE) { onTool(PdfTool.NOTE) }
            ToolChip(stringResource(R.string.tool_underline), tool == PdfTool.UNDERLINE) {
                onTool(PdfTool.UNDERLINE)
            }
            ToolChip(stringResource(R.string.tool_strikeout), tool == PdfTool.STRIKEOUT) {
                onTool(PdfTool.STRIKEOUT)
            }
            ToolChip(stringResource(R.string.tool_eraser), tool == PdfTool.ERASER) { onTool(PdfTool.ERASER) }
            ToolChip(stringResource(R.string.tool_rect), tool == PdfTool.RECT) { onTool(PdfTool.RECT) }
            ToolChip(stringResource(R.string.tool_circle), tool == PdfTool.CIRCLE) { onTool(PdfTool.CIRCLE) }
            ToolChip(stringResource(R.string.tool_line), tool == PdfTool.LINE) { onTool(PdfTool.LINE) }
            ToolChip(stringResource(R.string.tool_arrow), tool == PdfTool.ARROW) { onTool(PdfTool.ARROW) }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ANNOTATION_COLORS.forEach { option ->
                Box(
                    Modifier
                        .size(if (option == color) 30.dp else 24.dp)
                        .background(Color(option), RoundedCornerShape(50))
                        .clickable { onColor(option) },
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.tool_width), style = MaterialTheme.typography.labelSmall)
            Slider(
                value = width,
                onValueChange = onWidth,
                valueRange = 1f..10f,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onUndo, enabled = canUndo) {
                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.undo))
            }
            IconButton(onClick = onRedo, enabled = canRedo) {
                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.redo))
            }
        }
        val hint = when (tool) {
            PdfTool.PEN -> R.string.pdf_hint_pen
            PdfTool.HIGHLIGHTER, PdfTool.UNDERLINE, PdfTool.STRIKEOUT -> R.string.pdf_hint_markup
            PdfTool.NOTE -> R.string.pdf_hint_note
            PdfTool.RECT, PdfTool.CIRCLE, PdfTool.LINE, PdfTool.ARROW -> R.string.pdf_hint_shape
            PdfTool.ERASER -> R.string.pdf_hint_eraser
            else -> R.string.pdf_hint_annotate_default
        }
        Text(
            stringResource(hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun ViewPanel(
    query: String,
    onQuery: (String) -> Unit,
    matches: Int,
    current: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    zoom: Float,
    onFitWidth: () -> Unit,
    onFitPage: () -> Unit,
    nightMode: Boolean,
    onNightMode: (Boolean) -> Unit,
    singlePage: Boolean,
    onSinglePage: (Boolean) -> Unit,
    onGoToPage: () -> Unit,
    onThumbnails: () -> Unit,
) {
    Column(Modifier.padding(bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                label = { Text(stringResource(R.string.search)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (query.isNotBlank()) {
                Text(
                    if (matches == 0) "0/0" else "${current + 1}/$matches",
                    style = MaterialTheme.typography.labelMedium,
                )
                TextButton(onClick = onPrev, enabled = matches > 0) { Text("↑") }
                TextButton(onClick = onNext, enabled = matches > 0) { Text("↓") }
            }
        }
        ToolChipRow {
            ToolChip(stringResource(R.string.view_fit_width), zoom == 1f) { onFitWidth() }
            ToolChip(stringResource(R.string.view_fit_page), zoom < 1f) { onFitPage() }
            ToolChip(stringResource(R.string.view_night), nightMode) { onNightMode(!nightMode) }
            ToolChip(stringResource(R.string.view_single_page), singlePage) { onSinglePage(!singlePage) }
            ToolChip(stringResource(R.string.pdf_go_to_page), false) { onGoToPage() }
            ToolChip(stringResource(R.string.pdf_thumbnails), false) { onThumbnails() }
        }
    }
}

@Composable
private fun ConvertPanel(vm: MainViewModel) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.pdf_convert_explain),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::convertCurrentDocument) {
                Text(stringResource(R.string.pdf_convert_open))
            }
        }
    }
}

@Composable
private fun MorePanel(vm: MainViewModel, session: DocumentSession) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.pdf_more_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(
                R.string.pdf_doc_info,
                session.displayName,
                session.pdf?.numberOfPages ?: 0,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------------------------------------------------------------- dialogs

@Composable
private fun EditTextBlockDialog(
    initial: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
    onOverlay: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_edit_block)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                )
                Text(
                    stringResource(R.string.pdf_edit_block_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(text) }) { Text(stringResource(R.string.pdf_apply_replace)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onOverlay(text) }) {
                    Text(stringResource(R.string.pdf_apply_overlay))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun AddTextDialog(
    onDismiss: () -> Unit,
    onConfirm: (text: String, sizePt: Float, bold: Boolean, italic: Boolean, color: Int) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var size by remember { mutableFloatStateOf(14f) }
    var bold by remember { mutableStateOf(false) }
    var italic by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(0xFF000000.toInt()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_tool_add_text)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.tool_text)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.docx_font_size), style = MaterialTheme.typography.labelSmall)
                    Slider(value = size, onValueChange = { size = it }, valueRange = 8f..48f, modifier = Modifier.weight(1f))
                    Text("${size.toInt()}", style = MaterialTheme.typography.labelMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = bold, onClick = { bold = !bold }, label = { Text("Ж") })
                    FilterChip(selected = italic, onClick = { italic = !italic }, label = { Text("К") })
                    (listOf(0xFF000000.toInt()) + ANNOTATION_COLORS.take(4)).distinct().forEach { option ->
                        Box(
                            Modifier
                                .size(if (option == color) 30.dp else 24.dp)
                                .background(Color(option), RoundedCornerShape(50))
                                .clickable { color = option },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text, size, bold, italic, color) },
            ) { Text(stringResource(R.string.continue_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun NoteDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tool_note)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.done)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun GoToPageDialog(pageCount: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_go_to_page)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.pdf_page_number_of, pageCount)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                enabled = value.toIntOrNull()?.let { it in 1..pageCount } == true,
                onClick = { onGo(value.toInt() - 1) },
            ) { Text(stringResource(R.string.pdf_go)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

// ---------------------------------------------------------------- pages manager

/**
 * Full-screen page management: a two-column grid of thumbnails with long-press
 * drag reorder; rotate/duplicate/delete/insert act on the visually selected page.
 * The reorder is applied to the document only when the user confirms it.
 */
@Composable
private fun PagesManagerDialog(
    vm: MainViewModel,
    session: DocumentSession,
    revision: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit,
) {
    val pageCount = session.pdf?.numberOfPages ?: 0
    // Local visual order: order[i] = original page index shown in cell i.
    val order = remember(revision) { mutableStateListOf(*Array(pageCount) { it }) }
    var selected by remember(revision) { mutableIntStateOf(currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))) }
    var confirmDelete by remember { mutableStateOf(false) }
    var draggingCell by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val gridState = rememberLazyGridState()

    val renderer = remember(session.working, revision) {
        runCatching { PdfPageRenderer(session.working) }.getOrNull()
    }
    DisposableEffect(renderer) { onDispose { renderer?.close() } }

    val orderChanged = order.withIndex().any { (i, v) -> i != v }

    /** Runs [block] after materialising the pending visual order into the document. */
    fun editWithOrder(block: (com.tom_roush.pdfbox.pdmodel.PDDocument, visualIndex: Int) -> Unit) {
        val currentOrder = order.toList()
        val visual = selected
        vm.edit { s ->
            val doc = s.pdf ?: return@edit
            if (currentOrder.withIndex().any { (i, v) -> i != v }) {
                val pages = (0 until doc.numberOfPages).map { doc.getPage(it) }
                pages.forEach { doc.pages.remove(it) }
                currentOrder.forEach { doc.addPage(pages[it]) }
            }
            block(doc, visual)
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val resolver = vm.getApplication<android.app.Application>().contentResolver
            val bytes = runCatching {
                resolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes != null) {
                editWithOrder { doc, visual ->
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val aspect = if (opts.outWidth > 0 && opts.outHeight > 0) {
                        opts.outHeight.toFloat() / opts.outWidth
                    } else {
                        1.414f
                    }
                    val pageWidth = com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4.width
                    val page = com.tom_roush.pdfbox.pdmodel.PDPage(
                        com.tom_roush.pdfbox.pdmodel.common.PDRectangle(pageWidth, pageWidth * aspect),
                    )
                    if (visual + 1 >= doc.numberOfPages) {
                        doc.addPage(page)
                    } else {
                        doc.pages.insertAfter(page, doc.getPage(visual))
                    }
                    PdfMarkup.addImage(
                        doc, page, bytes,
                        PdfRect(0f, 0f, pageWidth, pageWidth * aspect),
                    )
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                    Text(
                        stringResource(R.string.pdf_pages),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (orderChanged) {
                        TextButton(onClick = {
                            // Undo the pending reorder without touching the document.
                            for (i in order.indices) order[i] = i
                        }) { Text(stringResource(R.string.pdf_order_reset)) }
                        Button(onClick = {
                            editWithOrder { _, _ -> }
                        }) { Text(stringResource(R.string.pdf_order_apply)) }
                    }
                }
                Text(
                    stringResource(R.string.pdf_pages_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier.weight(1f).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    itemsIndexed(order, key = { _, original -> original }) { cell, original ->
                        val thumb by produceState<android.graphics.Bitmap?>(null, original, revision) {
                            value = withContext(Dispatchers.Default) { renderer?.render(original, 420) }
                        }
                        val isDragging = draggingCell == cell
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .then(
                                    if (isDragging) {
                                        Modifier.androidGraphicsLayer(dragOffset)
                                    } else {
                                        Modifier
                                    },
                                )
                                .background(
                                    when {
                                        cell == selected -> MaterialTheme.colorScheme.primaryContainer
                                        else -> Color.Transparent
                                    },
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(6.dp)
                                .pointerInput(cell, order.size) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggingCell = cell
                                            dragOffset = Offset.Zero
                                            selected = cell
                                        },
                                        onDrag = { change, amount ->
                                            dragOffset += amount
                                            // Swap with the neighbour once the drag crosses a cell.
                                            val info = gridState.layoutInfo
                                            val itemInfo = info.visibleItemsInfo.firstOrNull { it.index == cell }
                                            if (itemInfo != null) {
                                                val center = Offset(
                                                    itemInfo.offset.x + dragOffset.x + itemInfo.size.width / 2f,
                                                    itemInfo.offset.y + dragOffset.y + itemInfo.size.height / 2f,
                                                )
                                                val target = info.visibleItemsInfo.firstOrNull { other ->
                                                    other.index != cell &&
                                                        center.x >= other.offset.x &&
                                                        center.x <= other.offset.x + other.size.width &&
                                                        center.y >= other.offset.y &&
                                                        center.y <= other.offset.y + other.size.height
                                                }
                                                if (target != null) {
                                                    val from = draggingCell ?: cell
                                                    val to = target.index
                                                    if (from != to) {
                                                        val moved = order.removeAt(from)
                                                        order.add(to, moved)
                                                        draggingCell = to
                                                        selected = to
                                                        dragOffset = Offset.Zero
                                                    }
                                                }
                                            }
                                        },
                                        onDragEnd = { draggingCell = null; dragOffset = Offset.Zero },
                                        onDragCancel = { draggingCell = null; dragOffset = Offset.Zero },
                                    )
                                }
                                .clickable {
                                    if (selected == cell) onJump(cell) else selected = cell
                                },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.707f)
                                    .background(Color.White, RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                thumb?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = stringResource(R.string.cd_page_thumbnail, cell + 1),
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit,
                                    )
                                } ?: CircularProgressIndicator(Modifier.size(24.dp))
                            }
                            Text("${cell + 1}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = {
                        editWithOrder { doc, visual -> PdfPageOps.rotatePage(doc, visual, 90) }
                    }) { Text(stringResource(R.string.page_rotate)) }
                    OutlinedButton(onClick = {
                        editWithOrder { doc, visual -> PdfPageOps.duplicatePage(doc, visual) }
                    }) { Text(stringResource(R.string.page_duplicate)) }
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        enabled = pageCount > 1,
                    ) { Text(stringResource(R.string.page_delete)) }
                    OutlinedButton(onClick = {
                        editWithOrder { doc, visual -> PdfPageOps.addBlankPage(doc, visual + 1) }
                    }) { Text(stringResource(R.string.page_add)) }
                    OutlinedButton(onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    }) { Text(stringResource(R.string.pdf_page_from_image)) }
                }
            }
        }
    }

    if (confirmDelete) {
        com.renamekk.convertor.ui.common.ConfirmDialog(
            title = stringResource(R.string.page_delete),
            message = stringResource(R.string.confirm_delete_page, selected + 1),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                confirmDelete = false
                editWithOrder { doc, visual -> PdfPageOps.deletePage(doc, visual) }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Visual offset for the cell being dragged. */
private fun Modifier.androidGraphicsLayer(offset: Offset): Modifier =
    this.then(
        Modifier.graphicsLayer {
            translationX = offset.x
            translationY = offset.y
            shadowElevation = 12f
        },
    )
