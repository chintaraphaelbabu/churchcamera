package com.raphael.androidwebcambridge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

private val DarkColors = darkColorScheme()

object CamColors {
    val HUD = Color(0xCC0A0F1E)
    val Amber = Color(0xFFF59E0B)
    val Green = Color(0xFF4ADE80)
    val Red = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF94A3B8)
    val TextDim = Color(0xFF475569)
}

private val CamTypography = Typography(
    bodySmall = TextStyle(fontFamily = FontFamily.Monospace),
    bodyMedium = TextStyle(fontFamily = FontFamily.Monospace),
    bodyLarge = TextStyle(fontFamily = FontFamily.Monospace),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace),
    labelMedium = TextStyle(fontFamily = FontFamily.Monospace),
    labelLarge = TextStyle(fontFamily = FontFamily.Monospace),
)

@Composable
fun AndroidWebcamBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = CamTypography,
        content = content,
    )
}
