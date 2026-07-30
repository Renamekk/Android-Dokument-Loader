package com.renamekk.convertor.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.R
import com.renamekk.convertor.core.DocError
import com.renamekk.convertor.core.DocWarning
import com.renamekk.convertor.ui.Busy
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons

/** Maps a modelled failure onto a message that tells the user what to do next. */
@Composable
fun DocError.localized(): String = when (this) {
    is DocError.UnsupportedFormat -> stringResource(R.string.error_unsupported)
    is DocError.Corrupted -> stringResource(R.string.error_corrupted)
    is DocError.TooLarge -> stringResource(R.string.error_too_large)
    is DocError.SourceUnavailable -> stringResource(R.string.error_source_unavailable)
    is DocError.PermissionDenied -> stringResource(R.string.error_permission)
    is DocError.ReadOnly -> stringResource(R.string.readonly_message)
    is DocError.Cancelled -> stringResource(R.string.error_cancelled)
    is DocError.EditNotPossible -> stringResource(R.string.error_edit_impossible) + "\n" + details
    is DocError.VerificationFailed -> stringResource(R.string.error_verification)
    is DocError.PasswordRequired -> stringResource(R.string.password_message)
    is DocError.Io -> stringResource(R.string.error_io) + "\n" + details
}

@Composable
fun DocWarning.localized(): String = when (code) {
    DocWarning.Code.FONT_SUBSTITUTED -> stringResource(R.string.warning_font_substituted)
    DocWarning.Code.SCANNED_PDF -> stringResource(R.string.warning_scanned)
    DocWarning.Code.OCR_APPROXIMATE -> stringResource(R.string.warning_ocr)
    DocWarning.Code.LAYOUT_APPROXIMATE -> stringResource(R.string.warning_layout)
    DocWarning.Code.DIGITAL_SIGNATURE -> stringResource(R.string.warning_signature)
    DocWarning.Code.TEXT_NOT_EDITABLE -> stringResource(R.string.warning_text_not_editable)
    DocWarning.Code.DOC_WRITE_BACK_UNSAFE -> stringResource(R.string.warning_doc_write_back)
    DocWarning.Code.UNSUPPORTED_CONTENT -> stringResource(R.string.warning_unsupported_content)
    DocWarning.Code.MACROS_STRIPPED -> stringResource(R.string.warning_macros)
    DocWarning.Code.IMAGE_DROPPED -> stringResource(R.string.warning_image_dropped)
    DocWarning.Code.ENCRYPTED_PERMISSIONS -> stringResource(R.string.warning_permissions)
}

@Composable
fun ErrorDialog(error: DocError, onDismiss: () -> Unit) {
    ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.error_title),
        icon = ConvertorIcons.Warning,
        iconTint = Brand.danger,
        body = { Text(error.localized(), style = MaterialTheme.typography.bodyMedium) },
        actions = { Button(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
fun WarningsDialog(warnings: List<DocWarning>, onDismiss: () -> Unit) {
    if (warnings.isEmpty()) return
    ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.warnings_title),
        icon = ConvertorIcons.Info,
        iconTint = Brand.tool,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                warnings.forEach { warning ->
                    Row {
                        Text("•  ", style = MaterialTheme.typography.bodyMedium)
                        Text(warning.localized(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        actions = { Button(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/**
 * Blocking progress overlay. Long operations expose a cancel action so the user is never
 * stuck waiting for a conversion they no longer want, and the overlay eats every touch so
 * an impatient second tap cannot queue the same job twice.
 */
@Composable
fun BusyOverlay(busy: Busy, onCancel: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .semantics { contentDescription = busy.message },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.padding(32.dp).widthIn(max = 340.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                Modifier.padding(24.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (busy.progress == null) {
                    CircularProgressIndicator(Modifier.size(40.dp))
                } else {
                    LinearProgressIndicator(
                        progress = { busy.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${(busy.progress.coerceIn(0f, 1f) * 100).toInt()} %",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    busy.message,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                if (busy.cancellable) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
    onNeutral: (() -> Unit)? = null,
    neutralLabel: String? = null,
) {
    ConvertorDialog(
        onDismiss = onDismiss,
        title = title,
        body = {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            // Wrapping flow order: least destructive last, so the eye lands on it.
            if (onNeutral != null && neutralLabel != null) {
                TextButton(onClick = onNeutral) { Text(neutralLabel) }
            }
            TextButton(onClick = onDismiss) {
                Text(dismissLabel ?: stringResource(R.string.cancel))
            }
            Button(onClick = onConfirm) { Text(confirmLabel) }
        },
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/**
 * A slider that always shows the value it is on.
 *
 * "Понятные ползунки с отображением выбранного значения" — a bare Material slider gives
 * no feedback at all once the thumb is under a finger.
 */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    valueText: String = value.toInt().toString(),
    onReset: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    valueText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            if (onReset != null) {
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onReset, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                    Text(stringResource(R.string.reset), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A row of tools that scrolls sideways instead of squeezing its buttons.
 *
 * Every horizontal strip of actions in the app uses this: on a narrow screen or with a
 * large system font the extra items move off-screen and can be scrolled to, which is what
 * stops captions from being clipped or stacked on top of each other.
 */
@Composable
fun ToolStrip(
    modifier: Modifier = Modifier,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/**
 * An icon with a Russian caption underneath — the standard tool button.
 *
 * The caption is part of the button rather than a tooltip because the brief is explicit:
 * every non-obvious icon carries a Russian label. Width is fixed so neighbouring captions
 * line up in a grid and cannot run into each other.
 */
@Composable
fun ToolButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    width: androidx.compose.ui.unit.Dp = 76.dp,
    maxLines: Int = 2,
) {
    val activeTint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> tint ?: MaterialTheme.colorScheme.onSurfaceVariant
    }
    // A tile sized for the default font clips its caption at 1.5x. Growing the tile with
    // the system font scale is what keeps "Подчёркнутый" readable instead of "Подчёрк .".
    val fontScale = LocalDensity.current.fontScale
    val scaledWidth = width * fontScale.coerceIn(1f, 1.6f)
    Column(
        modifier
            .width(scaledWidth)
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = activeTint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = activeTint,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Empty-state block: icon, explanation and a single obvious next step. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(64.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(30.dp),
            )
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}
