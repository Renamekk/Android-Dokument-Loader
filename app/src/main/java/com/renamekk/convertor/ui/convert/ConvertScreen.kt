package com.renamekk.convertor.ui.convert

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.R
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.ui.ConversionState
import com.renamekk.convertor.ui.common.ConvertorDialog
import com.renamekk.convertor.ui.common.SectionTitle
import com.renamekk.convertor.ui.common.rememberDebounced
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons

/**
 * Conversion.
 *
 * The screen answers three questions in order and gives each one its own block: what is
 * being converted, what it will become, and how. The "how" is a row of icon tiles rather
 * than a wall of switches and text fields — a page range is a rare thing to change, so it
 * lives behind a tile that shows its current value and opens a proper dialog when tapped,
 * instead of taking up two permanent input boxes.
 *
 * Only directions the app genuinely implements are offered, and each explains what will
 * carry over before anything is started.
 */
@Composable
fun ConvertScreen(
    state: ConversionState,
    onPickSource: () -> Unit,
    onPickImages: () -> Unit,
    onTarget: (DocFormat) -> Unit,
    onToImages: (Boolean) -> Unit,
    onOcr: (Boolean) -> Unit,
    onFrom: (String) -> Unit,
    onTo: (String) -> Unit,
    onConvert: () -> Unit,
    onSaveResult: () -> Unit,
    onOpenResult: () -> Unit,
    onShareResult: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val hasSource = state.sourceFormat != null || state.imageUris.isNotEmpty()
    var pageRangeDialog by remember { mutableStateOf(false) }
    val startConvert = rememberDebounced(action = onConvert)

    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SectionTitle(stringResource(R.string.convert_source))
        SourceCard(state, onPickSource, onPickImages)

        if (!hasSource) {
            Text(
                stringResource(R.string.convert_pick_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
            )
        }

        if (hasSource) {
            SectionTitle(stringResource(R.string.convert_from_to))
            DirectionCard(state, onTarget, onToImages)

            SectionTitle(stringResource(R.string.convert_settings))
            SettingsRow(
                state = state,
                onOpenPageRange = { pageRangeDialog = true },
                onOcr = onOcr,
                onToImages = onToImages,
            )

            Card(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(directionExplanation(state)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            ConvertorIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.convert_offline_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Button(
                onClick = startConvert,
                modifier = Modifier.fillMaxWidth().height(54.dp).padding(top = 10.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(ConvertorIcons.Convert, contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.convert_start), style = MaterialTheme.typography.titleSmall)
            }
        }

        state.resultFile?.let {
            SectionTitle(stringResource(R.string.convert_result_ready))
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        state.resultName ?: "",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSaveResult) { Text(stringResource(R.string.save_as)) }
                        if (state.resultMime != "application/zip") {
                            OutlinedButton(onClick = onOpenResult) {
                                Text(stringResource(R.string.action_open))
                            }
                        }
                        OutlinedButton(onClick = onShareResult) { Text(stringResource(R.string.share)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (pageRangeDialog) {
        PageRangeDialog(
            from = state.fromPage,
            to = state.toPage,
            onFrom = onFrom,
            onTo = onTo,
            onDismiss = { pageRangeDialog = false },
        )
    }
}

// ---------------------------------------------------------------- source

@Composable
private fun SourceCard(state: ConversionState, onPickSource: () -> Unit, onPickImages: () -> Unit) {
    val format = state.sourceFormat
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FormatTile(format, state.imageUris.isNotEmpty())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.sourceName ?: stringResource(R.string.convert_choose_source),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        format?.displayName
                            ?: if (state.imageUris.isNotEmpty()) {
                                stringResource(R.string.convert_result_images)
                            } else {
                                stringResource(R.string.convert_no_source)
                            },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickSource, modifier = Modifier.weight(1f)) {
                    Icon(ConvertorIcons.FolderOpen, contentDescription = null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (state.sourceFormat == null) {
                                R.string.convert_choose_source
                            } else {
                                R.string.convert_change_source
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(onClick = onPickImages, modifier = Modifier.weight(1f)) {
                    Icon(ConvertorIcons.Gallery, contentDescription = null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.convert_choose_images_short),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatTile(format: DocFormat?, images: Boolean, size: androidx.compose.ui.unit.Dp = 52.dp) {
    val (icon, tint) = when {
        images -> ConvertorIcons.Gallery to Brand.image
        format == DocFormat.PDF -> ConvertorIcons.Pdf to Brand.pdf
        format == DocFormat.DOCX -> ConvertorIcons.Docx to Brand.docx
        format == DocFormat.DOC -> ConvertorIcons.Document to Brand.tool
        else -> ConvertorIcons.Document to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier.size(size).background(tint.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

// ---------------------------------------------------------------- direction

@Composable
private fun DirectionCard(
    state: ConversionState,
    onTarget: (DocFormat) -> Unit,
    onToImages: (Boolean) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FormatTile(state.sourceFormat, state.imageUris.isNotEmpty(), size = 44.dp)
                Icon(
                    ConvertorIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp).size(22.dp),
                )
                FormatTile(
                    if (state.toImages) null else state.target,
                    images = state.toImages,
                    size = 44.dp,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    if (state.toImages) {
                        stringResource(R.string.convert_result_images)
                    } else {
                        state.target.displayName
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.availableTargets.forEach { format ->
                    TargetChip(
                        label = format.displayName,
                        selected = !state.toImages && state.target == format,
                        tint = if (format == DocFormat.PDF) Brand.pdf else Brand.docx,
                    ) { onToImages(false); onTarget(format) }
                }
                if (state.sourceFormat == DocFormat.PDF) {
                    TargetChip(
                        label = stringResource(R.string.convert_target_images),
                        selected = state.toImages,
                        tint = Brand.image,
                    ) { onToImages(true) }
                }
            }
        }
    }
}

@Composable
private fun TargetChip(label: String, selected: Boolean, tint: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) tint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) tint else MaterialTheme.colorScheme.onSurfaceVariant,
        border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, tint) else null,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

// ---------------------------------------------------------------- settings

@Composable
private fun SettingsRow(
    state: ConversionState,
    onOpenPageRange: () -> Unit,
    onOcr: (Boolean) -> Unit,
    onToImages: (Boolean) -> Unit,
) {
    val pagesValue = when {
        state.fromPage.isBlank() && state.toPage.isBlank() -> stringResource(R.string.convert_pages_all_short)
        else -> stringResource(
            R.string.convert_pages_selected,
            state.fromPage.ifBlank { "1" },
            state.toPage.ifBlank { "…" },
        )
    }
    val ocrRelevant = state.sourceFormat == DocFormat.PDF &&
        state.target == DocFormat.DOCX && !state.toImages
    val pagesRelevant = state.imageUris.isEmpty()

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (pagesRelevant) {
            SettingTile(
                icon = ConvertorIcons.Pages,
                title = stringResource(R.string.convert_pages_setting),
                value = pagesValue,
                tint = Brand.tool,
                modifier = Modifier.weight(1f),
                onClick = onOpenPageRange,
            )
        }
        if (ocrRelevant) {
            SettingTile(
                icon = ConvertorIcons.Text,
                title = stringResource(R.string.convert_ocr_short),
                value = stringResource(
                    if (state.useOcr) R.string.convert_ocr_on else R.string.convert_ocr_off,
                ),
                tint = Brand.scan,
                active = state.useOcr,
                modifier = Modifier.weight(1f),
                onClick = { onOcr(!state.useOcr) },
            )
        }
        if (state.sourceFormat == DocFormat.PDF) {
            SettingTile(
                icon = if (state.toImages) ConvertorIcons.Gallery else ConvertorIcons.Document,
                title = stringResource(R.string.convert_result_kind),
                value = stringResource(
                    if (state.toImages) R.string.convert_result_images else R.string.convert_result_document,
                ),
                tint = Brand.image,
                modifier = Modifier.weight(1f),
                onClick = { onToImages(!state.toImages) },
            )
        }
    }
}

@Composable
private fun SettingTile(
    icon: ImageVector,
    title: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (active) tint.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(36.dp).background(tint.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                value,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PageRangeDialog(
    from: String,
    to: String,
    onFrom: (String) -> Unit,
    onTo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.convert_pages_dialog),
        icon = ConvertorIcons.Pages,
        iconTint = Brand.tool,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.convert_pages_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = from,
                        onValueChange = onFrom,
                        label = { Text(stringResource(R.string.convert_pages_from)) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = to,
                        onValueChange = onTo,
                        label = { Text(stringResource(R.string.convert_pages_to)) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(onClick = { onFrom(""); onTo("") }) {
                    Text(stringResource(R.string.convert_pages_all))
                }
            }
        },
        actions = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.done)) }
        },
    )
}

private fun directionExplanation(state: ConversionState): Int = when {
    state.toImages -> R.string.convert_dir_pdf_images
    state.imageUris.isNotEmpty() -> R.string.convert_dir_images_pdf
    state.sourceFormat == DocFormat.DOCX -> R.string.convert_dir_docx_pdf
    state.sourceFormat == DocFormat.PDF -> R.string.convert_dir_pdf_docx
    state.sourceFormat == DocFormat.DOC -> R.string.convert_dir_doc
    else -> R.string.convert_offline_note
}
