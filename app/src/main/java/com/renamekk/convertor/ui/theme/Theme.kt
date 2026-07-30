package com.renamekk.convertor.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Colours are chosen for contrast rather than saturation: the light scheme keeps body text
 * near 15:1 against the surface and the dark scheme avoids pure black so page edges stay
 * visible against the document canvas.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF1B5E9C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E4F7),
    onPrimaryContainer = Color(0xFF001D34),
    secondary = Color(0xFF50606E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7F2),
    onSecondaryContainer = Color(0xFF0C1D29),
    tertiary = Color(0xFF8A5100),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDDB6),
    onTertiaryContainer = Color(0xFF2C1700),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF2F5F9),
    onBackground = Color(0xFF191C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191C1E),
    surfaceVariant = Color(0xFFE6EBF1),
    onSurfaceVariant = Color(0xFF41474D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF2F5F9),
    surfaceContainerHigh = Color(0xFFEBEFF5),
    surfaceContainerHighest = Color(0xFFE4EAF1),
    outline = Color(0xFF71787E),
    outlineVariant = Color(0xFFC6CDD4),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA0C9EE),
    onPrimary = Color(0xFF003355),
    primaryContainer = Color(0xFF004A78),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFB7C9D9),
    onSecondary = Color(0xFF22323F),
    secondaryContainer = Color(0xFF384956),
    onSecondaryContainer = Color(0xFFD3E4F5),
    tertiary = Color(0xFFFFB870),
    onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF6A3B00),
    onTertiaryContainer = Color(0xFFFFDDB6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF101317),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF191C20),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF3A4047),
    onSurfaceVariant = Color(0xFFC1C7CE),
    surfaceContainerLowest = Color(0xFF0B0E11),
    surfaceContainerLow = Color(0xFF15181C),
    surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF272A2F),
    surfaceContainerHighest = Color(0xFF32353A),
    outline = Color(0xFF8B9198),
    outlineVariant = Color(0xFF41474D),
)

/**
 * Category colours. Each document kind owns one hue everywhere in the app — the card on
 * the home screen, the badge in the recents list and the accent inside its editor — so
 * "red means PDF" is learned once and then always true.
 */
@Immutable
data class ConvertorColors(
    /** PDF — red. */
    val pdf: Color,
    val pdfSoft: Color,
    /** DOCX — blue. */
    val docx: Color,
    val docxSoft: Color,
    /** Scanner — violet with an amber accent. */
    val scan: Color,
    val scanSoft: Color,
    val scanAccent: Color,
    /** Images — light blue. */
    val image: Color,
    val imageSoft: Color,
    /** Extra tools — amber. */
    val tool: Color,
    val toolSoft: Color,
    /** Destructive actions. */
    val danger: Color,
    val dangerSoft: Color,
    /** Page paper inside the editor, always light so documents look like documents. */
    val paper: Color,
    val paperEdge: Color,
    /** Canvas behind the pages. */
    val canvas: Color,
    /** Selected text block frame. */
    val selection: Color,
)

private val LightBrand = ConvertorColors(
    pdf = Color(0xFFD32F2F), pdfSoft = Color(0xFFFDE7E7),
    docx = Color(0xFF1565C0), docxSoft = Color(0xFFE3F0FD),
    scan = Color(0xFF6A3FBF), scanSoft = Color(0xFFEEE7FC), scanAccent = Color(0xFFFFA000),
    image = Color(0xFF0288D1), imageSoft = Color(0xFFE1F4FD),
    tool = Color(0xFFEF6C00), toolSoft = Color(0xFFFFF1E2),
    danger = Color(0xFFC62828), dangerSoft = Color(0xFFFDE7E7),
    paper = Color(0xFFFFFFFF), paperEdge = Color(0xFFD5DBE2),
    canvas = Color(0xFFE7EBF0),
    selection = Color(0xFF1565C0),
)

private val DarkBrand = ConvertorColors(
    pdf = Color(0xFFFF6B6B), pdfSoft = Color(0xFF3A1E1E),
    docx = Color(0xFF64B5F6), docxSoft = Color(0xFF152A3D),
    scan = Color(0xFFB79CF5), scanSoft = Color(0xFF261C3D), scanAccent = Color(0xFFFFC046),
    image = Color(0xFF4FC3F7), imageSoft = Color(0xFF12303C),
    tool = Color(0xFFFFA451), toolSoft = Color(0xFF3A2513),
    danger = Color(0xFFFF6B6B), dangerSoft = Color(0xFF3A1E1E),
    // Pages stay white even at night; a "dark mode" page is the reading mode, not the theme.
    paper = Color(0xFFFFFFFF), paperEdge = Color(0xFF4A5058),
    canvas = Color(0xFF0D1013),
    selection = Color(0xFF64B5F6),
)

val LocalConvertorColors = staticCompositionLocalOf { LightBrand }

/** Shorthand: `Brand.pdf` inside any composable under [ConvertorTheme]. */
val Brand: ConvertorColors
    @Composable get() = LocalConvertorColors.current

/**
 * Slightly larger body text than the Material default; these documents are read closely.
 * Line heights are set explicitly so a 1.5× system font scale grows the text without
 * letting neighbouring lines collide.
 */
private val AppTypography = Typography().let { base ->
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
        labelLarge = base.labelLarge.copy(fontSize = 14.sp, lineHeight = 18.sp),
        labelMedium = base.labelMedium.copy(lineHeight = 16.sp),
        labelSmall = base.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
    )
}

/** Generous corner radii; the app is built out of white cards on a tinted canvas. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

@Composable
fun ConvertorTheme(
    choice: ThemeChoice = ThemeChoice.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (choice) {
        ThemeChoice.SYSTEM -> isSystemInDarkTheme()
        ThemeChoice.LIGHT -> false
        ThemeChoice.DARK -> true
    }
    // The static brand palette is used on every API level: Convertor's identity
    // (blue/dark-blue with an amber accent) must not be repainted by Material You.
    val colors = if (dark) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(
        LocalConvertorColors provides if (dark) DarkBrand else LightBrand,
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
