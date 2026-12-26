package com.podpulse.airpods

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Earbuds
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NoiseControlOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import com.podpulse.airpods.service.PodMonitorService
import com.podpulse.airpods.ui.AccentAmber
import com.podpulse.airpods.ui.AccentCyan
import com.podpulse.airpods.ui.AccentGreen
import com.podpulse.airpods.ui.AccentRose
import com.podpulse.airpods.ui.BgDark
import com.podpulse.airpods.ui.BorderSubtle
import com.podpulse.airpods.ui.CardDark
import com.podpulse.airpods.ui.CardElevated
import com.podpulse.airpods.ui.PodPulseTheme
import com.podpulse.airpods.ui.TextPrimary
import com.podpulse.airpods.ui.TextSecondary
import com.podpulse.airpods.update.AppUpdater
import com.podpulse.airpods.update.ReleaseInfo
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private var hasPermissions by mutableStateOf(false)
    private var locationEnabled by mutableStateOf(true)
    private lateinit var audioSyncManager: AudioSyncManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)
        if (hasPermissions) {
            PodMonitorService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioSyncManager = AudioSyncManager(this)
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)

        if (hasPermissions) {
            PodMonitorService.start(this)
        }

        setContent {
            PodPulseTheme {
                DashboardScreen(
                    audioSyncManager = audioSyncManager,
                    hasPermissions = hasPermissions,
                    locationEnabled = locationEnabled,
                    onRequestPermissions = { requestRequiredPermissions() },
                    onToggleMonitoring = { enabled ->
                        if (enabled) {
                            if (checkRequiredPermissions()) {
                                PodMonitorService.start(this)
                            } else {
                                requestRequiredPermissions()
                            }
                        } else {
                            PodMonitorService.stop(this)
                        }
                    },
                    onPreviewPopup = {
                        startActivity(Intent(this, PopupActivity::class.java))
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        audioSyncManager.start()
    }

    override fun onResume() {
        super.onResume()
        hasPermissions = checkRequiredPermissions()
        locationEnabled = MediaControlHelper.isLocationEnabled(this)
        PodStateStore.update { it.copy(locationServiceEnabled = locationEnabled) }
        audioSyncManager.refresh()
    }

    override fun onStop() {
        audioSyncManager.stop()
        super.onStop()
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
private fun DashboardScreen(
    audioSyncManager: AudioSyncManager,
    hasPermissions: Boolean,
    locationEnabled: Boolean,
    onRequestPermissions: () -> Unit,
    onToggleMonitoring: (Boolean) -> Unit,
    onPreviewPopup: () -> Unit
) {
    val context = LocalContext.current
    val state by PodStateStore.state.collectAsState()
    var showDevicePicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        HeaderSection(
            state = state,
            onToggleMonitoring = onToggleMonitoring,
            onPickDevice = { showDevicePicker = true }
        )

        if (!hasPermissions) {
            PermissionBanner(onRequestPermissions = onRequestPermissions)
        }

        if (hasPermissions && !locationEnabled) {
            LocationOffBanner(onOpenLocation = { MediaControlHelper.openLocationSettings(context) })
        }

        BatteryCard(state = state, onPreviewPopup = onPreviewPopup)

        NoiseControlCard(state = state)

        // Isolated composable collecting AudioSyncState so dragging the slider
        // NEVER recomposes the Battery, Noise Control, or Header cards.
        MediaAndVolumeCard(audioSyncManager = audioSyncManager)

        SmartFeaturesCard(state = state)

        AppUpdateCard()

        Spacer(Modifier.height(12.dp))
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
private fun HeaderSection(
    state: AirPodsState,
    onToggleMonitoring: (Boolean) -> Unit,
    onPickDevice: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                state.bluetoothConnected -> AccentGreen
                                state.detected -> AccentCyan
                                else -> TextSecondary
                            }
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "PodPulse v${BuildConfig.VERSION_NAME}",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = state.deviceName,
                color = TextPrimary,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { onPickDevice() }
            )
            Text(
                text = when {
                    state.bluetoothConnected -> "Connected • ${state.batterySource.badge}"
                    state.detected -> "Nearby • ${state.batterySource.badge}"
                    state.monitoringActive -> "Scanning • Open case or connect AirPods"
                    else -> "Monitoring paused"
                },
                color = TextSecondary,
                fontSize = 13.sp
            )
        }

        Switch(
            checked = state.monitoringActive,
            onCheckedChange = onToggleMonitoring,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BgDark,
                checkedTrackColor = AccentGreen
            )
        )
    }
}

@Composable
private fun BatteryCard(state: AirPodsState, onPreviewPopup: () -> Unit) {
    val leftDisplay = state.leftBattery ?: state.combinedHfpBattery
    val rightDisplay = state.rightBattery ?: state.combinedHfpBattery

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Battery Levels",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.batterySource == BatterySource.HFP && state.leftBattery == null) {
                    Text(
                        text = "Showing Bluetooth HFP level — open case for L/R/Case",
                        color = AccentAmber,
                        fontSize = 11.sp
                    )
                }
            }
            Text(
                text = if (state.lidOpen) "Case Open" else "Popup",
                color = AccentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onPreviewPopup() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            BatteryGauge(
                label = "Left",
                level = leftDisplay,
                charging = state.leftCharging,
                inEar = state.leftInEar
            )
            BatteryGauge(
                label = "Right",
                level = rightDisplay,
                charging = state.rightCharging,
                inEar = state.rightInEar
            )
            BatteryGauge(
                label = "Case",
                level = state.caseBattery,
                charging = state.caseCharging,
                inEar = false
            )
        }
    }
}

