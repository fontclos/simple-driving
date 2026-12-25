package com.simpledriving.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val GoogleBlue = Color(0xFF1A73E8)
val GoogleBlueDark = Color(0xFF1557B0)
val GoogleBlueSoft = Color(0xFFE8F0FE)
val CalmGreen = Color(0xFF137333)
val CalmGreenSoft = Color(0xFFE6F4EA)
val ZtlAmber = Color(0xFFB06000)
val ZtlAmberSoft = Color(0xFFFEF7E0)
val AlertRed = Color(0xFFC5221F)
val AlertRedSoft = Color(0xFFFCE8E6)
val InkPrimary = Color(0xFF202124)
val InkSecondary = Color(0xFF5F6368)
val DividerLight = Color(0xFFE8EAED)

private val LightColors = lightColorScheme(
    primary = GoogleBlue,
    onPrimary = Color.White,
    primaryContainer = GoogleBlueSoft,
    onPrimaryContainer = GoogleBlueDark,
    secondary = CalmGreen,
    onSecondary = Color.White,
    secondaryContainer = CalmGreenSoft,
    onSecondaryContainer = CalmGreen,
    tertiary = ZtlAmber,
    background = Color(0xFFF8F9FA),
    surface = Color.White,
    onSurface = InkPrimary,
    onSurfaceVariant = InkSecondary,
    error = AlertRed,
    outlineVariant = DividerLight,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF1A3A6E),
    onPrimaryContainer = Color(0xFFD2E3FC),
    secondary = Color(0xFF81C995),
    background = Color(0xFF121417),
    surface = Color(0xFF1E2024),
    onSurface = Color(0xFFE8EAED),
    onSurfaceVariant = Color(0xFF9AA0A6),
    error = Color(0xFFF28B82),
    outlineVariant = Color(0xFF3C4043),
)

@Composable
fun SimpleDrivingTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
