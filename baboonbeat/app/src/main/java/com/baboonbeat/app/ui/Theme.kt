package com.baboonbeat.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Baboon olive-on-dark theme. Dark = kind to OLED battery on long walks. */
private val BaboonColors = darkColorScheme(
    primary = Color(0xFF9ACD32),
    onPrimary = Color(0xFF12140F),
    primaryContainer = Color(0xFF3E4A22),
    onPrimaryContainer = Color(0xFFDCEFB4),
    secondary = Color(0xFF6B8E23),
    onSecondary = Color(0xFF12140F),
    background = Color(0xFF12140F),
    onBackground = Color(0xFFE8EADC),
    surface = Color(0xFF1A1D15),
    onSurface = Color(0xFFE8EADC),
    surfaceVariant = Color(0xFF262B1C),
    onSurfaceVariant = Color(0xFFB9BFA9),
)

@Composable
fun BaboonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = BaboonColors, content = content)
}
