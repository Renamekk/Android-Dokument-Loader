package com.renamekk.convertor.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renamekk.convertor.R
import com.renamekk.convertor.editor.EdAlign
import com.renamekk.convertor.editor.EdList
import com.renamekk.convertor.ui.common.LabeledSlider
import com.renamekk.convertor.ui.common.ToolButton
import com.renamekk.convertor.ui.common.ToolStrip
import com.renamekk.convertor.ui.common.rememberWindowInfo
import com.renamekk.convertor.ui.theme.Brand
import com.renamekk.convertor.ui.theme.ConvertorIcons

enum class EditorTab { FORMAT, INSERT, FIND, MORE }

data class FindState(
    val query: String = "",
    val replacement: String = "",
    val matches: List<Pair<Long, Int>> = emptyList(),
    val current: Int = 0,
)

/** The six colours a phone user actually needs, each with a Russian name. */
private val TEXT_COLORS = listOf(
    0xFF000000.toInt() to R.string.editor_color_black,
    0xFFD32F2F.toInt() to R.string.editor_color_red,
    0xFF1565C0.toInt() to R.string.editor_color_blue,
    0xFF2E7D32.toInt() to R.string.editor_color_green,
    0xFFEF6C00.toInt() to R.string.editor_color_orange,
    0xFF616161.toInt() to R.string.editor_color_gray,
)

/**
 * The editing surface at the bottom of the screen.
 *
 * Tools are grouped into four named sections instead of one long strip, the open section
 * sits above the tab row so it never covers the document, and every strip inside it
 * scrolls sideways. Those three rules together are what stop the toolbar from clipping
 * captions or stacking buttons on a narrow screen or at a large system font size.
 */
@Composable
fun EditorBottomBar(
    controller: EditorController,
    tab: EditorTab,
    onTab: (EditorTab) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomReset: () -> Unit,
    findState: FindState,
    onFind: (FindState) -> Unit,
    onPickImage: () -> Unit,
    onInsertTable: () -> Unit,
    onExportPdf: () -> Unit,
    pageCount: Int,
    modifier: Modifier = Modifier,
) {
    val window = rememberWindowInfo()
    val hasSelection = controller.selectedText != null

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column {
            // The panel takes a share of the screen rather than a fixed slab: on a short
            // landscape screen a fixed height left almost nothing for the document.
            val panelHeight = (window.heightDp * if (window.isLandscape) 0.30f else 0.30f)
                .coerceIn(112.dp, 240.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = panelHeight),
            ) {
                when (tab) {
                    EditorTab.FORMAT -> FormatPanel(controller, hasSelection)
                    EditorTab.INSERT -> InsertPanel(controller, onPickImage, onInsertTable)
                    EditorTab.FIND -> FindPanel(controller, findState, onFind)
                    EditorTab.MORE -> MorePanel(controller, onZoomIn, onZoomOut, onZoomReset, onExportPdf, pageCount)
                }
            }
            Divider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TabButton(ConvertorIcons.Text, stringResource(R.string.editor_tab_format), tab == EditorTab.FORMAT) { onTab(EditorTab.FORMAT) }
                TabButton(ConvertorIcons.Plus, stringResource(R.string.editor_tab_insert), tab == EditorTab.INSERT) { onTab(EditorTab.INSERT) }
                TabButton(ConvertorIcons.Search, stringResource(R.string.editor_tab_find), tab == EditorTab.FIND) { onTab(EditorTab.FIND) }
                TabButton(ConvertorIcons.More, stringResource(R.string.editor_tab_more), tab == EditorTab.MORE) { onTab(EditorTab.MORE) }
            }
        }
    }
}

@Composable
private fun TabButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .width(22.dp)
                .height(2.dp)
                .background(
                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    CircleShape,
                ),
        )
    }
}

