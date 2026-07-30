package com.renamekk.convertor.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.renamekk.convertor.editor.EdFont

/**
 * The document fonts as Compose families.
 *
 * The in-place text field has to use the same faces the canvas and the PDF writer use;
 * otherwise the text visibly jumps the moment editing starts or ends.
 */
@Composable
fun rememberDocumentFontFamily(family: EdFont): FontFamily {
    val assets = LocalContext.current.assets
    return remember(family) {
        when (family) {
            EdFont.SANS -> FontFamily(
                Font("fonts/PTSans-Regular.ttf", assets, FontWeight.Normal, FontStyle.Normal),
                Font("fonts/PTSans-Italic.ttf", assets, FontWeight.Normal, FontStyle.Italic),
                Font("fonts/PTSans-Bold.ttf", assets, FontWeight.Bold, FontStyle.Normal),
                Font("fonts/PTSans-BoldItalic.ttf", assets, FontWeight.Bold, FontStyle.Italic),
            )
            EdFont.SERIF -> FontFamily(
                Font("fonts/PTSerif-Regular.ttf", assets, FontWeight.Normal, FontStyle.Normal),
                Font("fonts/PTSerif-Italic.ttf", assets, FontWeight.Normal, FontStyle.Italic),
                Font("fonts/PTSerif-Bold.ttf", assets, FontWeight.Bold, FontStyle.Normal),
                Font("fonts/PTSerif-BoldItalic.ttf", assets, FontWeight.Bold, FontStyle.Italic),
            )
            EdFont.MONO -> FontFamily(Font("fonts/PTMono-Regular.ttf", assets))
        }
    }
}
