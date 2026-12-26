package com.podpulse.airpods.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.podpulse.airpods.MainActivity
import com.podpulse.airpods.PodPulseApp
import com.podpulse.airpods.PopupActivity
import com.podpulse.airpods.R
import com.podpulse.airpods.aap.AapController
import com.podpulse.airpods.ble.AapStatus
import com.podpulse.airpods.ble.AirPodsBleParser
import com.podpulse.airpods.ble.BatterySource
import com.podpulse.airpods.ble.LidState
import com.podpulse.airpods.ble.NoiseControlMode
import com.podpulse.airpods.ble.PodStateStore
import com.podpulse.airpods.media.MediaControlHelper
import com.podpulse.airpods.widget.PodBatteryWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PodMonitorService : Service() {

    companion object {
        private const val TAG = "PodMonitorService"
        private const val NOTIFICATION_ID = 1001
        private const val POPUP_COOLDOWN_MS = 12_000L
        private const val NOTIF_MIN_INTERVAL_MS = 2_500L
        private const val EAR_RESUME_WINDOW_MS = 5 * 60_000L
        private const val MIN_VALID_RSSI = -82
        private const val ACTION_BT_BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        const val ACTION_START = "com.podpulse.airpods.ACTION_START"
        const val ACTION_STOP = "com.podpulse.airpods.ACTION_STOP"
        const val ACTION_SET_NOISE_MODE = "com.podpulse.airpods.ACTION_SET_NOISE_MODE"
        const val ACTION_SET_CONV_AWARENESS = "com.podpulse.airpods.ACTION_SET_CONV_AWARENESS"
        const val ACTION_RETRY_AAP = "com.podpulse.airpods.ACTION_RETRY_AAP"
        const val ACTION_SELECT_DEVICE = "com.podpulse.airpods.ACTION_SELECT_DEVICE"
        const val ACTION_SET_FOREGROUND_SCAN = "com.podpulse.airpods.ACTION_SET_FOREGROUND_SCAN"
        const val EXTRA_NOISE_MODE = "noise_mode"
        const val EXTRA_CONV_AWARENESS = "conv_awareness"
        const val EXTRA_DEVICE_ADDRESS = "device_address"
        const val EXTRA_FOREGROUND_SCAN = "foreground_scan"

        fun start(context: Context, fastScan: Boolean = false) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_FOREGROUND_SCAN, fastScan)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, PodMonitorService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun setForegroundScan(context: Context, fast: Boolean) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_SET_FOREGROUND_SCAN
                putExtra(EXTRA_FOREGROUND_SCAN, fast)
            }
            try {
                context.startService(intent)
            } catch (_: Throwable) {
            }
        }

        fun sendNoiseMode(context: Context, mode: NoiseControlMode) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_SET_NOISE_MODE
                putExtra(EXTRA_NOISE_MODE, mode.name)
            }
            context.startService(intent)
        }

        fun sendConversationAwareness(context: Context, enabled: Boolean) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_SET_CONV_AWARENESS
                putExtra(EXTRA_CONV_AWARENESS, enabled)
            }
            context.startService(intent)
        }

        fun retryAap(context: Context) {
            val intent = Intent(context, PodMonitorService::class.java).apply { action = ACTION_RETRY_AAP }
            context.startService(intent)
        }

        fun selectDevice(context: Context, address: String) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_SELECT_DEVICE
                putExtra(EXTRA_DEVICE_ADDRESS, address)
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanning = false
    private var fastForegroundScan = false
    private var activeScanMode: Int = -1
    private lateinit var aapController: AapController

    private var earBaselineReady = false
    private var lastInEarCount = 0
    private var pausedByEarDetectAtMs = 0L
    private var lastLidState = LidState.UNKNOWN
    private var lastPopupTimeMs = 0L
    private var lastNotifUpdateMs = 0L
    private var lastNotifSignature = ""
    private var strongestRssiSeen = -100
    private var strongestRssiTimeMs = 0L
    private var lastBlePacketMs = 0L

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState == BluetoothAdapter.STATE_ON) {
                        restartBleScan()
                        probePairedAirPods(connectAap = true)
                    } else if (btState == BluetoothAdapter.STATE_OFF) {
                        stopBleScan()
                        aapController.disconnect()
                        PodStateStore.update {
                            it.copy(bluetoothConnected = false, aapStatus = AapStatus.DISCONNECTED)
                        }
                        refreshNotificationAndWidget(force = true)
                    }
                    return
                }
                LocationManager.PROVIDERS_CHANGED_ACTION -> {
                    val locOn = MediaControlHelper.isLocationEnabled(this@PodMonitorService)
                    PodStateStore.update { it.copy(locationServiceEnabled = locOn) }
                    if (locOn && !scanning) restartBleScan()
                    return
                }
            }

            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }

            when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        handleAirPodsConnected(device)
                    }
                }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val connState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    if (connState == BluetoothProfile.STATE_CONNECTED &&
                        (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device))
                    ) {
                        handleAirPodsConnected(device)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        aapController.disconnect()
                        PodStateStore.update {
                            it.copy(
                                bluetoothConnected = false,
                                aapStatus = AapStatus.DISCONNECTED,
                                exactBatteryFromAap = false
                            )
                        }
                        refreshNotificationAndWidget(force = true)
                    }
                }
                ACTION_BT_BATTERY_CHANGED -> {
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        val pct = intent.getIntExtra(EXTRA_BT_BATTERY_LEVEL, -1)
                        if (pct in 0..100) {
                            PodStateStore.update {
                                it.copy(
                                    detected = true,
                                    combinedHfpBattery = pct,
                                    batterySource = if (it.batterySource == BatterySource.NONE) {
                                        BatterySource.HFP
                                    } else it.batterySource,
                                    lastSyncEpochSec = System.currentTimeMillis() / 1000L
                                )
                            }
                            LidOverlayPopup.refreshIfVisible(this@PodMonitorService)
            refreshNotificationAndWidget()
                        }
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result ?: return
            val rssi = result.rssi
            if (rssi < MIN_VALID_RSSI) return

            val mfgData = result.scanRecord?.getManufacturerSpecificData(AirPodsBleParser.APPLE_COMPANY_ID)
                ?: return
            val parsed = AirPodsBleParser.parse(mfgData) ?: return

            val now = System.currentTimeMillis()
            if (now - strongestRssiTimeMs < 6_000L && rssi < strongestRssiSeen - 14) {
                return
            }
            if (rssi >= strongestRssiSeen || now - strongestRssiTimeMs >= 6_000L) {
                strongestRssiSeen = rssi
                strongestRssiTimeMs = now
            }

            // Detect lid-open transition immediately (never throttled)
            val lidJustOpened = parsed.lidState == LidState.OPEN &&
                lastLidState != LidState.OPEN
            if (parsed.lidState != LidState.UNKNOWN) {
                lastLidState = parsed.lidState
            }

            // React immediately to ear-detection transitions (never throttled)
            val current = PodStateStore.state.value
            if (current.aapStatus != AapStatus.CONNECTED) {
                handleEarDetectionChange(parsed.leftInEar, parsed.rightInEar)
            }

            if (lidJustOpened && current.lidPopupEnabled && (now - lastPopupTimeMs > POPUP_COOLDOWN_MS)) {
                lastPopupTimeMs = now
                triggerPopup(subtitle = if (current.bluetoothConnected) "Connected" else "Case opened • Ready to connect")
            }

            // Throttle UI state writes to ~1.5s when steady (instant when any displayed field changes)
            val useAapBat = current.exactBatteryFromAap && current.aapStatus == AapStatus.CONNECTED
            val leftBat = if (useAapBat) current.leftBattery else (parsed.leftBattery ?: current.leftBattery)
            val rightBat = if (useAapBat) current.rightBattery else (parsed.rightBattery ?: current.rightBattery)
            val caseBat = if (useAapBat) current.caseBattery else (parsed.caseBattery ?: current.caseBattery)
            val newSource = when {
                useAapBat -> BatterySource.AAP
                leftBat != null || rightBat != null || caseBat != null -> BatterySource.BLE
                current.combinedHfpBattery != null -> BatterySource.HFP
                else -> BatterySource.NONE
            }

            val lidOpenNow = when (parsed.lidState) {
                LidState.OPEN -> true
                LidState.CLOSED, LidState.NOT_IN_CASE -> false
                LidState.UNKNOWN -> current.lidOpen
            }

            val fieldsChanged =
                leftBat != current.leftBattery ||
                    rightBat != current.rightBattery ||
                    caseBat != current.caseBattery ||
                    parsed.leftCharging != current.leftCharging ||
                    parsed.rightCharging != current.rightCharging ||
                    parsed.caseCharging != current.caseCharging ||
                    parsed.leftInEar != current.leftInEar ||
                    parsed.rightInEar != current.rightInEar ||
                    lidOpenNow != current.lidOpen ||
                    !current.detected

            if (!fieldsChanged && (now - lastBlePacketMs < 2_500L)) {
                return
            }
            lastBlePacketMs = now

            PodStateStore.update {
                it.copy(
                    detected = true,
                    model = parsed.model,
                    deviceName = if (it.deviceName == "AirPods Pro 2" && parsed.model.displayName.isNotBlank()) {
                        parsed.model.displayName
                    } else it.deviceName,
                    leftBattery = leftBat,
                    rightBattery = rightBat,
                    caseBattery = caseBat,
                    leftCharging = parsed.leftCharging,
                    rightCharging = parsed.rightCharging,
                    caseCharging = parsed.caseCharging,
                    leftInEar = parsed.leftInEar,
                    rightInEar = parsed.rightInEar,
                    lidOpen = lidOpenNow,
                    batterySource = newSource,
                    lastSyncEpochSec = now / 1000L
                )
            }

            LidOverlayPopup.refreshIfVisible(this@PodMonitorService)
            refreshNotificationAndWidget()
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed with code $errorCode")
            scanning = false
        }
    }

    override fun onCreate() {
        super.onCreate()
        PodStateStore.loadPrefs(this)

        aapController = AapController(
            onEarDetectionChanged = { left, right ->
                handleEarDetectionChange(left, right)
                LidOverlayPopup.refreshIfVisible(this@PodMonitorService)
            refreshNotificationAndWidget()
            },
            onBatteryUpdated = {
                PodStateStore.update {
                    it.copy(
                        batterySource = BatterySource.AAP,
                        lastSyncEpochSec = System.currentTimeMillis() / 1000L
                    )
                }
                LidOverlayPopup.refreshIfVisible(this@PodMonitorService)
            refreshNotificationAndWidget()
            }
        )

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(ACTION_BT_BATTERY_CHANGED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(btReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(btReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                pollJob?.cancel()
                stopBleScan()
                aapController.disconnect()
                LidOverlayPopup.dismiss(this)
                PodStateStore.update { it.copy(monitoringActive = false) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_FOREGROUND_SCAN -> {
                val wantFast = intent.getBooleanExtra(EXTRA_FOREGROUND_SCAN, false)
                fastForegroundScan = wantFast
                val desiredMode = if (fastForegroundScan) {
                    ScanSettings.SCAN_MODE_LOW_LATENCY
                } else {
                    ScanSettings.SCAN_MODE_BALANCED
                }
                if (!scanning) {
                    startBleScan()
                } else if (activeScanMode != desiredMode) {
                    restartBleScan()
                }
                if (wantFast) {
                    startPeriodicPoll()
                } else {
                    pollJob?.cancel()
                }
                return START_STICKY
            }
            ACTION_SET_NOISE_MODE -> {
                val name = intent.getStringExtra(EXTRA_NOISE_MODE)
                val mode = NoiseControlMode.entries.firstOrNull { it.name == name }
                if (mode != null) {
                    val sent = aapController.setNoiseControlMode(mode)
                    if (!sent) {
                        PodStateStore.update {
                            it.copy(
                                statusNote = "Direct ANC requires Classic L2CAP 0x1001 (rejected by this phone's stock Bluetooth stack). Press & hold an AirPod stem to cycle modes."
                            )
                        }
                    }
                }
                return START_STICKY
            }
            ACTION_SET_CONV_AWARENESS -> {
                val enabled = intent.getBooleanExtra(EXTRA_CONV_AWARENESS, false)
                val sent = aapController.setConversationAwareness(enabled)
                if (!sent) {
                    PodStateStore.update {
                        it.copy(statusNote = "Conversation Awareness requires an active AAP L2CAP 0x1001 link.")
                    }
                }
                return START_STICKY
            }
            ACTION_RETRY_AAP -> {
                probePairedAirPods(connectAap = true)
                return START_STICKY
            }
            ACTION_SELECT_DEVICE -> {
                val addr = intent.getStringExtra(EXTRA_DEVICE_ADDRESS)
                if (addr != null) {
                    MediaControlHelper.saveSelectedDeviceAddress(this, addr)
                    probePairedAirPods(connectAap = true)
                }
                return START_STICKY
            }
        }

        if (intent?.hasExtra(EXTRA_FOREGROUND_SCAN) == true) {
            fastForegroundScan = intent.getBooleanExtra(EXTRA_FOREGROUND_SCAN, false)
        }
        startAsForeground()
        val locOn = MediaControlHelper.isLocationEnabled(this)
        val btAudio = MediaControlHelper.isBluetoothAudioConnected(this)
        PodStateStore.update {
            it.copy(
                monitoringActive = true,
                bluetoothConnected = btAudio,
                locationServiceEnabled = locOn
            )
        }
        val desiredMode = if (fastForegroundScan) {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        } else {
            ScanSettings.SCAN_MODE_BALANCED
        }
        if (!scanning || activeScanMode != desiredMode) {
            restartBleScan()
        }
        if (fastForegroundScan) {
            startPeriodicPoll()
        }
        probePairedAirPods(connectAap = true)
        refreshNotificationAndWidget(force = true)
        return START_STICKY
    }

    private fun startPeriodicPoll() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            while (isActive) {
                probePairedAirPods(connectAap = false)
                delay(4_000L)
            }
        }
    }

    private fun handleAirPodsConnected(device: BluetoothDevice?) {
        val hfpBat = MediaControlHelper.getBluetoothBatteryLevel(device)
        val wasConnected = PodStateStore.state.value.bluetoothConnected
        PodStateStore.update {
            it.copy(
                detected = true,
                bluetoothConnected = true,
                deviceName = safeDeviceName(device) ?: it.deviceName,
                deviceAddress = device?.address ?: it.deviceAddress,
                combinedHfpBattery = hfpBat ?: it.combinedHfpBattery,
                batterySource = if (it.batterySource == BatterySource.NONE && hfpBat != null) {
                    BatterySource.HFP
                } else it.batterySource,
                lastSyncEpochSec = System.currentTimeMillis() / 1000L
            )
        }
        device?.let { aapController.connect(it) }

        val now = System.currentTimeMillis()
        val state = PodStateStore.state.value
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val screenInteractive = pm?.isInteractive ?: true

        if (state.lidPopupEnabled && screenInteractive) {
            if (LidOverlayPopup.isShowing()) {
                LidOverlayPopup.refreshIfVisible(this, subtitleOverride = "Connected")
            } else if (!wasConnected && (now - lastPopupTimeMs > POPUP_COOLDOWN_MS)) {
                lastPopupTimeMs = now
                triggerPopup(subtitle = "Connected")
            }
        }

        refreshNotificationAndWidget(force = true)
    }

    private fun triggerPopup(subtitle: String? = null) {
        if (LidOverlayPopup.canShowOverlay(this)) {
            LidOverlayPopup.show(this, subtitleOverride = subtitle)
        } else {
            // Fallback when app is foregrounded (Android blocks bg activity start without overlay permission)
            val popupIntent = Intent(this, PopupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            try {
                startActivity(popupIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Background popup blocked; grant 'Appear on top' permission.", e)
            }
        }
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun restartBleScan() {
        stopBleScan()
        startBleScan()
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (scanning) return
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = btManager?.adapter ?: return
        if (!adapter.isEnabled) return

        scanner = adapter.bluetoothLeScanner ?: return

        // CAPod-proven exact 27-byte Apple Proximity Pairing filter (0x07, 0x19)
        val data = ByteArray(27).apply {
            this[0] = AirPodsBleParser.PROXIMITY_PAIRING_TYPE
            this[1] = AirPodsBleParser.PAIRING_MESSAGE_LENGTH
        }
        val mask = ByteArray(27).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xFF.toByte()
        }
        val exactFilter = ScanFilter.Builder()
            .setManufacturerData(AirPodsBleParser.APPLE_COMPANY_ID, data, mask)
            .build()

        val scanMode = if (fastForegroundScan) {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        } else {
            ScanSettings.SCAN_MODE_BALANCED
        }

        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .setReportDelay(0L)
            .build()

        try {
            scanner?.startScan(listOf(exactFilter), settings, scanCallback)
            scanning = true
            activeScanMode = scanMode
            Log.i(TAG, "BLE Proximity Pairing scan started (fast=$fastForegroundScan)")
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing BLE scan / location permission", e)
        } catch (e: Exception) {
            // Fallback to broad Apple 0x004C filter if controller rejects 27-byte mask
            try {
                val broadFilter = ScanFilter.Builder()
                    .setManufacturerData(AirPodsBleParser.APPLE_COMPANY_ID, byteArrayOf(), byteArrayOf())
                    .build()
                scanner?.startScan(listOf(broadFilter), settings, scanCallback)
                scanning = true
                activeScanMode = scanMode
            } catch (_: Throwable) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (!scanning) return
        try {
            scanner?.stopScan(scanCallback)
        } catch (_: Throwable) {
        }
        scanning = false
        activeScanMode = -1
    }

    private fun probePairedAirPods(connectAap: Boolean) {
        val paired = MediaControlHelper.findPairedAirPods(this) ?: return
        val hfpBat = MediaControlHelper.getBluetoothBatteryLevel(paired)
        val connected = MediaControlHelper.isDeviceConnected(paired) || MediaControlHelper.isBluetoothAudioConnected(this)
        val nowSec = System.currentTimeMillis() / 1000L

        PodStateStore.update {
            it.copy(
                detected = it.detected || connected || hfpBat != null,
                bluetoothConnected = connected,
                deviceName = safeDeviceName(paired) ?: it.deviceName,
                deviceAddress = paired.address,
                combinedHfpBattery = hfpBat ?: it.combinedHfpBattery,
                batterySource = if (it.batterySource == BatterySource.NONE && hfpBat != null) {
                    BatterySource.HFP
                } else it.batterySource,
                lastSyncEpochSec = if (hfpBat != null) nowSec else it.lastSyncEpochSec
            )
        }
        if (connectAap && connected) {
            aapController.connect(paired)
        }
        refreshNotificationAndWidget()
    }

    /**
     * Auto Play / Pause matching native iOS AirPods behavior:
     * - Removing ANY bud from your ear (2->1 or 1->0) pauses active media.
     * - Putting a bud back in your ear (0->1/2 or 1->2) resumes media if paused by ear detection
     *   within the last 5 minutes.
     */
    private fun handleEarDetectionChange(leftInEar: Boolean, rightInEar: Boolean) {
        val currentCount = (if (leftInEar) 1 else 0) + (if (rightInEar) 1 else 0)
        if (!earBaselineReady) {
            earBaselineReady = true
            lastInEarCount = currentCount
            return
        }

        if (currentCount == lastInEarCount) return

        val state = PodStateStore.state.value
        val now = System.currentTimeMillis()
        if (state.autoEarPauseEnabled && state.bluetoothConnected) {
            if (currentCount < lastInEarCount) {
                // User removed an AirPod from ear -> pause if media is playing
                if (MediaControlHelper.isMusicActive(this)) {
                    MediaControlHelper.pause(this)
                    pausedByEarDetectAtMs = now
                }
            } else if (currentCount > lastInEarCount) {
                // User put AirPod back in ear -> resume if we paused it recently
                if (pausedByEarDetectAtMs > 0L && (now - pausedByEarDetectAtMs) < EAR_RESUME_WINDOW_MS) {
                    MediaControlHelper.play(this)
                    pausedByEarDetectAtMs = 0L
                }
            }
        }

        lastInEarCount = currentCount
    }

    private fun refreshNotificationAndWidget(force: Boolean = false) {
        val s = PodStateStore.state.value
        val sig = "${s.deviceName}|${s.detected}|${s.bluetoothConnected}|${PodStateStore.batterySummaryText(s)}"
        val now = System.currentTimeMillis()
        if (!force && sig == lastNotifSignature) return
        if (!force && (now - lastNotifUpdateMs < NOTIF_MIN_INTERVAL_MS)) return

        lastNotifSignature = sig
        lastNotifUpdateMs = now

        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
        PodBatteryWidget.updateAllWidgets(this)
    }

    private fun buildNotification(): Notification {
        val s = PodStateStore.state.value
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (s.detected) s.deviceName else "PodPulse • Listening for AirPods"
        val text = if (s.detected) {
            PodStateStore.batterySummaryText(s)
        } else {
            "Open your AirPods Pro 2 case or connect via Bluetooth"
        }

        return NotificationCompat.Builder(this, PodPulseApp.CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_airpods)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String? {
        return try { device?.name } catch (_: SecurityException) { null }
    }

    private fun isSelectedDevice(device: BluetoothDevice?): Boolean {
        val addr = device?.address ?: return false
        val saved = MediaControlHelper.getSelectedDeviceAddress(this) ?: return false
        return addr.equals(saved, ignoreCase = true)
    }

    override fun onDestroy() {
        pollJob?.cancel()
        serviceScope.cancel()
        stopBleScan()
        aapController.release()
        LidOverlayPopup.dismiss(this)
        try { unregisterReceiver(btReceiver) } catch (_: Throwable) {}
        PodStateStore.update { it.copy(monitoringActive = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
