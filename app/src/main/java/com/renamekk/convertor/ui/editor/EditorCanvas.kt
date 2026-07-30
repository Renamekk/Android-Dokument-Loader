package com.renamekk.convertor.ui.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.editor.BlockBox
import com.renamekk.convertor.editor.DocMetrics
import com.renamekk.convertor.editor.LaidDoc
import com.renamekk.convertor.editor.LaidPage
import com.renamekk.convertor.ui.common.zoomLayer
import com.renamekk.convertor.ui.common.zoomable
import com.renamekk.convertor.ui.theme.Brand
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Draws the laid-out document as real pages.
 *
 * Text is painted straight onto the canvas with the same `Paint` objects the layout
 * engine measured with, one draw call per run. That is both fast — a page of text is a
 * few hundred `drawText` calls, not a few hundred composables, which is what keeps
 * scrolling smooth on a mid-range phone — and exact: what is measured, what is drawn and
 * what the PDF writer emits cannot drift apart.
 */
@Composable
fun EditorCanvas(
    laid: LaidDoc,
    metrics: DocMetrics,
    images: Map<String, ByteArray>,
    selected: BlockBox?,
    selectionEnabled: Boolean,
    zoom: com.renamekk.convertor.ui.common.ZoomState,
    listState: LazyListState,
    onTapBlock: (BlockBox?) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(vertical = 12.dp),
    overlay: @Composable (pageIndex: Int, scale: Float) -> Unit = { _, _ -> },
) {
    // Page images are decoded once and kept; re-decoding every frame would stutter.
    val decoded = remember { mutableStateMapOf<String, android.graphics.Bitmap>() }
    LaunchedEffect(images) {
        val pending = images.filterKeys { decoded[it] == null }
        if (pending.isEmpty()) return@LaunchedEffect
        val result = withContext(Dispatchers.Default) {
            pending.mapNotNull { (id, bytes) ->
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                    .getOrNull()?.let { id to it }
            }
        }
        result.forEach { (id, bitmap) -> decoded[id] = bitmap }
    }

    val canvasColor = Brand.canvas
    val paperColor = Brand.paper
    val edgeColor = Brand.paperEdge
    val selectionColor = Brand.selection
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(canvasColor)
            .clipToBounds()
            .zoomable(zoom) { overscroll ->
                // Panning past the top or bottom of the magnified view keeps moving
                // through the document instead of stopping dead at the edge.
                scope.launch { listState.scrollBy(-overscroll / zoom.scale) }
            },
    ) {
        val container = maxWidth
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .zoomLayer(zoom),
            state = listState,
            contentPadding = contentPadding,
            // While magnified the drag is a pan, not a scroll; the zoom handler forwards
            // whatever is left over so the two never fight for the same gesture.
            userScrollEnabled = !zoom.isZoomed,
        ) {
            itemsIndexed(laid.pages, key = { i, _ -> i }) { index, page ->
                val pageWidthDp = container - 20.dp
                val scale = remember(pageWidthDp, page.widthPt) {
                    with(density) { pageWidthDp.toPx() } / page.widthPt.coerceAtLeast(1f)
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Box(
                        Modifier
                            .width(pageWidthDp)
                            .aspectRatio(page.widthPt / page.heightPt.coerceAtLeast(1f))
                            .clip(RoundedCornerShape(2.dp))
                            .background(paperColor),
                    ) {
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(laid, selectionEnabled, scale) {
                                    if (!selectionEnabled) return@pointerInput
                                    detectTapGestures { offset ->
                                        onTapBlock(
                                            laid.hit(index, offset.x / scale, offset.y / scale),
                                        )
                                    }
                                },
                        ) {
                            drawPage(page, scale, metrics, decoded, edgeColor)
                            if (selected != null && selected.pageIndex == index) {
                                drawSelection(selected, scale, selectionColor)
                            }
                        }
                        overlay(index, scale)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawPage(
    page: LaidPage,
    scale: Float,
    metrics: DocMetrics,
    decoded: Map<String, android.graphics.Bitmap>,
    edgeColor: Color,
) {
    drawRect(color = edgeColor, size = Size(size.width, size.height), style = Stroke(width = 1f))

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas

        page.images.forEach { image ->
            val bitmap = decoded[image.imageId] ?: return@forEach
            val dst = android.graphics.RectF(
                image.x * scale,
                image.y * scale,
                (image.x + image.width) * scale,
                (image.y + image.height) * scale,
            )
            runCatching { native.drawBitmap(bitmap, null, dst, null) }
        }

        val rulePaint = android.graphics.Paint()
        page.rules.forEach { rule ->
            rulePaint.color = rule.colorArgb
            native.drawRect(
                rule.x * scale,
                rule.y * scale,
                (rule.x + rule.width) * scale,
                (rule.y + rule.height) * scale,
                rulePaint,
            )
        }

        page.lines.forEach { line ->
            line.marker?.let { marker ->
                val span = line.markerSpan ?: line.runs.firstOrNull()?.span
                if (span != null) {
                    native.drawText(
                        marker,
                        line.markerX * scale,
                        line.baselineY * scale,
                        metrics.paint(span, scale),
                    )
                }
            }
            line.runs.forEach { run ->
                val paint = metrics.paint(run.span, scale)
                native.drawText(run.text, run.x * scale, line.baselineY * scale, paint)
                if (run.span.underline || run.span.strike) {
                    val width = paint.measureText(run.text)
                    val em = run.span.sizePt * scale
                    if (run.span.underline) {
                        native.drawRect(
                            run.x * scale, line.baselineY * scale + em * 0.10f,
                            run.x * scale + width, line.baselineY * scale + em * 0.16f, paint,
                        )
                    }
                    if (run.span.strike) {
                        native.drawRect(
                            run.x * scale, line.baselineY * scale - em * 0.30f,
                            run.x * scale + width, line.baselineY * scale - em * 0.24f, paint,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The selection frame and its two round handles, exactly where the block is.
 *
 * The frame is what makes "tap selects the whole paragraph" legible: without it the user
 * cannot tell whether they picked a word, a line or the block.
 */
private fun DrawScope.drawSelection(box: BlockBox, scale: Float, color: Color) {
    val left = box.x * scale
    val top = box.y * scale
    val right = (box.x + box.width) * scale
    val bottom = (box.y + box.height) * scale
    val pad = 3f

    drawRect(
        color = color.copy(alpha = 0.08f),
        topLeft = Offset(left - pad, top - pad),
        size = Size(right - left + pad * 2, bottom - top + pad * 2),
    )
    drawRect(
        color = color,
        topLeft = Offset(left - pad, top - pad),
        size = Size(right - left + pad * 2, bottom - top + pad * 2),
        style = Stroke(width = 2f),
    )

    val midY = (top + bottom) / 2f
    listOf(left - pad, right + pad).forEach { x ->
        drawCircle(Color.White, radius = 9f, center = Offset(x, midY))
        drawCircle(color, radius = 6.5f, center = Offset(x, midY))
    }
}
