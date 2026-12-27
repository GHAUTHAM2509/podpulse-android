package com.podpulse.airpods

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Earbuds
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NoiseControlOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.podpulse.airpods.ble.AapStatus
import com.podpulse.airpods.ble.AirPodsState
import com.podpulse.airpods.ble.BatterySource
import com.podpulse.airpods.ble.NoiseControlMode
import com.podpulse.airpods.ble.PodStateStore
import com.podpulse.airpods.media.AudioSyncManager
import com.podpulse.airpods.media.MediaControlHelper
import com.podpulse.airpods.service.LidOverlayPopup
import com.podpulse.airpods.service.PodMonitorService
import com.podpulse.airpods.ui.AirPodsProHeroGraphic
import com.podpulse.airpods.ui.OneUiActionRow
import com.podpulse.airpods.ui.OneUiAmber
import com.podpulse.airpods.ui.OneUiAudioWaveform
import com.podpulse.airpods.ui.OneUiBg
import com.podpulse.airpods.ui.OneUiCard
import com.podpulse.airpods.ui.OneUiCoral
import com.podpulse.airpods.ui.OneUiGlassCard
import com.podpulse.airpods.ui.OneUiGlassPill
import com.podpulse.airpods.ui.OneUiGlassPillPressed
import com.podpulse.airpods.ui.OneUiGlassRimBottom
import com.podpulse.airpods.ui.OneUiGlassRimTop
import com.podpulse.airpods.ui.OneUiGreen
import com.podpulse.airpods.ui.OneUiListDivider
import com.podpulse.airpods.ui.OneUiNoisePillItem
import com.podpulse.airpods.ui.OneUiTextMuted
import com.podpulse.airpods.ui.OneUiTextPrimary
import com.podpulse.airpods.ui.OneUiTextSecondary
import com.podpulse.airpods.ui.OneUiToggleRow
import com.podpulse.airpods.ui.OneUiVolumePillBar
import com.podpulse.airpods.ui.PodPulseTheme
import com.podpulse.airpods.update.AppUpdater
import com.podpulse.airpods.update.ReleaseInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var hasPermissions by mutableStateOf(false)
    private var locationEnabled by mutableStateOf(true)
    private var overlayAllowed by mutableStateOf(false)
    private var startedServiceInOnCreate = false
    private lateinit var audioSyncManager: AudioSyncManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)
        if (hasPermissions) {
            PodMonitorService.start(this, fastScan = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodStateStore.loadPrefs(this)
        audioSyncManager = AudioSyncManager(this)
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)
        overlayAllowed = LidOverlayPopup.canShowOverlay(this)

        if (hasPermissions) {
            startedServiceInOnCreate = true
            PodMonitorService.start(this, fastScan = true)
        }

        setContent {
            PodPulseTheme {
                OneUi9DashboardScreen(
                    audioSyncManager = audioSyncManager,
                    hasPermissions = hasPermissions,
                    locationEnabled = locationEnabled,
                    overlayAllowed = overlayAllowed,
                    onRequestPermissions = { requestRequiredPermissions() },
                    onOpenOverlaySettings = { openOverlayPermissionSettings() },
                    onToggleMonitoring = { enabled ->
                        if (enabled) {
                            if (checkRequiredPermissions()) {
                                PodMonitorService.start(this, fastScan = true)
                            } else {
                                requestRequiredPermissions()
                            }
                        } else {
                            PodMonitorService.stop(this)
                        }
                    },
                    onPreviewPopup = {
                        if (LidOverlayPopup.canShowOverlay(this)) {
                            LidOverlayPopup.show(this)
                        } else {
                            startActivity(Intent(this, PopupActivity::class.java))
                        }
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        audioSyncManager.start()
        if (startedServiceInOnCreate) {
            startedServiceInOnCreate = false
        } else if (checkRequiredPermissions()) {
            if (!PodStateStore.state.value.monitoringActive) {
                PodMonitorService.start(this, fastScan = true)
            } else {
                PodMonitorService.setForegroundScan(this, true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)
        overlayAllowed = LidOverlayPopup.canShowOverlay(this)
        PodStateStore.update { it.copy(locationServiceEnabled = locationEnabled) }
        audioSyncManager.refresh()
    }

    override fun onStop() {
        audioSyncManager.stop()
        PodMonitorService.setForegroundScan(this, false)
        super.onStop()
    }

    private fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }

    private fun requiredPermissions(): Array<String> {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        return list.toTypedArray()
    }

    private fun checkRequiredPermissions(): Boolean {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        return perms.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestRequiredPermissions() {
        permissionLauncher.launch(requiredPermissions())
    }
}

@Composable
private fun OneUi9DashboardScreen(
    audioSyncManager: AudioSyncManager,
    hasPermissions: Boolean,
    locationEnabled: Boolean,
    overlayAllowed: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onToggleMonitoring: (Boolean) -> Unit,
    onPreviewPopup: () -> Unit
) {
    val context = LocalContext.current
    val state by PodStateStore.state.collectAsState()
    var showDevicePicker by remember { mutableStateOf(false) }

    val accent = MaterialTheme.colorScheme.primary
    val accentAlt = MaterialTheme.colorScheme.tertiary

    // One UI 9 ambient pitch-black backdrop with soft dynamic wallpaper-tinted radial depth
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiBg)
            .background(
                Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(180f, 180f),
                    radius = 900f
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(accentAlt.copy(alpha = 0.11f), Color.Transparent),
                    center = Offset(920f, 1100f),
                    radius = 850f
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.height(18.dp))

            OneUi9HeroSection(
                state = state,
                onToggleMonitoring = onToggleMonitoring,
                onPickDevice = { showDevicePicker = true },
                onPreviewPopup = onPreviewPopup
            )

            if (!hasPermissions) {
                OneUi9AlertCard(
                    icon = Icons.Rounded.Bluetooth,
                    accent = accent,
                    title = "Permissions required",
                    body = "Grant Nearby Devices & Location so Android delivers live AirPods Pro 2 battery and ear-detection packets.",
                    cta = "Grant",
                    onClick = onRequestPermissions
                )
            } else if (!locationEnabled) {
                OneUi9AlertCard(
                    icon = Icons.Rounded.LocationOn,
                    accent = OneUiAmber,
                    title = "Turn on Location",
                    body = "Android blocks AirPods BLE battery scans while phone Location is turned off.",
                    cta = "Enable",
                    onClick = { MediaControlHelper.openLocationSettings(context) }
                )
            }

            OneUi9NoiseControlCard(state = state)

            // Isolated composable collecting AudioSyncState for 120fps zero-lag media/volume sync
            OneUi9MediaVolumeCard(audioSyncManager = audioSyncManager)

            OneUi9SettingsCard(
                state = state,
                overlayAllowed = overlayAllowed,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onPickDevice = { showDevicePicker = true }
            )

            Spacer(Modifier.height(28.dp))
        }
    }

    if (showDevicePicker) {
        PairedDevicePickerDialog(
            onDismiss = { showDevicePicker = false },
            onSelect = { address ->
                showDevicePicker = false
                PodMonitorService.selectDevice(context, address)
            }
        )
    }
}

@Composable
private fun OneUi9HeroSection(
    state: AirPodsState,
    onToggleMonitoring: (Boolean) -> Unit,
    onPickDevice: () -> Unit,
    onPreviewPopup: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary

    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            nowSec = System.currentTimeMillis() / 1000L
        }
    }

    val freshness = if (state.lastSyncEpochSec > 0L) {
        val diff = (nowSec - state.lastSyncEpochSec).coerceAtLeast(0L)
        when {
            diff <= 3L -> "Just now"
            diff < 60L -> "${diff}s ago"
            else -> "${diff / 60}m ago"
        }
    } else null

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onPickDevice() }
            ) {
                Text(
                    text = state.deviceName,
                    color = OneUiTextPrimary,
                    fontSize = 29.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp
                )
                Spacer(Modifier.height(5.dp))
                Surface(
                    color = OneUiGlassPill,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(0.6.dp, OneUiGlassRimTop)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.bluetoothConnected -> OneUiGreen
                                        state.detected -> accent
                                        else -> OneUiTextMuted
                                    }
                                )
                        )
                        Spacer(Modifier.width(7.dp))
                        val statusLine = buildString {
                            append(
                                when {
                                    state.bluetoothConnected -> "Connected"
                                    state.detected -> "Nearby"
                                    state.monitoringActive -> "Disconnected"
                                    else -> "Paused"
                                }
                            )
                            if (state.batterySource != BatterySource.NONE) {
                                append(" • ${state.batterySource.badge}")
                            } else if (!state.bluetoothConnected && !state.detected) {
                                append(" • No data")
                            }
                            if (freshness != null) {
                                append(" • $freshness")
                            }
                        }
                        Text(
                            text = statusLine,
                            color = OneUiTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Switch(
                checked = state.monitoringActive,
                onCheckedChange = onToggleMonitoring,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = accent,
                    uncheckedThumbColor = Color(0xFFD5D7E0),
                    uncheckedTrackColor = OneUiGlassPillPressed,
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }

        Spacer(Modifier.height(12.dp))

        OneUiCard {
            AirPodsProHeroGraphic(
                connected = state.bluetoothConnected || state.detected,
                leftActive = state.leftInEar || state.leftBattery != null,
                rightActive = state.rightInEar || state.rightBattery != null,
                caseCharging = state.caseCharging
            )

            Spacer(Modifier.height(14.dp))

            val leftLevel = state.leftBattery ?: state.combinedHfpBattery
            val rightLevel = state.rightBattery ?: state.combinedHfpBattery

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OneUi9BatteryTile(
                    modifier = Modifier.weight(1f),
                    label = "Left",
                    level = leftLevel,
                    charging = state.leftCharging,
                    inEar = state.leftInEar
                )
                OneUi9BatteryTile(
                    modifier = Modifier.weight(1f),
                    label = "Right",
                    level = rightLevel,
                    charging = state.rightCharging,
                    inEar = state.rightInEar
                )
                OneUi9BatteryTile(
                    modifier = Modifier.weight(1f),
                    label = "Case",
                    level = state.caseBattery,
                    charging = state.caseCharging,
                    inEar = false
                )
            }

            Spacer(Modifier.height(12.dp))
            val hasAnyBattery = leftLevel != null || rightLevel != null || state.caseBattery != null
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        !hasAnyBattery -> "No data • Disconnected"
                        state.lidOpen -> "Case lid open"
                        else -> "Live battery sync active"
                    },
                    color = OneUiTextMuted,
                    fontSize = 12.sp
                )
                Text(
                    text = "Preview popup",
                    color = accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onPreviewPopup() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun OneUi9BatteryTile(
    modifier: Modifier = Modifier,
    label: String,
    level: Int?,
    charging: Boolean,
    inEar: Boolean
) {
    val accent = MaterialTheme.colorScheme.primary
    val barColor = when {
        level == null -> OneUiGlassPillPressed
        charging -> OneUiAmber
        level <= 20 -> OneUiCoral
        else -> OneUiGreen
    }

    Surface(
        modifier = modifier,
        color = OneUiGlassPill,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.6.dp, OneUiGlassRimTop)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    color = OneUiTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                if (charging) {
                    Icon(
                        Icons.Rounded.BatteryChargingFull,
                        contentDescription = "Charging",
                        tint = OneUiAmber,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (inEar) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = level?.let { "$it%" } ?: "--",
                color = if (level != null) OneUiTextPrimary else OneUiTextMuted,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { ((level ?: 0) / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = barColor,
                trackColor = Color(0xFF353847),
                strokeCap = StrokeCap.Round
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = when {
                    charging -> "Charging"
                    inEar -> "In ear"
                    level != null -> "Ready"
                    else -> "No data"
                },
                color = if (inEar) accent else OneUiTextMuted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun OneUi9NoiseControlCard(state: AirPodsState) {
    val context = LocalContext.current
    val aapReady = state.aapStatus == AapStatus.CONNECTED

    OneUiCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Noise controls",
                    color = OneUiTextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = state.aapStatus.label,
                    color = if (aapReady) OneUiGreen else OneUiTextSecondary,
                    fontSize = 12.5.sp
                )
            }
            IconButton(
                onClick = { PodMonitorService.retryAap(context) },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(OneUiGlassPill)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Reconnect AAP",
                    tint = OneUiTextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OneUiNoisePillItem(
                modifier = Modifier.weight(1f),
                label = "Off",
                icon = Icons.Rounded.NoiseControlOff,
                selected = state.noiseMode == NoiseControlMode.OFF,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.OFF) }
            )
            OneUiNoisePillItem(
                modifier = Modifier.weight(1f),
                label = "Ambient",
                icon = Icons.Rounded.Hearing,
                selected = state.noiseMode == NoiseControlMode.TRANSPARENCY,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.TRANSPARENCY) }
            )
            OneUiNoisePillItem(
                modifier = Modifier.weight(1f),
                label = "Adaptive",
                icon = Icons.Rounded.GraphicEq,
                selected = state.noiseMode == NoiseControlMode.ADAPTIVE,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.ADAPTIVE) }
            )
            OneUiNoisePillItem(
                modifier = Modifier.weight(1f),
                label = "ANC",
                icon = Icons.Rounded.Waves,
                selected = state.noiseMode == NoiseControlMode.ANC,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.ANC) }
            )
        }

        OneUiListDivider()

        OneUiToggleRow(
            title = "Conversation awareness",
            subtitle = "Lower media volume automatically when you speak",
            checked = state.conversationAwareness,
            onCheckedChange = { PodMonitorService.sendConversationAwareness(context, it) }
        )

        if (!aapReady) {
            Spacer(Modifier.height(12.dp))
            Surface(
                color = OneUiGlassPill,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.6.dp, OneUiGlassRimTop)
            ) {
                Text(
                    text = state.statusNote ?: state.aapStatus.detail,
                    color = OneUiTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun OneUi9MediaVolumeCard(audioSyncManager: AudioSyncManager) {
    val haptic = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    val audioState by audioSyncManager.audioState.collectAsState()

    OneUiCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Media & volume",
                color = OneUiTextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (audioState.isPlaying) "Playing" else "Paused",
                color = if (audioState.isPlaying) accent else OneUiTextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(12.dp))

        // One UI 9 dynamic responsive waveform visualizer
        OneUiAudioWaveform(isPlaying = audioState.isPlaying)

        Spacer(Modifier.height(14.dp))

        // One UI 9 decoupled thick frosted-glass pill volume bar + standalone Mute toggle
        OneUiVolumePillBar(
            volume = audioState.volume,
            maxVolume = audioState.maxVolume,
            onVolumeStepChanged = { step -> audioSyncManager.setVolumeFromUi(step) },
            onDragFinished = { audioSyncManager.refresh() }
        )

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        audioSyncManager.previousTrackAsync()
                    },
                color = OneUiGlassPill,
                shape = RoundedCornerShape(25.dp),
                border = BorderStroke(0.6.dp, OneUiGlassRimTop)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = OneUiTextPrimary)
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1.45f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        audioSyncManager.togglePlayPauseAsync()
                    },
                color = accent,
                shape = RoundedCornerShape(25.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (audioState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play or pause",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        audioSyncManager.nextTrackAsync()
                    },
                color = OneUiGlassPill,
                shape = RoundedCornerShape(25.dp),
                border = BorderStroke(0.6.dp, OneUiGlassRimTop)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = OneUiTextPrimary)
                }
            }
        }
    }
}

