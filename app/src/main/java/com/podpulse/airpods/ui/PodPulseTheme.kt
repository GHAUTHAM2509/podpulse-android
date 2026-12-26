package com.podpulse.airpods.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Samsung One UI 7 / One UI 8 OLED Dark Palette
val OneUiBg = Color(0xFF000000)
val OneUiCard = Color(0xFF17171A)
val OneUiPill = Color(0xFF232328)
val OneUiPillPressed = Color(0xFF2E2E35)
val OneUiDividerColor = Color(0xFF28282E)
val OneUiBlue = Color(0xFF3E8BFF)
val OneUiBlueSoft = Color(0xFF1A2B45)
val OneUiGreen = Color(0xFF2FD17B)
val OneUiAmber = Color(0xFFFFB830)
val OneUiCoral = Color(0xFFFF5468)
val OneUiTextPrimary = Color(0xFFFAFAFC)
val OneUiTextSecondary = Color(0xFF98989F)
val OneUiTextMuted = Color(0xFF686870)

private val OneUiDarkColors = darkColorScheme(
    primary = OneUiBlue,
    secondary = OneUiGreen,
    background = OneUiBg,
    surface = OneUiCard,
    surfaceVariant = OneUiPill,
    onPrimary = Color.White,
    onBackground = OneUiTextPrimary,
    onSurface = OneUiTextPrimary,
    onSurfaceVariant = OneUiTextSecondary,
    outline = OneUiDividerColor
)

@Composable
fun PodPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OneUiDarkColors,
        content = content
    )
}
