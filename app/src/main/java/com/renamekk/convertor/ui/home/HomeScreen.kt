package com.renamekk.convertor.ui.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.R
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.data.RecentEntry
import com.renamekk.convertor.ui.PdfPageSize
import com.renamekk.convertor.ui.common.ChoiceDialog
import com.renamekk.convertor.ui.common.ChoiceOption
import com.renamekk.convertor.ui.common.ConvertorDialog
import com.renamekk.convertor.ui.common.DangerConfirmDialog
import com.renamekk.convertor.ui.common.EmptyState
import com.renamekk.convertor.ui.common.SectionTitle
import com.renamekk.convertor.ui.common.rememberDebounced
import com.renamekk.convertor.ui.common.rememberWindowInfo
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons
import java.text.DateFormat
import java.util.Date

/**
 * The launcher screen.
 *
 * Actions are colour-coded tiles on a grid whose column count follows the screen — three
 * on a normal phone, two when the screen is narrow or the system font is enlarged, four
 * or five on a tablet. Each tile carries a Russian caption under its icon, because an
 * icon alone is not self-explanatory to everyone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recents: List<RecentEntry>,
    onOpen: () -> Unit,
    onCreateDocx: () -> Unit,
    onCreatePdf: (PdfPageSize, Boolean) -> Unit,
    onScan: () -> Unit,
    onConvert: () -> Unit,
    onOpenRecent: (RecentEntry) -> Unit,
    onForgetRecent: (RecentEntry) -> Unit,
    onDeleteRecentFile: (RecentEntry) -> Unit,
    onShareRecent: (RecentEntry) -> Unit,
) {
    val window = rememberWindowInfo()
    var showPdfSetup by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<RecentEntry?>(null) }
    var actionsFor by remember { mutableStateOf<RecentEntry?>(null) }
    var confirmForget by remember { mutableStateOf<RecentEntry?>(null) }
    var confirmDelete by remember { mutableStateOf<RecentEntry?>(null) }

    // Every action that opens a dialog or starts work is debounced, so a double tap
    // cannot produce two of anything.
    val openDocument = rememberDebounced(action = onOpen)
    val createDocx = rememberDebounced(action = onCreateDocx)
    val scan = rememberDebounced(action = onScan)
    val convert = rememberDebounced(action = onConvert)
    val createPdf = rememberDebounced { showPdfSetup = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.logo_convertor),
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(Modifier.size(10.dp))
                        Column {
                            Text(stringResource(R.string.home_title), maxLines = 1)
                            Text(
                                stringResource(R.string.home_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding),
        ) {
            item {
                SectionTitle(stringResource(R.string.home_section_create))
                ToolGrid(
                    columns = window.toolColumns,
                    modifier = Modifier.padding(horizontal = window.gutter - 4.dp),
                    tiles = listOf(
                        Tile(ConvertorIcons.Docx, stringResource(R.string.card_create_docx), Brand.docx, createDocx),
                        Tile(ConvertorIcons.Pdf, stringResource(R.string.card_create_pdf), Brand.pdf, createPdf),
                        Tile(ConvertorIcons.Scanner, stringResource(R.string.card_scan), Brand.scan, scan),
                        Tile(ConvertorIcons.FolderOpen, stringResource(R.string.card_open), Brand.image, openDocument),
                    ),
                )
            }

            item {
                SectionTitle(stringResource(R.string.home_section_tools))
                ToolGrid(
                    columns = window.toolColumns,
                    modifier = Modifier.padding(horizontal = window.gutter - 4.dp),
                    tiles = listOf(
                        Tile(ConvertorIcons.Convert, stringResource(R.string.card_convert), Brand.tool, convert),
                        Tile(ConvertorIcons.Gallery, stringResource(R.string.tool_images_to_pdf), Brand.image, convert),
                    ),
                )
            }

            item { SectionTitle(stringResource(R.string.recent_title)) }

            if (recents.isEmpty()) {
                item {
                    EmptyState(
                        icon = ConvertorIcons.Document,
                        title = stringResource(R.string.recent_title),
                        message = stringResource(R.string.recent_empty),
                        actionLabel = stringResource(R.string.card_open),
                        onAction = openDocument,
                    )
                }
            } else {
                items(recents, key = { it.uri }) { entry ->
                    RecentRow(
                        entry = entry,
                        onOpen = { onOpenRecent(entry) },
                        onMenu = { actionsFor = entry },
                        modifier = Modifier.padding(horizontal = window.gutter - 4.dp),
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showPdfSetup) {
        PdfSetupDialog(
            onCreate = { size, landscape ->
                showPdfSetup = false
                onCreatePdf(size, landscape)
            },
            onDismiss = { showPdfSetup = false },
        )
    }

    // One sheet for everything you can do with a file, so the row itself stays readable
    // instead of carrying four cramped icon buttons.
    actionsFor?.let { entry ->
        ChoiceDialog(
            onDismiss = { actionsFor = null },
            title = stringResource(R.string.recent_actions_title),
            message = entry.displayName,
            options = listOf(
                ChoiceOption(
                    title = stringResource(R.string.open_action),
                    icon = ConvertorIcons.FolderOpen,
                    tint = formatColor(entry.format),
                    onClick = { actionsFor = null; onOpenRecent(entry) },
                ),
                ChoiceOption(
                    title = stringResource(R.string.share),
                    icon = ConvertorIcons.Share,
                    tint = Brand.image,
                    onClick = { actionsFor = null; onShareRecent(entry) },
                ),
                ChoiceOption(
                    title = stringResource(R.string.recent_details),
                    icon = ConvertorIcons.Info,
                    onClick = { actionsFor = null; details = entry },
                ),
                // The two removals are deliberately separate entries with different
                // wording and different colours: one forgets, the other destroys.
                ChoiceOption(
                    title = stringResource(R.string.recent_forget),
                    description = stringResource(R.string.recent_forget_message),
                    icon = ConvertorIcons.Close,
                    tint = Brand.tool,
                    onClick = { actionsFor = null; confirmForget = entry },
                ),
                ChoiceOption(
                    title = stringResource(R.string.recent_delete_file),
                    description = stringResource(R.string.delete_file_message),
                    icon = ConvertorIcons.Trash,
                    tint = Brand.danger,
                    onClick = { actionsFor = null; confirmDelete = entry },
                ),
            ),
        )
    }

    confirmForget?.let { entry ->
        DangerConfirmDialog(
            title = stringResource(R.string.recent_forget_title, entry.displayName),
            message = stringResource(R.string.recent_forget_message),
            confirmLabel = stringResource(R.string.recent_forget_confirm),
            onConfirm = { confirmForget = null; onForgetRecent(entry) },
            onDismiss = { confirmForget = null },
        )
    }

    confirmDelete?.let { entry ->
        DangerConfirmDialog(
            title = stringResource(R.string.delete_file_title, entry.displayName),
            message = stringResource(R.string.delete_file_message),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { confirmDelete = null; onDeleteRecentFile(entry) },
            onDismiss = { confirmDelete = null },
        )
    }

    details?.let { entry ->
        RecentDetailsDialog(entry, onDismiss = { details = null })
    }
}

// ---------------------------------------------------------------- tiles

private data class Tile(
    val icon: ImageVector,
    val label: String,
    val color: Color,
    val onClick: () -> Unit,
)

/**
 * A wrapping grid of action tiles.
 *
 * Built from plain rows rather than a lazy grid because it lives inside a [LazyColumn];
 * nesting two lazy scrollers in the same direction is what produces the "measured with
 * infinite constraints" crashes and the jumpy scrolling users notice as lag.
 */
