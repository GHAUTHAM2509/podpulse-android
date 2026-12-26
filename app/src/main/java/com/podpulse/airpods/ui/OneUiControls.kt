package com.podpulse.airpods.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Samsung One UI 9 frosted-glass floating card with subtle top-lit specular glass rim.
 */
@Composable
fun OneUiCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val rimBrush = Brush.verticalGradient(
        colors = listOf(OneUiGlassRimTop, OneUiGlassRimBottom)
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = OneUiGlassCard,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(0.85.dp, rimBrush)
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
    val accent = MaterialTheme.colorScheme.primary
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
                checkedTrackColor = accent,
                uncheckedThumbColor = Color(0xFFD5D7E0),
                uncheckedTrackColor = OneUiGlassPillPressed,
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
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(OneUiGlassPill)
                .border(0.6.dp, OneUiGlassRimTop, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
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
                color = accent.copy(alpha = 0.2f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = trailingBadge,
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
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
 * Samsung One UI 9 decoupled thick frosted-glass pill volume bar (54dp height)
 * paired with a standalone glass Mute/Unmute toggle pill.
 *
 * Pure Canvas + pointerInput at 120 FPS — zero Material Slider churn, zero main-thread Binder IPC.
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
    val accent = MaterialTheme.colorScheme.primary
    val accentEnd = MaterialTheme.colorScheme.tertiary
    val safeMax = maxVolume.coerceAtLeast(1)

    var barWidthPx by remember { mutableIntStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf((volume.toFloat() / safeMax).coerceIn(0f, 1f)) }
    var lastHapticStep by remember { mutableIntStateOf(volume) }
    var preMuteVolume by remember { mutableIntStateOf((safeMax * 0.5f).roundToInt().coerceAtLeast(1)) }

    LaunchedEffect(volume, safeMax, isDragging) {
        if (!isDragging) {
            fraction = (volume.toFloat() / safeMax).coerceIn(0f, 1f)
            lastHapticStep = volume
            if (volume > 0) preMuteVolume = volume
        }
    }

    val isMuted = (fraction * safeMax).roundToInt() == 0
    val pct = (fraction * 100f).roundToInt().coerceIn(0, 100)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Standalone One UI 9 frosted glass Mute pill button
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(if (isMuted) OneUiCoral.copy(alpha = 0.24f) else OneUiGlassPill)
                .border(
                    0.8.dp,
                    if (isMuted) OneUiCoral.copy(alpha = 0.55f) else OneUiGlassRimTop,
                    CircleShape
                )
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val target = if (isMuted) preMuteVolume.coerceAtLeast(2) else 0
                    fraction = (target.toFloat() / safeMax).coerceIn(0f, 1f)
                    lastHapticStep = target
                    onVolumeStepChanged(target)
                    onDragFinished()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = if (isMuted) "Unmute" else "Mute",
                tint = if (isMuted) OneUiCoral else OneUiTextPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        // Extra-thick One UI 9 pill volume track
        Box(
            modifier = Modifier
                .weight(1f)
                .height(54.dp)
                .clip(RoundedCornerShape(27.dp))
                .background(OneUiGlassPill)
                .border(0.8.dp, OneUiGlassRimTop, RoundedCornerShape(27.dp))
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
                        brush = Brush.horizontalGradient(listOf(accent, accentEnd)),
                        size = Size(fillWidth, size.height),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isMuted) "Muted" else "Media",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "$pct%",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * Samsung One UI 9 responsive dynamic audio waveform bar (animates smoothly while audio plays,
 * rests cleanly as a thin hairline when paused — isolated composable so it doesn't recompose siblings).
 */
@Composable
fun OneUiAudioWaveform(
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val accentAlt = MaterialTheme.colorScheme.tertiary

    val phase = if (isPlaying) {
        val infinite = rememberInfiniteTransition(label = "oneUiWave")
        val p by infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wavePhase"
        )
        p
    } else 0f

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
    ) {
        val barCount = 26
        val spacing = size.width / barCount
        val midY = size.height / 2f
        val maxHalfH = size.height * 0.44f

        for (i in 0 until barCount) {
            val x = spacing * i + spacing / 2f
            val env = sin(PI * i / (barCount - 1)).toFloat()
            val amp = if (isPlaying) {
                val wave = 0.55f + 0.45f * sin(phase + i * 0.55f)
                (maxHalfH * (0.25f + 0.75f * env * wave)).coerceAtLeast(2.dp.toPx())
            } else {
                2.dp.toPx()
            }

            val t = i.toFloat() / (barCount - 1)
            val color = if (isPlaying) {
                androidx.compose.ui.graphics.lerp(accent, accentAlt, t).copy(alpha = 0.85f)
            } else {
                OneUiTextMuted.copy(alpha = 0.35f)
            }

            drawLine(
                color = color,
                start = Offset(x, midY - amp),
                end = Offset(x, midY + amp),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Samsung One UI 9 floating frosted-pill Noise Control button.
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
    val accent = MaterialTheme.colorScheme.primary
    val circleBg by animateColorAsState(
        targetValue = when {
            selected && enabled -> accent
            selected && !enabled -> OneUiGlassPillPressed
            else -> OneUiGlassPill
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
        selected && enabled -> accent
        enabled -> OneUiTextPrimary
        else -> OneUiTextSecondary
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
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
                .size(50.dp)
                .clip(CircleShape)
                .background(circleBg)
                .border(
                    0.8.dp,
                    if (selected && enabled) Color.White.copy(alpha = 0.35f) else OneUiGlassRimTop,
                    CircleShape
                ),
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