@Composable
private fun OneUi9SettingsCard(
    state: AirPodsState,
    overlayAllowed: Boolean,
    onOpenOverlaySettings: () -> Unit,
    onPickDevice: () -> Unit
) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var updateSubtitle by remember { mutableStateOf("v${BuildConfig.VERSION_NAME} • Tap to check GitHub") }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    val earStatusSummary = buildString {
        append("Pause when a bud is removed • ")
        append("L: ${if (state.leftInEar) "In ear" else "Out"}")
        append(", R: ${if (state.rightInEar) "In ear" else "Out"}")
    }

    OneUiCard {
        Text(
            text = "Earbud settings",
            color = OneUiTextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(14.dp))

        OneUiToggleRow(
            title = "In-ear detection",
            subtitle = earStatusSummary,
            checked = state.autoEarPauseEnabled,
            onCheckedChange = { PodStateStore.setAutoEarPause(context, it) }
        )

        OneUiListDivider()

        OneUiToggleRow(
            title = "Connection & lid popup",
            subtitle = if (overlayAllowed) {
                "Frosted glass battery card when AirPods connect or case opens"
            } else {
                "Needs 'Appear on top' permission to pop up over Home screen"
            },
            checked = state.lidPopupEnabled,
            onCheckedChange = { enabled ->
                PodStateStore.setLidPopup(context, enabled)
                if (enabled && !overlayAllowed) {
                    onOpenOverlaySettings()
                }
            }
        )

        if (state.lidPopupEnabled && !overlayAllowed) {
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onOpenOverlaySettings,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent.copy(alpha = 0.2f),
                    contentColor = accent
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Allow 'Appear on top' for popup", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }

        OneUiListDivider()

        OneUiActionRow(
            icon = Icons.Rounded.Earbuds,
            title = "Select paired AirPods",
            subtitle = state.deviceAddress ?: "Auto-detected by Apple AAP UUID",
            onClick = onPickDevice
        )

        OneUiListDivider()

        OneUiActionRow(
            icon = Icons.Rounded.Bluetooth,
            title = "Bluetooth connections",
            subtitle = "Connect, disconnect, or manage audio output",
            onClick = { MediaControlHelper.openBluetoothSettings(context) }
        )

        OneUiListDivider()

        OneUiActionRow(
            icon = Icons.Rounded.SystemUpdate,
            title = "Software update",
            subtitle = updateSubtitle,
            trailingBadge = availableRelease?.let { "v${it.tagName}" },
            onClick = {
                if (checkingUpdate || downloadingUpdate) return@OneUiActionRow
                val ready = availableRelease
                if (ready != null) {
                    scope.launch {
                        downloadingUpdate = true
                        updateSubtitle = "Downloading v${ready.tagName}..."
                        AppUpdater.downloadAndInstall(context, ready.apkUrl)
                            .onFailure { updateSubtitle = it.message ?: "Download failed" }
                            .onSuccess { updateSubtitle = "Installer opened — tap Update" }
                        downloadingUpdate = false
                    }
                } else {
                    scope.launch {
                        checkingUpdate = true
                        updateSubtitle = "Checking GitHub Releases..."
                        AppUpdater.checkForUpdate()
                            .onSuccess { info ->
                                if (info.isNewer) {
                                    availableRelease = info
                                    updateSubtitle = "v${info.tagName} ready — tap again to install in-place"
                                } else {
                                    updateSubtitle = "Up to date (v${BuildConfig.VERSION_NAME})"
                                }
                            }
                            .onFailure { updateSubtitle = "Check failed: ${it.message}" }
                        checkingUpdate = false
                    }
                }
            }
        )
    }
}

@Composable
private fun OneUi9AlertCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    title: String,
    body: String,
    cta: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = OneUiGlassCard,
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(
            0.85.dp,
            Brush.verticalGradient(listOf(OneUiGlassRimTop, OneUiGlassRimBottom))
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = OneUiTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Text(body, color = OneUiTextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(cta, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun PairedDevicePickerDialog(
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val devices = remember { MediaControlHelper.getPairedDevices(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1C24),
        shape = RoundedCornerShape(28.dp),
        title = { Text("Select AirPods", color = OneUiTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            if (devices.isEmpty()) {
                Text(
                    "No paired Bluetooth devices found. Pair your AirPods in Android Bluetooth settings first.",
                    color = OneUiTextSecondary,
                    fontSize = 13.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    devices.forEach { dev ->
                        val name = try { dev.name ?: dev.address } catch (_: SecurityException) { dev.address }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onSelect(dev.address) },
                            color = OneUiGlassPill,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(0.6.dp, OneUiGlassRimTop)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(name, color = OneUiTextPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(dev.address, color = OneUiTextSecondary, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = accent, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
