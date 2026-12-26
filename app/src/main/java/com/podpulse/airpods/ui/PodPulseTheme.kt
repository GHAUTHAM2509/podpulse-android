package com.podpulse.airpods.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0A0D12)
val CardDark = Color(0xFF141923)
val CardElevated = Color(0xFF1C2331)
val BorderSubtle = Color(0xFF263042)
val AccentCyan = Color(0xFF38BDF8)
val AccentGreen = Color(0xFF34D399)
val AccentAmber = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)

private val PodColorScheme = darkColorScheme(
    primary = AccentCyan,
    secondary = AccentGreen,
    background = BgDark,
    surface = CardDark,
    surfaceVariant = CardElevated,
    onPrimary = BgDark,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextSecondary,
    outline = BorderSubtle
)

@Composable
fun PodPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PodColorScheme,
        content = content
    )
}