/** Every panel scrolls vertically, so a tall section can never push the tabs off-screen. */
@Composable
private fun PanelScaffold(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

// ---------------------------------------------------------------- format

@Composable
private fun FormatPanel(controller: EditorController, hasSelection: Boolean) {
    val block = controller.selectedText
    val span = block?.leadSpan

    PanelScaffold {
        if (!hasSelection) {
            Text(
                stringResource(R.string.editor_hint_select),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        ToolStrip {
            ToolButton(ConvertorIcons.Bold, stringResource(R.string.fmt_bold), { controller.toggleBold() }, selected = span?.bold == true, enabled = hasSelection, width = 68.dp)
            ToolButton(ConvertorIcons.Italic, stringResource(R.string.fmt_italic), { controller.toggleItalic() }, selected = span?.italic == true, enabled = hasSelection, width = 68.dp)
            ToolButton(ConvertorIcons.Underline, stringResource(R.string.fmt_underline), { controller.toggleUnderline() }, selected = span?.underline == true, enabled = hasSelection, width = 72.dp)
            ToolButton(ConvertorIcons.Strikethrough, stringResource(R.string.fmt_strike), { controller.toggleStrike() }, selected = span?.strike == true, enabled = hasSelection, width = 72.dp)
            ToolButton(ConvertorIcons.FontSizeUp, stringResource(R.string.fmt_bigger), { controller.changeSize(+1f) }, enabled = hasSelection, width = 72.dp)
            ToolButton(ConvertorIcons.FontSizeDown, stringResource(R.string.fmt_smaller), { controller.changeSize(-1f) }, enabled = hasSelection, width = 72.dp)
        }

        ToolStrip {
            ToolButton(ConvertorIcons.AlignLeft, stringResource(R.string.fmt_align_left), { controller.setAlign(EdAlign.LEFT) }, selected = block?.style?.align == EdAlign.LEFT, enabled = hasSelection, width = 72.dp)
            ToolButton(ConvertorIcons.AlignCenter, stringResource(R.string.fmt_align_center), { controller.setAlign(EdAlign.CENTER) }, selected = block?.style?.align == EdAlign.CENTER, enabled = hasSelection, width = 76.dp)
            ToolButton(ConvertorIcons.AlignRight, stringResource(R.string.fmt_align_right), { controller.setAlign(EdAlign.RIGHT) }, selected = block?.style?.align == EdAlign.RIGHT, enabled = hasSelection, width = 72.dp)
            ToolButton(ConvertorIcons.AlignJustify, stringResource(R.string.fmt_align_justify), { controller.setAlign(EdAlign.JUSTIFY) }, selected = block?.style?.align == EdAlign.JUSTIFY, enabled = hasSelection, width = 78.dp)
            ToolButton(ConvertorIcons.ListBullet, stringResource(R.string.fmt_bullets), { controller.setList(if (block?.style?.list == EdList.BULLET) EdList.NONE else EdList.BULLET) }, selected = block?.style?.list == EdList.BULLET, enabled = hasSelection, width = 76.dp)
            ToolButton(ConvertorIcons.ListNumber, stringResource(R.string.fmt_numbers), { controller.setList(if (block?.style?.list == EdList.NUMBER) EdList.NONE else EdList.NUMBER) }, selected = block?.style?.list == EdList.NUMBER, enabled = hasSelection, width = 80.dp)
            ToolButton(ConvertorIcons.IndentLess, stringResource(R.string.fmt_indent_less), { controller.indent(-18f) }, enabled = hasSelection, width = 76.dp)
            ToolButton(ConvertorIcons.IndentMore, stringResource(R.string.fmt_indent_more), { controller.indent(+18f) }, enabled = hasSelection, width = 76.dp)
        }

        Text(
            stringResource(R.string.docx_text_color),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp),
        )
        ToolStrip {
            TEXT_COLORS.forEach { (argb, labelRes) ->
                ColorDot(
                    color = Color(argb),
                    label = stringResource(labelRes),
                    selected = span?.colorArgb == argb,
                    enabled = hasSelection,
                ) { controller.setColor(argb) }
            }
        }

        Text(
            stringResource(R.string.docx_heading),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp),
        )
        ToolStrip {
            OutlinedButton(
                onClick = { controller.setHeading(null) },
                enabled = hasSelection,
            ) { Text(stringResource(R.string.editor_heading_none)) }
            (1..3).forEach { level ->
                OutlinedButton(
                    onClick = { controller.setHeading(level) },
                    enabled = hasSelection,
                ) { Text(stringResource(R.string.editor_heading_level, level)) }
            }
        }

        if (span != null) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                LabeledSlider(
                    label = stringResource(R.string.editor_font_size),
                    value = span.sizePt,
                    onValueChange = { controller.setSize(it) },
                    valueRange = 6f..48f,
                    valueText = "${span.sizePt.toInt()} pt",
                )
            }
            Box(Modifier.padding(horizontal = 16.dp)) {
                LabeledSlider(
                    label = stringResource(R.string.editor_line_spacing),
                    value = block.style.lineSpacing,
                    onValueChange = { controller.setLineSpacing(it) },
                    valueRange = 0.9f..2.5f,
                    valueText = String.format("%.2f", block.style.lineSpacing),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ColorDot(
    color: Color,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(64.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(26.dp)
                .background(color.copy(alpha = if (enabled) 1f else 0.35f), CircleShape)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                ),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- insert

@Composable
private fun InsertPanel(
    controller: EditorController,
    onPickImage: () -> Unit,
    onInsertTable: () -> Unit,
) {
    PanelScaffold {
        ToolStrip {
            ToolButton(ConvertorIcons.Paragraph, stringResource(R.string.editor_add_paragraph), { controller.addParagraphAfterSelection() }, width = 84.dp)
            ToolButton(ConvertorIcons.Image, stringResource(R.string.editor_insert_image), onPickImage, tint = Brand.image, width = 84.dp)
            ToolButton(ConvertorIcons.Table, stringResource(R.string.editor_insert_table), onInsertTable, width = 84.dp)
            ToolButton(ConvertorIcons.Pages, stringResource(R.string.editor_insert_page_break), { controller.insertPageBreak() }, width = 84.dp)
            ToolButton(
                ConvertorIcons.Paste, stringResource(R.string.paste),
                { controller.pasteAfterSelection() },
                enabled = controller.clipboard != null, width = 84.dp,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

// ---------------------------------------------------------------- find

@Composable
private fun FindPanel(
    controller: EditorController,
    state: FindState,
    onChange: (FindState) -> Unit,
) {
    PanelScaffold {
        Column(
            Modifier.padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { query ->
                    val matches = controller.findAll(query)
                    onChange(state.copy(query = query, matches = matches, current = 0))
                    matches.firstOrNull()?.let { controller.select(it.first) }
                },
                label = { Text(stringResource(R.string.editor_find_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.replacement,
                onValueChange = { onChange(state.copy(replacement = it)) },
                label = { Text(stringResource(R.string.editor_replace_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.matches.isEmpty()) {
                        stringResource(R.string.editor_no_matches)
                    } else {
                        stringResource(
                            R.string.editor_match_counter,
                            state.current + 1,
                            state.matches.size,
                        )
                    },
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        if (state.matches.isEmpty()) return@IconButton
                        val next = (state.current - 1 + state.matches.size) % state.matches.size
                        onChange(state.copy(current = next))
                        controller.select(state.matches[next].first)
                    },
                    enabled = state.matches.isNotEmpty(),
                ) { Icon(ConvertorIcons.ChevronUp, contentDescription = null) }
                IconButton(
                    onClick = {
                        if (state.matches.isEmpty()) return@IconButton
                        val next = (state.current + 1) % state.matches.size
                        onChange(state.copy(current = next))
                        controller.select(state.matches[next].first)
                    },
                    enabled = state.matches.isNotEmpty(),
                ) { Icon(ConvertorIcons.ChevronDown, contentDescription = null) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val match = state.matches.getOrNull(state.current) ?: return@OutlinedButton
                        controller.replaceOne(match.first, match.second, state.query, state.replacement)
                        val refreshed = controller.findAll(state.query)
                        onChange(
                            state.copy(
                                matches = refreshed,
                                current = state.current.coerceAtMost((refreshed.size - 1).coerceAtLeast(0)),
                            ),
                        )
                    },
                    enabled = state.matches.isNotEmpty(),
                ) { Text(stringResource(R.string.editor_replace_here)) }
                Button(
                    onClick = {
                        controller.replaceAll(state.query, state.replacement)
                        onChange(state.copy(matches = controller.findAll(state.query), current = 0))
                    },
                    enabled = state.matches.isNotEmpty(),
                ) { Text(stringResource(R.string.replace_all)) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ---------------------------------------------------------------- more

@Composable
private fun MorePanel(
    controller: EditorController,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomReset: () -> Unit,
    onExportPdf: () -> Unit,
    pageCount: Int,
) {
    PanelScaffold {
        ToolStrip {
            ToolButton(ConvertorIcons.Undo, stringResource(R.string.undo), { controller.undo() }, enabled = controller.canUndo, width = 72.dp)
            ToolButton(ConvertorIcons.Redo, stringResource(R.string.redo), { controller.redo() }, enabled = controller.canRedo, width = 72.dp)
            ToolButton(ConvertorIcons.ChevronUp, stringResource(R.string.editor_zoom_in), onZoomIn, width = 72.dp)
            ToolButton(ConvertorIcons.ChevronDown, stringResource(R.string.editor_zoom_out), onZoomOut, width = 72.dp)
            ToolButton(ConvertorIcons.Pages, stringResource(R.string.editor_fit_width), onZoomReset, width = 72.dp)
            ToolButton(ConvertorIcons.Pdf, stringResource(R.string.docx_export_pdf), onExportPdf, tint = Brand.pdf, width = 84.dp)
        }
        Text(
            stringResource(R.string.editor_page_of, 1, pageCount),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
            stringResource(R.string.works_offline),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        Spacer(Modifier.height(4.dp))
    }
}
