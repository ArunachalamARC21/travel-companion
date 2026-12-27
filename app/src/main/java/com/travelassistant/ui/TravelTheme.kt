package com.travelassistant.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** My green, for the chosen route. */
val Green = Color(0xFF2F6A3B)

/** White, black text and grey secondary text; the dark option turns the same scheme over. */
private fun scheme(dark: Boolean): androidx.compose.material3.ColorScheme {
    val page = if (dark) Color(0xFF111111) else Color.White
    val ink = if (dark) Color.White else Color(0xFF111111)
    val muted = if (dark) Color(0xFFA5A5A8) else Color(0xFF707072)
    val soft = if (dark) Color(0xFF222224) else Color(0xFFF5F5F5)
    val line = if (dark) Color(0xFF343436) else Color(0xFFE5E5E5)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = ink,
        onPrimary = page,
        primaryContainer = soft,
        onPrimaryContainer = ink,
        secondary = ink,
        onSecondary = page,
        secondaryContainer = soft,
        onSecondaryContainer = ink,
        tertiary = muted,
        background = page,
        onBackground = ink,
        surface = page,
        onSurface = ink,
        surfaceVariant = soft,
        onSurfaceVariant = muted,
        surfaceContainerLowest = page,
        surfaceContainerLow = page,
        surfaceContainer = page,
        surfaceContainerHigh = if (dark) soft else page,
        surfaceContainerHighest = soft,
        outline = if (dark) Color(0xFF5A5A5C) else Color(0xFFCACACB),
        outlineVariant = line,
    )
}

@Composable
fun TravelTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme(dark), content = content)
}
