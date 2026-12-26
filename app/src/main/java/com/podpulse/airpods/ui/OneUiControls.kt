package com.podpulse.airpods.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Samsung One UI 7 / 8 borderless squircle focus block (26dp radius on pure OLED black).
 */
@Composable
fun OneUiCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = OneUiCard,
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            content()
        }
    }
}

@Composable
fun OneUiListDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 14.dp),
        thickness = 0.6.dp,
        color = OneUiDividerColor
    )
}

@Composable
fun OneUiToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = OneUiTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = OneUiTextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 16.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = OneUiBlue,
                uncheckedThumbColor = Color(0xFFD1D1D6),
                uncheckedTrackColor = OneUiPillPressed,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
fun OneUiActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailingBadge: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(OneUiPill),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = OneUiBlue, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = OneUiTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = OneUiTextSecondary,
                fontSize = 12.5.sp
            )
        }
        if (trailingBadge != null) {
            Surface(
                color = OneUiBlueSoft,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = trailingBadge,
                    color = OneUiBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = OneUiTextMuted,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Samsung One UI 7 signature thick rounded pill volume bar (46dp height).
 *
 * 120 FPS zero-lag implementation:
 * - Pure Canvas + pointerInput (zero Material Slider layout churn)
 * - Fires haptic feedback & async volume callback ONLY when crossing an integer volume step
 * - Syncs instantaneously with hardware volume buttons when user isn't touching the bar
 */
@Composable
fun OneUiVolumePillBar(
    volume: Int,
    maxVolume: Int,
    onVolumeStepChanged: (Int) -> Unit,
    onDragFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val safeMax = maxVolume.coerceAtLeast(1)
    var barWidthPx by remember { mutableIntStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf((volume.toFloat() / safeMax).coerceIn(0f, 1f)) }
    var lastHapticStep by remember { mutableIntStateOf(volume) }

    LaunchedEffect(volume, safeMax, isDragging) {
        if (!isDragging) {
            fraction = (volume.toFloat() / safeMax).coerceIn(0f, 1f)
            lastHapticStep = volume
        }
    }

    val pct = (fraction * 100f).roundToInt().coerceIn(0, 100)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(OneUiPill)
            .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
            .pointerInput(safeMax) {
                detectTapGestures { offset ->
                    val newFrac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                    fraction = newFrac
                    val step = (newFrac * safeMax).roundToInt().coerceIn(0, safeMax)
                    if (step != lastHapticStep) {
                        lastHapticStep = step
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    onVolumeStepChanged(step)
                    onDragFinished()
                }
            }
            .pointerInput(safeMax) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val newFrac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                        fraction = newFrac
                        val step = (newFrac * safeMax).roundToInt().coerceIn(0, safeMax)
                        if (step != lastHapticStep) {
                            lastHapticStep = step
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onVolumeStepChanged(step)
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val newFrac = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                        fraction = newFrac
                        val step = (newFrac * safeMax).roundToInt().coerceIn(0, safeMax)
                        if (step != lastHapticStep) {
                            lastHapticStep = step
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onVolumeStepChanged(step)
                        }
                    },
                    onDragEnd = {
                        isDragging = false
                        onDragFinished()
                    },
                    onDragCancel = {
                        isDragging = false
                        onDragFinished()
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fillWidth = (size.width * fraction).coerceIn(0f, size.width)
            if (fillWidth > 0f) {
                drawRoundRect(
                    color = OneUiBlue,
                    size = Size(fillWidth, size.height),
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = "Media Volume",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "$pct%",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Samsung One UI 7 Galaxy Buds-style segmented pill item for Noise Control.
 */
@Composable
fun OneUiNoisePillItem(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val circleBg by animateColorAsState(
        targetValue = when {
            selected && enabled -> OneUiBlue
            selected && !enabled -> OneUiPillPressed
            else -> OneUiPill
        },
        animationSpec = tween(180),
        label = "noiseBg"
    )
    val iconTint = when {
        selected && enabled -> Color.White
        enabled -> OneUiTextPrimary
        else -> OneUiTextMuted
    }
    val textTint = when {
        selected && enabled -> OneUiBlue
        enabled -> OneUiTextPrimary
        else -> OneUiTextSecondary
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(circleBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(22.dp))
        }
        Text(
            text = label,
            color = textTint,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}
