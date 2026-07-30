package com.renamekk.convertor.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize

/**
 * Pinch-to-zoom and drag-to-pan for a whole document view.
 *
 * The transform is a `graphicsLayer`, not a re-layout: scaling a page by changing its
 * measured width would re-run text layout on every frame of the gesture and stutter.
 * Here the composition is untouched and the GPU scales the already-drawn content, which
 * is what makes it feel like zooming a photo.
 *
 * Compose maps pointer positions back through the layer, so taps inside a zoomed page
 * still land on the right paragraph without any coordinate arithmetic at the call site.
 */
@Stable
class ZoomState(
    val minScale: Float = 1f,
    val maxScale: Float = 6f,
) {
    var scale by mutableFloatStateOf(1f)
        private set

    var offset by mutableStateOf(Offset.Zero)
        private set

    internal var containerSize by mutableStateOf(IntSize.Zero)

    val isZoomed: Boolean get() = scale > 1.01f

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    fun zoomBy(factor: Float) {
        val centre = Offset(containerSize.width / 2f, containerSize.height / 2f)
        apply(centre, Offset.Zero, factor)
    }

    /**
     * Applies one frame of a gesture and returns the pan that did not fit.
     *
     * The leftover is what lets a zoomed view keep scrolling: once the content is
     * already against its edge, the remaining drag is handed back to the list underneath
     * instead of being silently swallowed.
     */
    fun apply(centroid: Offset, pan: Offset, zoomChange: Float): Offset {
        val newScale = (scale * zoomChange).coerceIn(minScale, maxScale)
        // Keep whatever is under the fingers under the fingers.
        val anchored = if (newScale != scale) {
            val contentPoint = (centroid - offset) / scale
            centroid - contentPoint * newScale
        } else {
            offset
        }
        val wanted = anchored + pan
        scale = newScale

        val width = containerSize.width.toFloat()
        val height = containerSize.height.toFloat()
        val minX = -(width * (newScale - 1f)).coerceAtLeast(0f)
        val minY = -(height * (newScale - 1f)).coerceAtLeast(0f)
        val clamped = Offset(
            wanted.x.coerceIn(minX, 0f),
            wanted.y.coerceIn(minY, 0f),
        )
        offset = clamped
        return wanted - clamped
    }
}

@Composable
fun rememberZoomState(maxScale: Float = 6f): ZoomState = remember { ZoomState(maxScale = maxScale) }

/**
 * Draws [ZoomState] onto a composable. Put this on the scrolling content itself.
 */
fun Modifier.zoomLayer(state: ZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
    transformOrigin = TransformOrigin(0f, 0f)
}

/**
 * Put this on the container that holds the scrolling content.
 *
 * Events are claimed in the [PointerEventPass.Initial] pass, before the list underneath
 * can turn them into a scroll — but only for gestures this actually owns: a two-finger
 * pinch always, a one-finger drag only once the view is zoomed in. At 1× a single finger
 * is left alone, so the list keeps its normal scrolling and fling.
 */
fun Modifier.zoomable(
    state: ZoomState,
    onVerticalOverscroll: (Float) -> Unit = {},
): Modifier = this
    .onSizeChanged { state.containerSize = it }
    .pointerInput(state) { detectZoomAndPan(state, onVerticalOverscroll) }

private suspend fun PointerInputScope.detectZoomAndPan(
    state: ZoomState,
    onVerticalOverscroll: (Float) -> Unit,
) {
    awaitEachGesture {
        var handling = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pressed == 0) break

            val owns = pressed >= 2 || (pressed == 1 && (state.isZoomed || handling))
            if (!owns) continue

            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            if (zoomChange == 1f && panChange == Offset.Zero) continue

            handling = true
            val leftover = state.apply(
                centroid = event.calculateCentroid(useCurrent = true),
                pan = panChange,
                zoomChange = zoomChange,
            )
            if (leftover.y != 0f) onVerticalOverscroll(leftover.y)
            event.changes.forEach { if (it.pressed) it.consume() }
        } while (true)
    }
}
