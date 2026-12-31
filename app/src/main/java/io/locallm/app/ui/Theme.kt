package io.locallm.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Mint = Color(0xFF5BE0B0)
val Ink = Color(0xFF0B1013)
val Line = Color(0xFF243139)
val TextDim = Color(0xFF93A4AE)

private val Dark = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF04231A),
    primaryContainer = Color(0xFF14382E),
    onPrimaryContainer = Color(0xFFBDF5E2),
    secondary = Color(0xFF8AB4F8),
    onSecondary = Color(0xFF04182F),
    secondaryContainer = Color(0xFF1B2C42),
    onSecondaryContainer = Color(0xFFD5E4FF),
    tertiary = Color(0xFFF2C879),
    background = Ink,
    onBackground = Color(0xFFE7EEF2),
    surface = Color(0xFF121A1F),
    onSurface = Color(0xFFE7EEF2),
    surfaceVariant = Color(0xFF1A242B),
    onSurfaceVariant = TextDim,
    surfaceContainer = Color(0xFF162026),
    surfaceContainerHigh = Color(0xFF1C282F),
    outline = Line,
    outlineVariant = Color(0xFF1D272E),
    error = Color(0xFFFF9B93),
    onError = Color(0xFF3A0A08),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0E7C5A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F5E7),
    onPrimaryContainer = Color(0xFF04301F),
    secondary = Color(0xFF2A5C9A),
    background = Color(0xFFF5F9F7),
    onBackground = Color(0xFF101B18),
    surface = Color.White,
    onSurface = Color(0xFF101B18),
    surfaceVariant = Color(0xFFEAF2EE),
    onSurfaceVariant = Color(0xFF52665F),
    surfaceContainer = Color(0xFFF1F6F3),
    outline = Color(0xFFC7D6CF),
    error = Color(0xFFB3261E),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun LocalLMTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        content = content,
    )
}
