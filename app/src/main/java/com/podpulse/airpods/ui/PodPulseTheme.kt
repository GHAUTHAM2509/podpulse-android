package com.podpulse.airpods.ui

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Samsung One UI 9 (Android 17) Pitch-Black + Charcoal Frosted Glass Palette
val OneUiBg = Color(0xFF030407)
val OneUiGlassCard = Color(0xC9181A22)          // Deep charcoal frosted glass layer
val OneUiGlassCardStrong = Color(0xE0161820)    // Popup frosted glass layer
val OneUiGlassPill = Color(0xB8252834)          // Floating capsule surface
val OneUiGlassPillPressed = Color(0xFF323646)
val OneUiGlassRimTop = Color(0x28FFFFFF)        // Subtle top-lit specular glass border
val OneUiGlassRimBottom = Color(0x08FFFFFF)     // Soft fading bottom rim
val OneUiDividerColor = Color(0x18FFFFFF)
val OneUiBlue = Color(0xFF4B93FF)
val OneUiBlueSoft = Color(0x2E4B93FF)
val OneUiGreen = Color(0xFF32D784)
val OneUiAmber = Color(0xFFFFBD3A)
val OneUiCoral = Color(0xFFFF5C70)
val OneUiTextPrimary = Color(0xFFFDFDFF)
val OneUiTextSecondary = Color(0xFFA0A4B2)
val OneUiTextMuted = Color(0xFF6E7282)

private val FallbackOneUi9Colors = darkColorScheme(
    primary = OneUiBlue,
    secondary = OneUiGreen,
    tertiary = Color(0xFF8B7BFF),
    background = OneUiBg,
    surface = OneUiGlassCard,
    surfaceVariant = OneUiGlassPill,
    onPrimary = Color.White,
    onBackground = OneUiTextPrimary,
    onSurface = OneUiTextPrimary,
    onSurfaceVariant = OneUiTextSecondary,
    outline = OneUiDividerColor
)

@Composable
fun PodPulseTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val baseScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dyn = dynamicDarkColorScheme(context)
        FallbackOneUi9Colors.copy(
            primary = dyn.primary,
            primaryContainer = dyn.primaryContainer,
            tertiary = dyn.tertiary
        )
    } else {
        FallbackOneUi9Colors
    }

    MaterialTheme(
        colorScheme = baseScheme,
        content = content
    )
}
