package com.obrolin.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF2B5FD9)
val Warn = Color(0xFFB4530A)
val WarnBg = Color(0xFFFDF3E7)
val Danger = Color(0xFFB42318)
val DangerBg = Color(0xFFFDECEA)
val CodeBg = Color(0xFF1E2127)
val CodeHeader = Color(0xFF272B33)
val CodeText = Color(0xFFE6E8EB)

private val Light = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAF0FC),
    onPrimaryContainer = Color(0xFF0F2C6E),
    secondaryContainer = Color(0xFFEEF0F4),
    onSecondaryContainer = Color(0xFF1A1C1E),
    background = Color(0xFFFAFAF7),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFFAFAF7),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFEEF0F4),
    onSurfaceVariant = Color(0xFF5C5F66),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F5F2),
    surfaceContainerHigh = Color(0xFFF1F2F0),
    outline = Color(0xFFD5D7DD),
    outlineVariant = Color(0xFFE4E4DF),
    error = Danger,
    errorContainer = DangerBg
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9DB8FF),
    onPrimary = Color(0xFF0B2A6B),
    primaryContainer = Color(0xFF203A78),
    onPrimaryContainer = Color(0xFFDCE4FF),
    secondaryContainer = Color(0xFF2A2D33),
    onSecondaryContainer = Color(0xFFE3E4E8),
    background = Color(0xFF121316),
    onBackground = Color(0xFFE3E4E8),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFE3E4E8),
    surfaceVariant = Color(0xFF2A2D33),
    onSurfaceVariant = Color(0xFFB4B7BE),
    surfaceContainer = Color(0xFF1B1D21),
    surfaceContainerLow = Color(0xFF17191C),
    surfaceContainerHigh = Color(0xFF22252A),
    outline = Color(0xFF454850),
    outlineVariant = Color(0xFF33363C),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF5C1A14)
)

/** mode: "system" | "light" | "dark" (dari Pengaturan › Tampilan). */
@Composable
fun ObrolinTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
