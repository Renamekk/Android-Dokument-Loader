package com.renamekk.convertor.ui.common

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renamekk.convertor.R
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons

/**
 * The one dialog shell the whole app uses.
 *
 * Material's `AlertDialog` puts its buttons in a row that assumes two short labels. With
 * Russian labels ("Сохранить как…", "На главный экран") and a large system font the slots
 * overflowed and painted on top of each other — that is the overlap visible in the
 * reported screenshots. Here the actions live in a [FlowRow] that wraps onto new lines,
 * the body scrolls instead of pushing the buttons out of the dialog, and the whole card
 * is capped at 92 % of the screen height and lifted above the keyboard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertorDialog(
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    dismissOnOutsideTouch: Boolean = true,
    body: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    val window = rememberWindowInfo()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnOutsideTouch,
        ),
    ) {
        Surface(
            modifier = modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = window.heightDp * 0.92f)
                .imePadding(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 22.dp)) {
                if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = iconTint ?: MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp).align(Alignment.CenterHorizontally),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = if (icon != null) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (body != null) {
                    Spacer(Modifier.height(14.dp))
                    Box(
                        Modifier
                            // fill = false lets a short body stay short; a long one scrolls
                            // rather than shoving the action buttons off the screen.
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) { body() }
                }
                Spacer(Modifier.height(18.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { actions() }
            }
        }
    }
}

/**
 * A choice dialog whose options are full-width rows.
 *
 * Used wherever a dialog offers more than two follow-up actions (what to do with an
 * exported scan, for example). Stacking them vertically at full width is the only layout
 * that survives long Russian labels and a large system font.
 */
@Composable
fun ChoiceDialog(
    onDismiss: () -> Unit,
    title: String,
    message: String? = null,
    options: List<ChoiceOption>,
    dismissLabel: String? = null,
) {
    ConvertorDialog(
        onDismiss = onDismiss,
        title = title,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!message.isNullOrBlank()) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                options.forEach { ChoiceRow(it) }
            }
        },
        actions = {
            TextButton(onClick = onDismiss) {
                Text(dismissLabel ?: stringResource(R.string.close))
            }
        },
    )
}

data class ChoiceOption(
    val title: String,
    val description: String? = null,
    val icon: ImageVector? = null,
    val tint: Color? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
fun ChoiceRow(option: ChoiceOption, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = option.enabled, onClick = option.onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (option.icon != null) {
                Box(
                    Modifier
                        .size(38.dp)
                        .background(
                            (option.tint ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.13f),
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        option.icon,
                        contentDescription = null,
                        tint = option.tint ?: MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Spacer(Modifier.size(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(option.title, style = MaterialTheme.typography.titleSmall)
                if (option.description != null) {
                    Text(
                        option.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Confirmation for something that cannot be undone.
 *
 * The safe choice is the filled button and gets the focus of the eye; the destructive one
 * is plain text in the danger colour. That ordering is deliberate — a mis-tap should
 * cancel, never delete.
 */
@Composable
fun DangerConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelLabel: String? = null,
) {
    ConvertorDialog(
        onDismiss = onDismiss,
        title = title,
        icon = ConvertorIcons.Warning,
        iconTint = Brand.danger,
        body = {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = Brand.danger),
            ) { Text(confirmLabel) }
            Button(onClick = onDismiss) {
                Text(cancelLabel ?: stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * A dialog that owns the whole screen. Used by editors that need room — the crop tool,
 * for example, whose corner handles used to land underneath the dialog's own buttons.
 */
@Composable
fun FullScreenDialog(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) { content() }
    }
}

/**
 * Swallows repeat taps for [windowMs].
 *
 * Two quick taps on "Экспорт" used to start two conversions and stack two result
 * dialogs; every action that opens a dialog or starts a job goes through here.
 */
@Composable
fun rememberDebounced(windowMs: Long = 700L, action: () -> Unit): () -> Unit {
    val latest by rememberUpdatedState(action)
    val lastAt = remember { longArrayOf(0L) }
    return remember {
        {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAt[0] >= windowMs) {
                lastAt[0] = now
                latest()
            }
        }
    }
}
