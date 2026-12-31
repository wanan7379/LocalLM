package io.locallm.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF5AD1A3),
    onPrimary = Color(0xFF06231A),
    primaryContainer = Color(0xFF17503F),
    onPrimaryContainer = Color(0xFFC9F7E5),
    secondary = Color(0xFF9CC7FF),
    background = Color(0xFF0F1519),
    onBackground = Color(0xFFE4EAEE),
    surface = Color(0xFF141D22),
    onSurface = Color(0xFFE4EAEE),
    surfaceVariant = Color(0xFF1E2A31),
    onSurfaceVariant = Color(0xFFB2BFC7),
    outline = Color(0xFF3A4A54),
    error = Color(0xFFFF9B93),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0E7C5A),
    onPrimary = Color.White,
    secondary = Color(0xFF2A5C9A),
    background = Color(0xFFF7FAF9),
    surface = Color.White,
)

@Composable
fun LocalLMTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content,
    )
}
