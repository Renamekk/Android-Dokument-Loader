package com.renamekk.convertor.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What the app knows about the screen it is drawing on.
 *
 * Everything adaptive in Convertor is decided from this one object instead of from
 * hard-coded pixel sizes, because the reported problems (buttons on top of each other,
 * clipped captions) all came from layouts that assumed one particular phone. A tall
 * narrow Honor, a short wide phone in landscape and a tablet all end up here with
 * different numbers and get different column counts and paddings.
 */
@Immutable
data class WindowInfo(
    val widthDp: Dp,
    val heightDp: Dp,
    val width: SizeClass,
    val height: SizeClass,
    /** System font scale; > 1 means the user enlarged text and rows need more room. */
    val fontScale: Float,
) {
    enum class SizeClass { COMPACT, MEDIUM, EXPANDED }

    val isLandscape: Boolean get() = widthDp > heightDp

    /** True when the screen is short enough that fixed-height stacks must scroll. */
    val isShort: Boolean get() = heightDp < 620.dp

    val isLargeFont: Boolean get() = fontScale >= 1.2f

    /** Columns for the home-screen tool grid. */
    val toolColumns: Int
        get() = when {
            widthDp >= 900.dp -> 5
            widthDp >= 600.dp -> 4
            // A big system font makes three captions collide on a narrow phone.
            widthDp < 340.dp || isLargeFont -> 2
            else -> 3
        }

    /** Side padding that keeps content off the rounded corners without wasting a tablet. */
    val gutter: Dp
        get() = when (width) {
            SizeClass.COMPACT -> 16.dp
            SizeClass.MEDIUM -> 24.dp
            SizeClass.EXPANDED -> 32.dp
        }

    /** Maximum width a dialog or a reading column should ever take. */
    val contentMaxWidth: Dp get() = if (widthDp > 640.dp) 600.dp else widthDp - 32.dp
}

@Composable
fun rememberWindowInfo(): WindowInfo {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, density.fontScale) {
        val w = configuration.screenWidthDp.dp
        val h = configuration.screenHeightDp.dp
        WindowInfo(
            widthDp = w,
            heightDp = h,
            width = classOf(w),
            height = classOf(h),
            fontScale = density.fontScale,
        )
    }
}

private fun classOf(size: Dp): WindowInfo.SizeClass = when {
    size < 600.dp -> WindowInfo.SizeClass.COMPACT
    size < 840.dp -> WindowInfo.SizeClass.MEDIUM
    else -> WindowInfo.SizeClass.EXPANDED
}
