package com.podpulse.airpods.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Clean studio-lit vector illustration of AirPods Pro (2nd gen) + MagSafe Charging Case
 * styled to match Samsung One UI 7 / Galaxy Wearable's top hero graphic.
 */
@Composable
fun AirPodsProHeroGraphic(
    connected: Boolean,
    leftActive: Boolean,
    rightActive: Boolean,
    caseCharging: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(128.dp)
    ) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        // Soft studio ambient glow behind the hardware
        val glowColor = if (connected) OneUiBlue.copy(alpha = 0.22f) else Color(0xFF475569).copy(alpha = 0.14f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = Offset(cx, cy),
                radius = h * 1.15f
            ),
            radius = h * 1.15f,
            center = Offset(cx, cy)
        )

        val shellBrush = Brush.verticalGradient(
            colors = listOf(Color(0xFFF8FAFC), Color(0xFFD5DBE3))
        )
        val dimShellBrush = Brush.verticalGradient(
            colors = listOf(Color(0xFFB5BCC7), Color(0xFF8C94A1))
        )
        val tipColor = Color(0xFFE5EAF0)
        val ventColor = Color(0xFF1A1D22)

        // --- LEFT AIRPOD PRO 2 ---
        val leftX = cx - 76.dp.toPx()
        val budY = cy - 18.dp.toPx()
        val leftBrush = if (leftActive || connected) shellBrush else dimShellBrush

        // Stem
        drawRoundRect(
            brush = leftBrush,
            topLeft = Offset(leftX + 2.dp.toPx(), budY + 12.dp.toPx()),
            size = Size(10.dp.toPx(), 40.dp.toPx()),
            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        )
        // Metallic bottom cap
        drawRoundRect(
            color = Color(0xFF94A3B8),
            topLeft = Offset(leftX + 3.dp.toPx(), budY + 48.dp.toPx()),
            size = Size(8.dp.toPx(), 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
        // Acoustic head
        drawRoundRect(
            brush = leftBrush,
            topLeft = Offset(leftX - 12.dp.toPx(), budY - 6.dp.toPx()),
            size = Size(28.dp.toPx(), 26.dp.toPx()),
            cornerRadius = CornerRadius(13.dp.toPx(), 13.dp.toPx())
        )
        // Silicone ear tip (left facing)
        drawOval(
            color = tipColor,
            topLeft = Offset(leftX - 20.dp.toPx(), budY - 4.dp.toPx()),
            size = Size(12.dp.toPx(), 20.dp.toPx())
        )
        // Black acoustic mesh / skin sensor
        drawRoundRect(
            color = ventColor,
            topLeft = Offset(leftX - 2.dp.toPx(), budY + 2.dp.toPx()),
            size = Size(9.dp.toPx(), 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )

        // --- MAGSAFE CHARGING CASE (CENTER) ---
        val caseW = 68.dp.toPx()
        val caseH = 54.dp.toPx()
        val caseLeft = cx - caseW / 2f
        val caseTop = cy - caseH / 2f + 10.dp.toPx()

        drawRoundRect(
            brush = Brush.verticalGradient(listOf(Color(0xFFF1F5F9), Color(0xFFCBD5E1))),
            topLeft = Offset(caseLeft, caseTop),
            size = Size(caseW, caseH),
            cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
        )
        // Case lid seam line
        drawLine(
            color = Color(0xFF94A3B8).copy(alpha = 0.55f),
            start = Offset(caseLeft + 3.dp.toPx(), caseTop + 17.dp.toPx()),
            end = Offset(caseLeft + caseW - 3.dp.toPx(), caseTop + 17.dp.toPx()),
            strokeWidth = 1.2.dp.toPx()
        )
        // Front status LED
        val ledColor = when {
            caseCharging -> OneUiAmber
            connected -> OneUiGreen
            else -> Color(0xFF94A3B8)
        }
        drawCircle(
            color = ledColor,
            radius = 2.6.dp.toPx(),
            center = Offset(cx, caseTop + 26.dp.toPx())
        )

        // --- RIGHT AIRPOD PRO 2 ---
        val rightX = cx + 76.dp.toPx()
        val rightBrush = if (rightActive || connected) shellBrush else dimShellBrush

        // Stem
        drawRoundRect(
            brush = rightBrush,
            topLeft = Offset(rightX - 12.dp.toPx(), budY + 12.dp.toPx()),
            size = Size(10.dp.toPx(), 40.dp.toPx()),
            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        )
        // Metallic bottom cap
        drawRoundRect(
            color = Color(0xFF94A3B8),
            topLeft = Offset(rightX - 11.dp.toPx(), budY + 48.dp.toPx()),
            size = Size(8.dp.toPx(), 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
        // Acoustic head
        drawRoundRect(
            brush = rightBrush,
            topLeft = Offset(rightX - 16.dp.toPx(), budY - 6.dp.toPx()),
            size = Size(28.dp.toPx(), 26.dp.toPx()),
            cornerRadius = CornerRadius(13.dp.toPx(), 13.dp.toPx())
        )
        // Silicone ear tip (right facing)
        drawOval(
            color = tipColor,
            topLeft = Offset(rightX + 8.dp.toPx(), budY - 4.dp.toPx()),
            size = Size(12.dp.toPx(), 20.dp.toPx())
        )
        // Black acoustic mesh / skin sensor
        drawRoundRect(
            color = ventColor,
            topLeft = Offset(rightX - 7.dp.toPx(), budY + 2.dp.toPx()),
            size = Size(9.dp.toPx(), 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
    }
}
