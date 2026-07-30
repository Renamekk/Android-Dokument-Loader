package com.renamekk.convertor.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.unit.dp

/**
 * Convertor's own icon set.
 *
 * Every glyph is drawn on the same 24×24 grid with the same 1.8 unit stroke and round
 * caps and joins, so the whole app reads as one family instead of a mix of borrowed
 * sets. Icons carry no colour of their own: `Icon(tint = …)` recolours them, which is
 * what lets the same shape appear in the PDF red, the DOCX blue or a neutral grey
 * without shipping three copies.
 *
 * They are built in code rather than as XML drawables because that keeps the geometry
 * next to the comments explaining it and avoids 50 tiny resource files.
 */
object ConvertorIcons {

    // ---------------------------------------------------------------- documents

    /** A sheet of paper with a folded corner — the base shape of every format icon. */
    val Document: ImageVector = icon("Document") {
        stroke { sheet() }
    }

    val Pdf: ImageVector = icon("Pdf") {
        stroke { sheet() }
        // "P" with a bowl, the universally read mark for PDF.
        stroke {
            moveTo(9f, 12f); lineTo(9f, 18f)
            moveTo(9f, 12f); lineTo(12f, 12f)
            arcTo(1.6f, 1.6f, 0f, false, true, 12f, 15.2f)
            lineTo(9f, 15.2f)
        }
    }

    val Docx: ImageVector = icon("Docx") {
        stroke { sheet() }
        // "W" for Word.
        stroke {
            moveTo(8f, 12.4f); lineTo(9.6f, 18f); lineTo(11.5f, 14.2f)
            lineTo(13.4f, 18f); lineTo(15f, 12.4f)
        }
    }

    val Txt: ImageVector = icon("Txt") {
        stroke { sheet() }
        stroke {
            moveTo(8.5f, 13f); lineTo(14.5f, 13f)
            moveTo(11.5f, 13f); lineTo(11.5f, 18f)
        }
    }

    /** Stack of pages — used for "pages" / page manager. */
    val Pages: ImageVector = icon("Pages") {
        stroke { roundRect(3f, 6f, 14f, 21f, 1.8f) }
        stroke {
            moveTo(7f, 3f); lineTo(19f, 3f)
            arcTo(1.8f, 1.8f, 0f, false, true, 21f, 4.8f)
            lineTo(21f, 17f)
        }
    }

    // ---------------------------------------------------------------- scanner

