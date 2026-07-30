package com.renamekk.convertor.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.ui.theme.ConvertorIcons
import androidx.compose.material3.Icon
import kotlin.math.roundToInt

/**
 * A drag handle down the right edge for moving through a long document.
 *
 * Flicking through a three-hundred-page book one screen at a time is not a real option,
 * so the scrubber maps the whole document onto the height of the screen: grab the handle,
 * drag, and a bubble reports the page you are about to land on. It appears only when
 * there are enough pages for it to be worth anything, and fades out when idle so it never
 * competes with the document.
 */
@Composable
fun PageScrubber(
    pageCount: Int,
    currentPage: Int,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minPages: Int = 3,
) {
    if (pageCount < minPages) return

    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val idleAlpha by animateFloatAsState(if (dragging) 1f else 0.55f, label = "scrubber")

    BoxWithConstraints(modifier.fillMaxHeight().width(48.dp)) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val handleHeightDp = 44.dp
        val handleHeightPx = with(density) { handleHeightDp.toPx() }
        val travel = (trackHeightPx - handleHeightPx).coerceAtLeast(1f)

        val fraction = if (dragging) {
            dragFraction
        } else {
            if (pageCount <= 1) 0f else currentPage.toFloat() / (pageCount - 1)
        }
        val handleY = (fraction.coerceIn(0f, 1f) * travel).roundToInt()

        fun seekTo(y: Float) {
            val f = (y / travel).coerceIn(0f, 1f)
            dragFraction = f
            onSeek((f * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1))
        }

        // A faint rail so the handle reads as something that travels. Drawn first so the
        // handle sits on top of it.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 16.dp)
                .width(2.dp)
                .height(maxHeight)
                .background(
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dragging) 0.7f else 0.25f),
                    RoundedCornerShape(1.dp),
                ),
        )

        // The whole strip is the target: a 48 dp column is comfortable to grab, while a
        // bare handle would demand precision the user does not have on a moving list.
        Box(
            Modifier
                .fillMaxHeight()
                .width(48.dp)
                .pointerInput(pageCount, travel) {
                    detectVerticalDragGestures(
                        onDragStart = { start ->
                            dragging = true
                            seekTo(start.y - handleHeightPx / 2f)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            seekTo(change.position.y - handleHeightPx / 2f)
                        },
                    )
                },
        ) {
            Row(
                Modifier.offsetPx(handleY).align(Alignment.TopEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dragging) {
                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shape = RoundedCornerShape(12.dp),
                        shadowElevation = 4.dp,
                    ) {
                        Text(
                            "${(fraction * (pageCount - 1)).roundToInt() + 1} / $pageCount",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(width = 28.dp, height = handleHeightDp)
                        .alpha(idleAlpha),
                    color = if (dragging) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (dragging) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = 3.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            ConvertorIcons.Pages,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

    }
}

private fun Modifier.offsetPx(y: Int): Modifier = this.offset { IntOffset(0, y) }