@Composable
private fun ToolGrid(columns: Int, tiles: List<Tile>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        tiles.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { tile ->
                    ToolTile(tile, Modifier.weight(1f))
                }
                // Keeps the last, partly filled row aligned with the ones above it.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ToolTile(tile: Tile, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .padding(4.dp)
            .clickable(onClick = tile.onClick)
            .semantics { contentDescription = tile.label },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(46.dp).background(tile.color.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    tile.icon,
                    contentDescription = null,
                    tint = tile.color,
                    modifier = Modifier.size(25.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tile.label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                // Two lines and an ellipsis: long Russian captions wrap instead of
                // overflowing into the neighbouring tile.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------- recents

@Composable
private fun RecentRow(
    entry: RecentEntry,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val date = remember(entry.lastOpenedAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.lastOpenedAt))
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "${entry.displayName}, ${entry.format.displayName}, $date" },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FormatBadge(entry.format)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${entry.format.displayName} · $date",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onMenu) {
                Icon(ConvertorIcons.More, contentDescription = stringResource(R.string.more))
            }
        }
    }
}

@Composable
private fun formatColor(format: DocFormat): Color = when (format) {
    DocFormat.PDF -> Brand.pdf
    DocFormat.DOCX -> Brand.docx
    DocFormat.DOC -> Brand.tool
}