    /** Viewfinder corners around a document — the scanner mark. */
    val Scanner: ImageVector = icon("Scanner") {
        stroke {
            moveTo(3f, 8f); lineTo(3f, 4.8f)
            arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 3f)
            lineTo(8f, 3f)
            moveTo(16f, 3f); lineTo(19.2f, 3f)
            arcTo(1.8f, 1.8f, 0f, false, true, 21f, 4.8f)
            lineTo(21f, 8f)
            moveTo(21f, 16f); lineTo(21f, 19.2f)
            arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 21f)
            lineTo(16f, 21f)
            moveTo(8f, 21f); lineTo(4.8f, 21f)
            arcTo(1.8f, 1.8f, 0f, false, true, 3f, 19.2f)
            lineTo(3f, 16f)
        }
        stroke {
            moveTo(7.5f, 9.5f); lineTo(16.5f, 9.5f)
            moveTo(7.5f, 12f); lineTo(16.5f, 12f)
            moveTo(7.5f, 14.5f); lineTo(13f, 14.5f)
        }
    }

    val Camera: ImageVector = icon("Camera") {
        stroke {
            moveTo(4.8f, 7.5f); lineTo(8f, 7.5f); lineTo(9.6f, 5f); lineTo(14.4f, 5f)
            lineTo(16f, 7.5f); lineTo(19.2f, 7.5f)
            arcTo(1.8f, 1.8f, 0f, false, true, 21f, 9.3f)
            lineTo(21f, 17.2f)
            arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 19f)
            lineTo(4.8f, 19f)
            arcTo(1.8f, 1.8f, 0f, false, true, 3f, 17.2f)
            lineTo(3f, 9.3f)
            arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 7.5f)
            close()
        }
        stroke { circle(12f, 13f, 3.4f) }
    }

    val Gallery: ImageVector = icon("Gallery") {
        stroke { roundRect(3f, 4.5f, 21f, 19.5f, 2f) }
        stroke {
            moveTo(3.4f, 16.5f); lineTo(8.5f, 11.4f); lineTo(13f, 15.9f)
            lineTo(15.8f, 13.1f); lineTo(20.6f, 17.9f)
        }
        fill { circle(8.6f, 8.9f, 1.5f) }
    }

    val FlashOn: ImageVector = icon("FlashOn") {
        stroke { moveTo(13.5f, 2.5f); lineTo(6f, 13.2f); lineTo(11.4f, 13.2f); lineTo(10.5f, 21.5f); lineTo(18f, 10.8f); lineTo(12.6f, 10.8f); close() }
    }

    val FlashOff: ImageVector = icon("FlashOff") {
        stroke { moveTo(13.5f, 2.5f); lineTo(6f, 13.2f); lineTo(11.4f, 13.2f); lineTo(10.5f, 21.5f); lineTo(18f, 10.8f); lineTo(12.6f, 10.8f); close() }
        stroke { moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f) }
    }

    /** Wand with sparkles: "do it automatically". */
    val Auto: ImageVector = icon("Auto") {
        stroke { moveTo(4f, 20f); lineTo(14.5f, 9.5f) }
        stroke { moveTo(13f, 8f); lineTo(16f, 11f) }
        stroke {
            moveTo(17.5f, 3f); lineTo(18.4f, 5.6f); lineTo(21f, 6.5f); lineTo(18.4f, 7.4f)
            lineTo(17.5f, 10f); lineTo(16.6f, 7.4f); lineTo(14f, 6.5f); lineTo(16.6f, 5.6f); close()
        }
    }

    val Crop: ImageVector = icon("Crop") {
        stroke {
            moveTo(6.5f, 2.5f); lineTo(6.5f, 17.5f); lineTo(21.5f, 17.5f)
            moveTo(2.5f, 6.5f); lineTo(17.5f, 6.5f); lineTo(17.5f, 21.5f)
        }
    }

    val Rotate: ImageVector = icon("Rotate") {
        stroke {
            moveTo(20f, 7.5f); lineTo(20f, 12.5f); lineTo(15f, 12.5f)
        }
        stroke {
            moveTo(19.2f, 12.2f)
            arcTo(7.6f, 7.6f, 0f, true, true, 17.4f, 7.2f)
            lineTo(20f, 9.6f)
        }
    }

    /** Three sliders — image adjustments / filters. */
    val Sliders: ImageVector = icon("Sliders") {
        stroke {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(4f, 17f); lineTo(20f, 17f)
        }
        fill {
            circle(9f, 7f, 2.1f)
            circle(15.5f, 12f, 2.1f)
            circle(7.5f, 17f, 2.1f)
        }
    }

    // ---------------------------------------------------------------- actions

    val Convert: ImageVector = icon("Convert") {
        stroke {
            moveTo(3.5f, 8.5f); lineTo(17f, 8.5f)
            moveTo(13.5f, 5f); lineTo(17f, 8.5f); lineTo(13.5f, 12f)
            moveTo(20.5f, 15.5f); lineTo(7f, 15.5f)
            moveTo(10.5f, 12f); lineTo(7f, 15.5f); lineTo(10.5f, 19f)
        }
    }

    val FolderOpen: ImageVector = icon("FolderOpen") {
        stroke {
            moveTo(3f, 18.5f); lineTo(3f, 6f)
            arcTo(1.6f, 1.6f, 0f, false, true, 4.6f, 4.4f)
            lineTo(9f, 4.4f); lineTo(11.2f, 7f); lineTo(17.6f, 7f)
            arcTo(1.6f, 1.6f, 0f, false, true, 19.2f, 8.6f)
            lineTo(19.2f, 10f)
        }
        stroke {
            moveTo(3f, 18.5f); lineTo(5.9f, 11.4f)
            arcTo(1.6f, 1.6f, 0f, false, true, 7.4f, 10.4f)
            lineTo(21f, 10.4f); lineTo(18.1f, 17.5f)
            arcTo(1.6f, 1.6f, 0f, false, true, 16.6f, 18.5f)
            close()
        }
    }

    val Plus: ImageVector = icon("Plus") {
        stroke { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    }

    val Close: ImageVector = icon("Close") {
        stroke { moveTo(5.5f, 5.5f); lineTo(18.5f, 18.5f); moveTo(18.5f, 5.5f); lineTo(5.5f, 18.5f) }
    }

    val Check: ImageVector = icon("Check") {
        stroke { moveTo(4.5f, 12.5f); lineTo(9.8f, 18f); lineTo(19.5f, 6.5f) }
    }

    val Back: ImageVector = icon("Back") {
        stroke { moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) }
    }

    val ChevronLeft: ImageVector = icon("ChevronLeft") { stroke { moveTo(15f, 5f); lineTo(8.5f, 12f); lineTo(15f, 19f) } }
    val ChevronRight: ImageVector = icon("ChevronRight") { stroke { moveTo(9f, 5f); lineTo(15.5f, 12f); lineTo(9f, 19f) } }
    val ChevronUp: ImageVector = icon("ChevronUp") { stroke { moveTo(5f, 15f); lineTo(12f, 8.5f); lineTo(19f, 15f) } }
    val ChevronDown: ImageVector = icon("ChevronDown") { stroke { moveTo(5f, 9f); lineTo(12f, 15.5f); lineTo(19f, 9f) } }

    val More: ImageVector = icon("More") {
        fill { circle(5.2f, 12f, 1.7f); circle(12f, 12f, 1.7f); circle(18.8f, 12f, 1.7f) }
    }

    val Trash: ImageVector = icon("Trash") {
        stroke {
            moveTo(4f, 6.5f); lineTo(20f, 6.5f)
            moveTo(9.5f, 6.5f); lineTo(9.5f, 4.6f)
            arcTo(1.2f, 1.2f, 0f, false, true, 10.7f, 3.4f)
            lineTo(13.3f, 3.4f)
            arcTo(1.2f, 1.2f, 0f, false, true, 14.5f, 4.6f)
            lineTo(14.5f, 6.5f)
        }
        stroke {
            moveTo(6.3f, 6.5f); lineTo(7.2f, 19.4f)
            arcTo(1.6f, 1.6f, 0f, false, false, 8.8f, 20.9f)
            lineTo(15.2f, 20.9f)
            arcTo(1.6f, 1.6f, 0f, false, false, 16.8f, 19.4f)
            lineTo(17.7f, 6.5f)
        }
        stroke { moveTo(10.4f, 10f); lineTo(10.7f, 17.4f); moveTo(13.6f, 10f); lineTo(13.3f, 17.4f) }
    }

    val Share: ImageVector = icon("Share") {
        stroke { circle(18f, 5.5f, 2.6f); circle(6f, 12f, 2.6f); circle(18f, 18.5f, 2.6f) }
        stroke { moveTo(8.3f, 10.8f); lineTo(15.7f, 6.7f); moveTo(8.3f, 13.2f); lineTo(15.7f, 17.3f) }
    }

    val Save: ImageVector = icon("Save") {
        stroke {
            moveTo(4.8f, 3.5f); lineTo(16f, 3.5f); lineTo(20.5f, 8f); lineTo(20.5f, 19.2f)
            arcTo(1.8f, 1.8f, 0f, false, true, 18.7f, 21f)
            lineTo(5.3f, 21f)
            arcTo(1.8f, 1.8f, 0f, false, true, 3.5f, 19.2f)
            lineTo(3.5f, 5.3f)
            arcTo(1.8f, 1.8f, 0f, false, true, 5.3f, 3.5f)
            close()
        }
        stroke { moveTo(7.5f, 3.5f); lineTo(7.5f, 9f); lineTo(15f, 9f); lineTo(15f, 3.5f) }
        stroke { roundRect(7.5f, 13f, 16.5f, 21f, 1f) }
    }

    val SaveAs: ImageVector = icon("SaveAs") {
        stroke {
            moveTo(4.8f, 3.5f); lineTo(14f, 3.5f); lineTo(18f, 7.5f); lineTo(18f, 11f)
            moveTo(3.5f, 6f); lineTo(3.5f, 19.2f)
            arcTo(1.8f, 1.8f, 0f, false, false, 5.3f, 21f)
            lineTo(11f, 21f)
        }
        stroke { moveTo(21f, 13.2f); lineTo(13.6f, 20.6f); lineTo(10.5f, 21.4f); lineTo(11.3f, 18.3f); lineTo(18.7f, 10.9f); close() }
    }

    val Print: ImageVector = icon("Print") {
        stroke { moveTo(7f, 8f); lineTo(7f, 3.5f); lineTo(17f, 3.5f); lineTo(17f, 8f) }
        stroke {
            moveTo(7f, 17.5f); lineTo(5f, 17.5f)
            arcTo(1.8f, 1.8f, 0f, false, true, 3.2f, 15.7f)
            lineTo(3.2f, 9.8f)
            arcTo(1.8f, 1.8f, 0f, false, true, 5f, 8f)
            lineTo(19f, 8f)
            arcTo(1.8f, 1.8f, 0f, false, true, 20.8f, 9.8f)
            lineTo(20.8f, 15.7f)
            arcTo(1.8f, 1.8f, 0f, false, true, 19f, 17.5f)
            lineTo(17f, 17.5f)
        }
        stroke { roundRect(7f, 14f, 17f, 21f, 1f) }
    }

    val Info: ImageVector = icon("Info") {
        stroke { circle(12f, 12f, 8.8f) }
        stroke { moveTo(12f, 11f); lineTo(12f, 16.5f) }
        fill { circle(12f, 7.8f, 1.15f) }
    }

    val Warning: ImageVector = icon("Warning") {
        stroke {
            moveTo(12f, 3.4f); lineTo(21.4f, 19.6f)
            arcTo(1.5f, 1.5f, 0f, false, true, 20.1f, 21.8f)
            lineTo(3.9f, 21.8f)
            arcTo(1.5f, 1.5f, 0f, false, true, 2.6f, 19.6f)
            close()
        }
        stroke { moveTo(12f, 9.5f); lineTo(12f, 14.5f) }
        fill { circle(12f, 18f, 1.15f) }
    }

    val Eye: ImageVector = icon("Eye") {
        stroke {
            moveTo(1.8f, 12f)
            curveTo(4.6f, 7f, 8.2f, 4.6f, 12f, 4.6f)
            curveTo(15.8f, 4.6f, 19.4f, 7f, 22.2f, 12f)
            curveTo(19.4f, 17f, 15.8f, 19.4f, 12f, 19.4f)
            curveTo(8.2f, 19.4f, 4.6f, 17f, 1.8f, 12f)
            close()
        }
        stroke { circle(12f, 12f, 3.4f) }
    }

    val Edit: ImageVector = icon("Edit") {
        stroke {
            moveTo(4f, 20f); lineTo(4.9f, 16.2f); lineTo(16.4f, 4.7f)
            arcTo(1.9f, 1.9f, 0f, false, true, 19.1f, 4.7f)
            lineTo(19.3f, 4.9f)
            arcTo(1.9f, 1.9f, 0f, false, true, 19.3f, 7.6f)
            lineTo(7.8f, 19.1f)
            close()
        }
        stroke { moveTo(15f, 6.2f); lineTo(17.8f, 9f) }
    }

    val Undo: ImageVector = icon("Undo") {
        stroke { moveTo(4f, 9.5f); lineTo(9f, 9.5f); moveTo(4f, 9.5f); lineTo(4f, 4.5f) }
        stroke {
            moveTo(4.6f, 9.4f)
            arcTo(7.8f, 7.8f, 0f, true, true, 6.4f, 16.8f)
        }
    }

    val Redo: ImageVector = icon("Redo") {
        stroke { moveTo(20f, 9.5f); lineTo(15f, 9.5f); moveTo(20f, 9.5f); lineTo(20f, 4.5f) }
        stroke {
            moveTo(19.4f, 9.4f)
            arcTo(7.8f, 7.8f, 0f, true, false, 17.6f, 16.8f)
        }
    }

    val Search: ImageVector = icon("Search") {
        stroke { circle(10.8f, 10.8f, 6.4f) }
        stroke { moveTo(15.5f, 15.5f); lineTo(20.5f, 20.5f) }
    }

    val Replace: ImageVector = icon("Replace") {
        stroke {
            moveTo(3.5f, 7.5f); lineTo(13.5f, 7.5f)
            moveTo(10.5f, 4.5f); lineTo(13.5f, 7.5f); lineTo(10.5f, 10.5f)
            moveTo(20.5f, 16.5f); lineTo(10.5f, 16.5f)
            moveTo(13.5f, 13.5f); lineTo(10.5f, 16.5f); lineTo(13.5f, 19.5f)
        }
    }

    val Copy: ImageVector = icon("Copy") {
        stroke { roundRect(8.5f, 8.5f, 20.5f, 21f, 2f) }
        stroke {
            moveTo(15.5f, 5.5f); lineTo(15.5f, 4.8f)
            arcTo(1.8f, 1.8f, 0f, false, false, 13.7f, 3f)
            lineTo(5.3f, 3f)
            arcTo(1.8f, 1.8f, 0f, false, false, 3.5f, 4.8f)
            lineTo(3.5f, 15.2f)
            arcTo(1.8f, 1.8f, 0f, false, false, 5.3f, 17f)
            lineTo(6f, 17f)
        }
    }

    val Cut: ImageVector = icon("Cut") {
        stroke { circle(6.4f, 18f, 2.8f); circle(17.6f, 18f, 2.8f) }
        stroke { moveTo(8.2f, 15.8f); lineTo(18.4f, 3.5f); moveTo(15.8f, 15.8f); lineTo(5.6f, 3.5f) }
    }

    val Paste: ImageVector = icon("Paste") {
        stroke {
            moveTo(9f, 4.5f); lineTo(6.3f, 4.5f)
            arcTo(1.8f, 1.8f, 0f, false, false, 4.5f, 6.3f)
            lineTo(4.5f, 19.2f)
            arcTo(1.8f, 1.8f, 0f, false, false, 6.3f, 21f)
            lineTo(17.7f, 21f)
            arcTo(1.8f, 1.8f, 0f, false, false, 19.5f, 19.2f)
            lineTo(19.5f, 6.3f)
            arcTo(1.8f, 1.8f, 0f, false, false, 17.7f, 4.5f)
            lineTo(15f, 4.5f)
        }
        stroke { roundRect(8.6f, 2.5f, 15.4f, 6.6f, 1.2f) }
    }

    // ---------------------------------------------------------------- text tools

    /** Big/small "T" — the text tool. */
    val Text: ImageVector = icon("Text") {
        stroke { moveTo(3.5f, 6f); lineTo(13.5f, 6f); moveTo(8.5f, 6f); lineTo(8.5f, 19f) }
        stroke { moveTo(14.5f, 12f); lineTo(21f, 12f); moveTo(17.75f, 12f); lineTo(17.75f, 19f) }
    }

    val Bold: ImageVector = icon("Bold") {
        stroke {
            moveTo(7f, 4.5f); lineTo(7f, 19.5f); lineTo(14.2f, 19.5f)
            arcTo(4.1f, 4.1f, 0f, false, false, 14.2f, 11.3f)
            lineTo(7f, 11.3f); lineTo(13.2f, 11.3f)
            arcTo(3.4f, 3.4f, 0f, false, false, 13.2f, 4.5f)
            close()
        }
    }

    val Italic: ImageVector = icon("Italic") {
        stroke { moveTo(9.5f, 4.5f); lineTo(18f, 4.5f); moveTo(6f, 19.5f); lineTo(14.5f, 19.5f); moveTo(14f, 4.5f); lineTo(10f, 19.5f) }
    }

    val Underline: ImageVector = icon("Underline") {
        stroke { moveTo(6.5f, 4f); lineTo(6.5f, 11.5f); arcTo(5.5f, 5.5f, 0f, false, false, 17.5f, 11.5f); lineTo(17.5f, 4f) }
        stroke { moveTo(5f, 20.5f); lineTo(19f, 20.5f) }
    }

    val Strikethrough: ImageVector = icon("Strikethrough") {
        stroke { moveTo(4f, 12f); lineTo(20f, 12f) }
        stroke {
            moveTo(7f, 7.6f)
            arcTo(4.2f, 4.2f, 0f, false, true, 16.4f, 6.6f)
            moveTo(7.4f, 15.4f)
            arcTo(4.4f, 4.4f, 0f, false, false, 16.8f, 16.8f)
        }
    }

    val FontSizeUp: ImageVector = icon("FontSizeUp") {
        stroke { moveTo(2.5f, 19f); lineTo(8.5f, 5f); lineTo(14.5f, 19f); moveTo(5f, 14.5f); lineTo(12f, 14.5f) }
        stroke { moveTo(18.5f, 6f); lineTo(18.5f, 13f); moveTo(15f, 9.5f); lineTo(22f, 9.5f) }
    }

    val FontSizeDown: ImageVector = icon("FontSizeDown") {
        stroke { moveTo(2.5f, 19f); lineTo(8.5f, 5f); lineTo(14.5f, 19f); moveTo(5f, 14.5f); lineTo(12f, 14.5f) }
        stroke { moveTo(15f, 9.5f); lineTo(22f, 9.5f) }
    }

    val TextColor: ImageVector = icon("TextColor") {
        stroke { moveTo(4f, 15.5f); lineTo(9.5f, 3.5f); lineTo(15f, 15.5f); moveTo(6.3f, 11.5f); lineTo(12.7f, 11.5f) }
        fill { roundRect(3.5f, 18.5f, 20.5f, 21.5f, 1f) }
    }

    val AlignLeft: ImageVector = icon("AlignLeft") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(4f, 10.5f); lineTo(14f, 10.5f)
            moveTo(4f, 15.5f); lineTo(20f, 15.5f)
            moveTo(4f, 20.5f); lineTo(14f, 20.5f)
        }
    }

    val AlignCenter: ImageVector = icon("AlignCenter") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(7f, 10.5f); lineTo(17f, 10.5f)
            moveTo(4f, 15.5f); lineTo(20f, 15.5f)
            moveTo(7f, 20.5f); lineTo(17f, 20.5f)
        }
    }

    val AlignRight: ImageVector = icon("AlignRight") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(10f, 10.5f); lineTo(20f, 10.5f)
            moveTo(4f, 15.5f); lineTo(20f, 15.5f)
            moveTo(10f, 20.5f); lineTo(20f, 20.5f)
        }
    }

    val AlignJustify: ImageVector = icon("AlignJustify") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(4f, 10.5f); lineTo(20f, 10.5f)
            moveTo(4f, 15.5f); lineTo(20f, 15.5f)
            moveTo(4f, 20.5f); lineTo(20f, 20.5f)
        }
    }

    val ListBullet: ImageVector = icon("ListBullet") {
        fill { circle(4.6f, 6.5f, 1.6f); circle(4.6f, 12f, 1.6f); circle(4.6f, 17.5f, 1.6f) }
        stroke {
            moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f)
            moveTo(9.5f, 12f); lineTo(20.5f, 12f)
            moveTo(9.5f, 17.5f); lineTo(20.5f, 17.5f)
        }
    }

    val ListNumber: ImageVector = icon("ListNumber") {
        stroke {
            moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f)
            moveTo(9.5f, 12f); lineTo(20.5f, 12f)
            moveTo(9.5f, 17.5f); lineTo(20.5f, 17.5f)
        }
        stroke {
            // 1
            moveTo(2.6f, 4.6f); lineTo(4f, 3.9f); lineTo(4f, 8.4f)
            // 2
            moveTo(2.6f, 10.4f); arcTo(1.3f, 1.3f, 0f, false, true, 5f, 11.2f)
            curveTo(5f, 12.4f, 2.6f, 12.8f, 2.6f, 13.9f); lineTo(5.1f, 13.9f)
            // 3
            moveTo(2.7f, 16f); lineTo(5f, 16f); lineTo(3.5f, 17.7f)
            arcTo(1.35f, 1.35f, 0f, true, true, 2.7f, 19.9f)
        }
    }

    val IndentMore: ImageVector = icon("IndentMore") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(10f, 10.5f); lineTo(20f, 10.5f)
            moveTo(10f, 15.5f); lineTo(20f, 15.5f)
            moveTo(4f, 20.5f); lineTo(20f, 20.5f)
        }
        stroke { moveTo(3.5f, 9.5f); lineTo(6.5f, 13f); lineTo(3.5f, 16.5f) }
    }

    val IndentLess: ImageVector = icon("IndentLess") {
        stroke {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(10f, 10.5f); lineTo(20f, 10.5f)
            moveTo(10f, 15.5f); lineTo(20f, 15.5f)
            moveTo(4f, 20.5f); lineTo(20f, 20.5f)
        }
        stroke { moveTo(6.5f, 9.5f); lineTo(3.5f, 13f); lineTo(6.5f, 16.5f) }
    }

    val Heading: ImageVector = icon("Heading") {
        stroke {
            moveTo(4f, 4.5f); lineTo(4f, 19.5f)
            moveTo(13f, 4.5f); lineTo(13f, 19.5f)
            moveTo(4f, 12f); lineTo(13f, 12f)
        }
        stroke { moveTo(16.5f, 9f); lineTo(19f, 7.5f); lineTo(19f, 19.5f) }
    }

    val Table: ImageVector = icon("Table") {
        stroke { roundRect(3f, 4.5f, 21f, 19.5f, 1.8f) }
        stroke {
            moveTo(3f, 9.5f); lineTo(21f, 9.5f)
            moveTo(3f, 14.5f); lineTo(21f, 14.5f)
            moveTo(9f, 4.5f); lineTo(9f, 19.5f)
            moveTo(15f, 4.5f); lineTo(15f, 19.5f)
        }
    }

    val Image: ImageVector = icon("Image") {
        stroke { roundRect(3f, 4.5f, 21f, 19.5f, 2f) }
        stroke { moveTo(3.4f, 16.5f); lineTo(8.5f, 11.4f); lineTo(13f, 15.9f); lineTo(15.8f, 13.1f); lineTo(20.6f, 17.9f) }
        fill { circle(8.6f, 8.9f, 1.5f) }
    }

    /** A paragraph mark — used for "text block" operations. */
    val Paragraph: ImageVector = icon("Paragraph") {
        stroke {
            moveTo(17f, 4.5f); lineTo(17f, 20f)
            moveTo(12.5f, 4.5f); lineTo(12.5f, 20f)
            moveTo(17f, 4.5f); lineTo(9.5f, 4.5f)
            arcTo(4.6f, 4.6f, 0f, false, false, 9.5f, 13.7f)
            lineTo(12.5f, 13.7f)
        }
    }

    val Settings: ImageVector = icon("Settings") {
        stroke { circle(12f, 12f, 3.2f) }
        stroke {
            moveTo(12f, 2.6f); lineTo(13.2f, 5.6f)
            moveTo(12f, 21.4f); lineTo(10.8f, 18.4f)
            moveTo(2.6f, 12f); lineTo(5.6f, 10.8f)
            moveTo(21.4f, 12f); lineTo(18.4f, 13.2f)
            moveTo(5.4f, 5.4f); lineTo(7.6f, 7.6f)
            moveTo(18.6f, 18.6f); lineTo(16.4f, 16.4f)
            moveTo(18.6f, 5.4f); lineTo(16.4f, 7.6f)
            moveTo(5.4f, 18.6f); lineTo(7.6f, 16.4f)
        }
    }

    // ---------------------------------------------------------------- builder

    private fun icon(name: String, spec: Spec.() -> Unit): ImageVector {
        val s = Spec().apply(spec)
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        s.fills.forEach { builder.addPath(pathData = it, fill = SolidColor(Color.Black)) }
        s.strokes.forEach {
            builder.addPath(
                pathData = it,
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    private const val STROKE = 1.7f

    private class Spec {
        val strokes = ArrayList<List<PathNode>>()
        val fills = ArrayList<List<PathNode>>()
        fun stroke(block: PathBuilder.() -> Unit) { strokes += PathData(block) }
        fun fill(block: PathBuilder.() -> Unit) { fills += PathData(block) }
    }
}

// ---------------------------------------------------------------- path helpers

private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float) {
    moveTo(l + rad, t)
    lineTo(r - rad, t)
    arcTo(rad, rad, 0f, false, true, r, t + rad)
    lineTo(r, b - rad)
    arcTo(rad, rad, 0f, false, true, r - rad, b)
    lineTo(l + rad, b)
    arcTo(rad, rad, 0f, false, true, l, b - rad)
    lineTo(l, t + rad)
    arcTo(rad, rad, 0f, false, true, l + rad, t)
    close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, true, cx + r, cy)
    arcTo(r, r, 0f, true, true, cx - r, cy)
    close()
}

/** The shared sheet-of-paper outline with a folded top-right corner. */
private fun PathBuilder.sheet() {
    moveTo(6.2f, 2.6f)
    lineTo(14f, 2.6f)
    lineTo(19.4f, 8f)
    lineTo(19.4f, 19.6f)
    arcTo(1.8f, 1.8f, 0f, false, true, 17.6f, 21.4f)
    lineTo(6.2f, 21.4f)
    arcTo(1.8f, 1.8f, 0f, false, true, 4.4f, 19.6f)
    lineTo(4.4f, 4.4f)
    arcTo(1.8f, 1.8f, 0f, false, true, 6.2f, 2.6f)
    close()
    moveTo(14f, 2.6f)
    lineTo(14f, 8f)
    lineTo(19.4f, 8f)
}