@Composable
private fun NoiseControlCard(state: AirPodsState) {
    val context = LocalContext.current
    val aapReady = state.aapStatus == AapStatus.CONNECTED

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Noise Control",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = state.aapStatus.label,
                    color = if (aapReady) AccentGreen else AccentAmber,
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = { PodMonitorService.retryAap(context) }) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Retry AAP Connection",
                    tint = TextSecondary
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NoiseModeChip(
                modifier = Modifier.weight(1f),
                label = "Off",
                icon = Icons.Rounded.NoiseControlOff,
                selected = state.noiseMode == NoiseControlMode.OFF,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.OFF) }
            )
            NoiseModeChip(
                modifier = Modifier.weight(1f),
                label = "Transp.",
                icon = Icons.Rounded.Hearing,
                selected = state.noiseMode == NoiseControlMode.TRANSPARENCY,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.TRANSPARENCY) }
            )
            NoiseModeChip(
                modifier = Modifier.weight(1f),
                label = "Adaptive",
                icon = Icons.Rounded.GraphicEq,
                selected = state.noiseMode == NoiseControlMode.ADAPTIVE,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.ADAPTIVE) }
            )
            NoiseModeChip(
                modifier = Modifier.weight(1f),
                label = "ANC",
                icon = Icons.Rounded.Waves,
                selected = state.noiseMode == NoiseControlMode.ANC,
                enabled = aapReady,
                onClick = { PodMonitorService.sendNoiseMode(context, NoiseControlMode.ANC) }
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Conversation Awareness",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Lowers volume automatically when you speak",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = state.conversationAwareness,
                onCheckedChange = { PodMonitorService.sendConversationAwareness(context, it) }
            )
        }

        if (!aapReady) {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = CardElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Text(
                    text = state.statusNote ?: state.aapStatus.detail,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun MediaAndVolumeCard(audioSyncManager: AudioSyncManager) {
    val context = LocalContext.current
    val audioState by audioSyncManager.audioState.collectAsState()

    // Smooth bidirectional sync: local drag state tracks touch without fighting system broadcasts
    var isDragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(audioState.volume.toFloat()) }

    LaunchedEffect(audioState.volume, isDragging) {
        if (!isDragging) {
            dragValue = audioState.volume.toFloat()
        }
    }

    val maxVol = audioState.maxVolume.coerceAtLeast(1).toFloat()
    val shownVol = if (isDragging) dragValue else audioState.volume.toFloat()
    val pct = ((shownVol / maxVol) * 100f).roundToInt().coerceIn(0, 100)

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Media & Volume",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Synced • $pct%",
                color = AccentGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { MediaControlHelper.previousTrack(context) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CardElevated)
            ) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = TextPrimary)
            }

            IconButton(
                onClick = {
                    MediaControlHelper.togglePlayPause(context)
                    audioSyncManager.refresh()
                },
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(AccentCyan)
            ) {
                Icon(
                    imageVector = if (audioState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = BgDark,
                    modifier = Modifier.size(30.dp)
                )
            }

            IconButton(
                onClick = { MediaControlHelper.nextTrack(context) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CardElevated)
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary)
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { audioSyncManager.adjustVolumeFromUi(AudioManager.ADJUST_LOWER) },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Volume Down", tint = TextSecondary)
            }
            Slider(
                value = shownVol,
                onValueChange = { next ->
                    isDragging = true
                    dragValue = next
                    audioSyncManager.setVolumeFromUi(next.roundToInt())
                },
                onValueChangeFinished = {
                    isDragging = false
                    audioSyncManager.refresh()
                },
                valueRange = 0f..maxVol,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = AccentCyan,
                    activeTrackColor = AccentCyan
                )
            )
            IconButton(
                onClick = { audioSyncManager.adjustVolumeFromUi(AudioManager.ADJUST_RAISE) },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Volume Up", tint = TextSecondary)
            }
            Icon(
                Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = null,
                tint = AccentCyan,
                modifier = Modifier.size(18.dp)
            )
        }

        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { MediaControlHelper.openBluetoothSettings(context) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, BorderSubtle)
        ) {
            Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Bluetooth Devices (Connect / Disconnect)", color = TextPrimary, fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun SmartFeaturesCard(state: AirPodsState) {
    SectionCard {
        Text(
            text = "Smart Features",
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(10.dp))

        FeatureToggleRow(
            title = "Auto Play / Pause (Ear Detection)",
            subtitle = "Pause media when removed, resume when put back in",
            checked = state.autoEarPauseEnabled,
            onCheckedChange = { checked ->
                PodStateStore.update { it.copy(autoEarPauseEnabled = checked) }
            }
        )
        Spacer(Modifier.height(10.dp))
        FeatureToggleRow(
            title = "Lid-Open Popup Card",
            subtitle = "Show battery card when opening the case",
            checked = state.lidPopupEnabled,
            onCheckedChange = { checked ->
                PodStateStore.update { it.copy(lidPopupEnabled = checked) }
            }
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Tip: Tap your AirPods title at the top if you renamed them to pick them manually. Add the PodPulse Home Screen Widget and Quick Settings Tile anytime.",
            color = TextSecondary,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun AppUpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "GitHub Updates",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Installed: v${BuildConfig.VERSION_NAME} • Update in-place",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(
                enabled = !checking && !downloading,
                onClick = {
                    scope.launch {
                        checking = true
                        statusMsg = "Checking GitHub releases..."
                        val result = AppUpdater.checkForUpdate()
                        checking = false
                        result.onSuccess { info ->
                            if (info.isNewer) {
                                availableRelease = info
                                statusMsg = "Update v${info.tagName} available!"
                            } else {
                                availableRelease = null
                                statusMsg = "You're on the latest version (v${BuildConfig.VERSION_NAME})."
                            }
                        }.onFailure { err ->
                            statusMsg = "Update check failed: ${err.message}"
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (checking) "Checking..." else "Check", color = TextPrimary, fontSize = 12.sp)
            }
        }

        statusMsg?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(text = msg, color = if (availableRelease != null) AccentGreen else TextSecondary, fontSize = 12.sp)
        }

        availableRelease?.let { release ->
            Spacer(Modifier.height(10.dp))
            Button(
                enabled = !downloading,
                onClick = {
                    scope.launch {
                        downloading = true
                        statusMsg = "Downloading v${release.tagName}..."
                        val res = AppUpdater.downloadAndInstall(context, release.apkUrl)
                        downloading = false
                        res.onFailure { err ->
                            statusMsg = err.message ?: "Download failed"
                        }.onSuccess {
                            statusMsg = "Installer opened — tap Update!"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = BgDark),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (downloading) "Downloading APK..." else "Install v${release.tagName} In-Place",
                    fontWeight = FontWeight.Bold
                )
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
    val devices = remember { MediaControlHelper.getPairedDevices(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardDark,
        title = { Text("Select Your AirPods", color = TextPrimary) },
        text = {
            if (devices.isEmpty()) {
                Text(
                    "No paired Bluetooth devices found. Pair your AirPods in Android Bluetooth settings first.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    devices.forEach { dev ->
                        val name = try { dev.name ?: dev.address } catch (_: SecurityException) { dev.address }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelect(dev.address) },
                            color = CardElevated,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(name, color = TextPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(dev.address, color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = AccentCyan)
            }
        }
    )
}

@Composable
private fun PermissionBanner(onRequestPermissions: () -> Unit) {
    Surface(
        color = Color(0xFF1F2937),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Bluetooth & Location Access Needed",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Android requires Nearby Devices + Location permission to deliver Apple AirPods BLE battery broadcasts (0x004C) to the app.",
                color = TextSecondary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgDark),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Grant Permissions", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun LocationOffBanner(onOpenLocation: () -> Unit) {
    Surface(
        color = Color(0xFF2B2111),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = AccentAmber)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Location Services Off",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Text(
                    text = "Turn on phone Location so Android delivers AirPods L/R/Case BLE battery scans.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
            TextButton(onClick = onOpenLocation) {
                Text("Enable", color = AccentAmber, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = CardDark,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
private fun BatteryGauge(
    label: String,
    level: Int?,
    charging: Boolean,
    inEar: Boolean
) {
    val progress = ((level ?: 0) / 100f).coerceIn(0f, 1f)
    val ringColor = when {
        level == null -> BorderSubtle
        charging -> AccentAmber
        level <= 20 -> AccentRose
        else -> AccentGreen
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(78.dp)) {
            CircularProgressIndicator(
                progress = { 1f },
                modifier = Modifier.fillMaxSize(),
                color = CardElevated,
                strokeWidth = 7.dp
            )
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxSize(),
                color = ringColor,
                strokeWidth = 7.dp,
                strokeCap = StrokeCap.Round
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (charging) {
                    Icon(
                        Icons.Rounded.BatteryChargingFull,
                        contentDescription = "Charging",
                        tint = AccentAmber,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        Icons.Rounded.Earbuds,
                        contentDescription = null,
                        tint = if (inEar) AccentCyan else TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = level?.let { "$it%" } ?: "--",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = when {
                charging -> "Charging"
                inEar -> "In Ear"
                level != null -> "Ready"
                else -> "Offline"
            },
            color = TextSecondary,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun NoiseModeChip(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected && enabled) AccentCyan else CardElevated
    val fg = if (selected && enabled) BgDark else if (enabled) TextPrimary else TextSecondary

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() },
        color = bg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (selected && enabled) AccentCyan else BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(20.dp))
            Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FeatureToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextSecondary, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BgDark,
                checkedTrackColor = AccentCyan
            )
        )
    }
}