@Composable
private fun FormatBadge(format: DocFormat) {
    val color = formatColor(format)
    Surface(
        color = color.copy(alpha = 0.14f),
        contentColor = color,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                when (format) {
                    DocFormat.PDF -> ConvertorIcons.Pdf
                    DocFormat.DOCX -> ConvertorIcons.Docx
                    DocFormat.DOC -> ConvertorIcons.Document
                },
                contentDescription = format.displayName,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** First-page setup for a new PDF: size and orientation. */
@Composable
private fun PdfSetupDialog(onCreate: (PdfPageSize, Boolean) -> Unit, onDismiss: () -> Unit) {
    var size by remember { mutableStateOf(PdfPageSize.A4) }
    var landscape by remember { mutableStateOf(false) }
    ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.pdf_setup_title),
        icon = ConvertorIcons.Pdf,
        iconTint = Brand.pdf,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.pdf_setup_size), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfPageSize.entries.forEach { option ->
                        FilterChip(
                            selected = size == option,
                            onClick = { size = option },
                            label = {
                                Text(
                                    when (option) {
                                        PdfPageSize.A4 -> "A4"
                                        PdfPageSize.A5 -> "A5"
                                        PdfPageSize.LETTER -> "Letter"
                                    },
                                )
                            },
                        )
                    }
                }
                Text(stringResource(R.string.pdf_setup_orientation), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !landscape,
                        onClick = { landscape = false },
                        label = { Text(stringResource(R.string.pdf_setup_portrait)) },
                    )
                    FilterChip(
                        selected = landscape,
                        onClick = { landscape = true },
                        label = { Text(stringResource(R.string.pdf_setup_landscape)) },
                    )
                }
            }
        },
        actions = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = { onCreate(size, landscape) }) {
                Text(stringResource(R.string.create_action))
            }
        },
    )
}

@Composable
private fun RecentDetailsDialog(entry: RecentEntry, onDismiss: () -> Unit) {
    val date = remember(entry.lastOpenedAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.lastOpenedAt))
    }
    ConvertorDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.recent_details),
        icon = ConvertorIcons.Info,
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailLine(stringResource(R.string.detail_name), entry.displayName)
                DetailLine(stringResource(R.string.detail_format), entry.format.displayName)
                if (entry.sizeBytes > 0) {
                    DetailLine(
                        stringResource(R.string.detail_size),
                        android.text.format.Formatter.formatFileSize(
                            androidx.compose.ui.platform.LocalContext.current, entry.sizeBytes,
                        ),
                    )
                }
                DetailLine(stringResource(R.string.detail_opened), date)
                DetailLine(stringResource(R.string.detail_location), entry.uri)
            }
        },
        actions = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
