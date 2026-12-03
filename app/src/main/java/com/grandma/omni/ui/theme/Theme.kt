package com.grandma.omni.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Light, high-contrast scheme. Dynamic (wallpaper-based) colour is intentionally NOT used,
// so the app always looks the same and stays readable.
private val OmniColorScheme = lightColorScheme(
    primary = OmniBlue,
    onPrimary = OmniWhite,
    primaryContainer = OmniBlueLight,
    onPrimaryContainer = OmniBlueDark,
    inversePrimary = OmniBlueLight,
    secondary = OmniGreen,
    onSecondary = OmniWhite,
    secondaryContainer = OmniGreenLight,
    onSecondaryContainer = OmniGreenDark,
    tertiary = OmniPurple,
    onTertiary = OmniWhite,
    tertiaryContainer = OmniPurpleLight,
    onTertiaryContainer = OmniPurpleDark,
    background = OmniWhite,
    onBackground = OmniInk,
    surface = OmniWhite,
    onSurface = OmniInk,
    surfaceVariant = OmniGreyBg,
    onSurfaceVariant = OmniInkSoft,
    surfaceTint = OmniBlue,
    inverseSurface = OmniInk,
    inverseOnSurface = OmniWhite,
    error = OmniRed,
    onError = OmniWhite,
    errorContainer = OmniRedLight,
    onErrorContainer = OmniRedDark,
    outline = OmniOutline,
    outlineVariant = OmniOutlineSoft,
    scrim = OmniInk,
    // Neutral greys instead of the default lavender tints used by cards, dialogs and bars.
    surfaceBright = OmniWhite,
    surfaceDim = Color(0xFFDADCE0),
    surfaceContainerLowest = OmniWhite,
    surfaceContainerLow = Color(0xFFF6F7F9),
    surfaceContainer = Color(0xFFF0F2F5),
    surfaceContainerHigh = Color(0xFFEAECF0),
    surfaceContainerHighest = Color(0xFFE3E6EB),
)

@Composable
fun OmniTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OmniColorScheme,
        typography = OmniTypography,
        content = content,
    )
}
