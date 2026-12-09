package com.chillplus.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand blue used for the app icon and logo tile. */
val BrandBlue = Color(0xFF0A6EA8)

/** Window background; matches `window_background` in res/values/themes.xml. */
val Night = Color(0xFF0F1418)

// The app is always dark, whatever the phone's system theme is.
private val Colors = darkColorScheme(
    primary = Color(0xFF8BCEFF),
    onPrimary = Color(0xFF00344C),
    primaryContainer = Color(0xFF004C6C),
    onPrimaryContainer = Color(0xFFC8E6FF),
    secondary = Color(0xFFB6C9D8),
    onSecondary = Color(0xFF21323E),
    secondaryContainer = Color(0xFF374955),
    onSecondaryContainer = Color(0xFFD2E5F5),
    background = Night,
    onBackground = Color(0xFFDFE3E8),
    surface = Night,
    onSurface = Color(0xFFDFE3E8),
    surfaceVariant = Color(0xFF41484D),
    onSurfaceVariant = Color(0xFFC1C7CE),
    surfaceContainerLow = Color(0xFF171C20),
    surfaceContainer = Color(0xFF1B2024),
    surfaceContainerHigh = Color(0xFF252B2F),
    surfaceContainerHighest = Color(0xFF2F363A),
    outline = Color(0xFF8B9198),
    outlineVariant = Color(0xFF41484D),
)

@Composable
fun ChillTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
