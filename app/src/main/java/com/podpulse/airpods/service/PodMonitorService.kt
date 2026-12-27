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
import com.podpulse.airpods.ble.AirPodsModel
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
        private const val MIN_VALID_RSSI = -84

        // Android BtGatt.ScanManager silently downgrades scans to OPPORTUNISTIC after 30 min
        // and blocks >5 scan starts in 30s (SCAN_FAILED_SCANNING_TOO_FREQUENTLY = 6).
        private const val SCAN_REFRESH_INTERVAL_MS = 18 * 60_000L
        private const val SCAN_CONNECT_STALE_MS = 10 * 60_000L
        private const val SCAN_RESTART_GAP_MS = 400L
        private const val COLD_START_SETTLE_MS = 350L
        private const val BG_DOWNGRADE_DEBOUNCE_MS = 15_000L
        private const val RATE_LIMIT_WINDOW_MS = 35_000L
        private const val MAX_SCANS_PER_WINDOW = 4
        private const val WATCHDOG_CONNECTED_NO_DATA_MS = 4_500L
        private const val WATCHDOG_STALE_PACKET_MS = 14_000L
        private const val WATCHDOG_RECOVERY_COOLDOWN_MS = 12_000L
        private const val SCREEN_UNLOCK_STALE_SCAN_MS = 10 * 60_000L
        private const val DISCONNECT_BLE_IGNORE_MS = 8_000L
        private const val NEARBY_IDLE_EXPIRE_MS = 20_000L
        private const val ERR_SCAN_OUT_OF_HW_RESOURCES = 5
        private const val ERR_SCAN_TOO_FREQUENTLY = 6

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

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var pollJob: Job? = null
    private var watchdogJob: Job? = null
    private var scanTransitionJob: Job? = null
    private var bgDowngradeJob: Job? = null

    private var activeScanCallback: ScanCallback? = null
    private var scanGeneration = 0L
    private var scanning = false
    private var fastForegroundScan = false
    private var activeScanMode: Int = -1
    private val recentScanStartTimes = ArrayDeque<Long>()

    private var lastScanStartedMs = 0L
    private var lastAnyValidBlePacketMs = 0L
    private var lastWatchdogRestartMs = 0L
    private var lastBleUiWriteMs = 0L
    private var lastDisconnectedAtMs = 0L

    private var lastDominantModel: AirPodsModel? = null
    private var lastDominantModelRssi = -100
    private var lastDominantModelTimeMs = 0L

    private lateinit var aapController: AapController

    private var earBaselineReady = false
    private var lastInEarCount = 0
    private var pausedByEarDetectAtMs = 0L
    private var lastLidState = LidState.UNKNOWN
    private var lastPopupTimeMs = 0L
    private var lastNotifUpdateMs = 0L
    private var lastNotifSignature = ""

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState == BluetoothAdapter.STATE_ON) {
                        scheduleScanRestart(reason = "bt-turned-on", delayMs = 600L)
                        probePairedAirPods(connectAap = true)
                    } else if (btState == BluetoothAdapter.STATE_OFF) {
                        cancelPendingScanJobs()
                        stopBleScanImmediate()
                        handleAirPodsDisconnected()
                    }
                    return
                }
                LocationManager.PROVIDERS_CHANGED_ACTION -> {
                    val locOn = MediaControlHelper.isLocationEnabled(this@PodMonitorService)
                    PodStateStore.update { it.copy(locationServiceEnabled = locOn) }
                    if (locOn && !scanning) {
                        scheduleScanRestart(reason = "location-enabled", delayMs = 400L)
                    }
                    return
                }
                Intent.ACTION_USER_PRESENT -> {
                    val now = System.currentTimeMillis()
                    val scanOld = lastScanStartedMs == 0L || (now - lastScanStartedMs) >= SCREEN_UNLOCK_STALE_SCAN_MS
                    if (!scanning || scanOld) {
                        scheduleScanRestart(reason = "screen-unlock", delayMs = 400L)
                    }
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
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        if (connState == BluetoothProfile.STATE_CONNECTED) {
                            handleAirPodsConnected(device)
                        } else if (connState == BluetoothProfile.STATE_DISCONNECTED) {
                            handleAirPodsDisconnected()
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        handleAirPodsDisconnected()
                    }
                }
                ACTION_BT_BATTERY_CHANGED -> {
                    if (MediaControlHelper.isAirPodsDevice(device) || isSelectedDevice(device)) {
                        val pct = intent.getIntExtra(EXTRA_BT_BATTERY_LEVEL, -1)
                        val isConn = (device != null && MediaControlHelper.isDeviceConnected(device)) ||
                            PodStateStore.state.value.bluetoothConnected
                        if (pct in 0..100 && isConn) {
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
                        } else if (pct < 0 && !isConn) {
                            handleAirPodsDisconnected()
                        }
                    }
                }
            }
        }
    }

    private fun createScanCallback(generation: Long): ScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            if (generation != scanGeneration) return
            result ?: return
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            if (generation != scanGeneration) return
            results?.forEach { handleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            if (generation != scanGeneration) return
            Log.w(TAG, "BLE scan failed (code=$errorCode); scheduling recovery")
            scanning = false
            activeScanCallback = null
            activeScanMode = -1

            val retryDelayMs = if (errorCode == ERR_SCAN_TOO_FREQUENTLY) {
                8_500L
            } else {
                2_500L
            }
            scheduleScanRestart(reason = "onScanFailed-$errorCode", delayMs = retryDelayMs, forceReplacePending = true)
        }
    }

    private fun handleScanResult(result: ScanResult) {
        val rssi = result.rssi
        if (rssi < MIN_VALID_RSSI) return

        val mfgData = result.scanRecord?.getManufacturerSpecificData(AirPodsBleParser.APPLE_COMPANY_ID)
            ?: return
        val parsed = AirPodsBleParser.parse(mfgData) ?: return

        val now = System.currentTimeMillis()

        // Only reject a DIFFERENT nearby AirPods model that is significantly weaker;
        // NEVER reject weaker packets of the same model (e.g. your own bud in-ear at -62 dBm
        // while your open charging case sits right next to the phone at -38 dBm!).
        val domModel = lastDominantModel
        if (domModel != null &&
            domModel != parsed.model &&
            (now - lastDominantModelTimeMs) < 5_000L &&
            rssi < lastDominantModelRssi - 16
        ) {
            return
        }
        if (domModel == null || domModel == parsed.model || rssi >= lastDominantModelRssi || (now - lastDominantModelTimeMs) >= 5_000L) {
            lastDominantModel = parsed.model
            lastDominantModelRssi = rssi
            lastDominantModelTimeMs = now
        }

        // Mark scanner healthy BEFORE any UI write throttle
        lastAnyValidBlePacketMs = now

        val current = PodStateStore.state.value

        // When disconnected, ignore lid-closed / post-disconnect trailing packets so the UI stays on
        // "No data" instead of resurfacing outdated numbers after closing the case or disconnecting.
        if (!current.bluetoothConnected) {
            val justDisconnected = (now - lastDisconnectedAtMs) < DISCONNECT_BLE_IGNORE_MS
            if (parsed.lidState == LidState.CLOSED || (justDisconnected && parsed.lidState != LidState.OPEN)) {
                return
            }
        }

        // Detect lid-open transition immediately (never throttled)
        val lidJustOpened = parsed.lidState == LidState.OPEN &&
            lastLidState != LidState.OPEN
        if (parsed.lidState != LidState.UNKNOWN) {
            lastLidState = parsed.lidState
        }

        // React immediately to ear-detection transitions (never throttled)
        if (current.aapStatus != AapStatus.CONNECTED) {
            handleEarDetectionChange(parsed.leftInEar, parsed.rightInEar)
        }

        if (lidJustOpened && current.lidPopupEnabled && (now - lastPopupTimeMs > POPUP_COOLDOWN_MS)) {
            lastPopupTimeMs = now
            triggerPopup(subtitle = if (current.bluetoothConnected) "Connected" else "Case opened • Ready to connect")
        }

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

        if (!fieldsChanged && (now - lastBleUiWriteMs < 2_500L)) {
            return
        }
        lastBleUiWriteMs = now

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
            addAction(Intent.ACTION_USER_PRESENT)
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
                watchdogJob?.cancel()
                cancelPendingScanJobs()
                stopBleScanImmediate()
                handleAirPodsDisconnected()
                PodStateStore.update { it.copy(monitoringActive = false) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_FOREGROUND_SCAN -> {
                val wantFast = intent.getBooleanExtra(EXTRA_FOREGROUND_SCAN, false)
                fastForegroundScan = wantFast
                startScanWatchdog()
                if (wantFast) {
                    bgDowngradeJob?.cancel()
                    startPeriodicPoll()
                    probePairedAirPods(connectAap = false)
                    val now = System.currentTimeMillis()
                    val state = PodStateStore.state.value
                    val packetsFresh = lastAnyValidBlePacketMs > 0L && (now - lastAnyValidBlePacketMs) < 5_000L
                    val connectedNoData = state.bluetoothConnected &&
                        state.leftBattery == null &&
                        state.rightBattery == null &&
                        (now - lastScanStartedMs) > 2_500L
                    // Never kill a healthy scan that is already delivering packets;
                    // restart only if scanner stopped, mode needs boosting without fresh data, or connected with no battery yet.
                    if (!scanning || connectedNoData || (!packetsFresh && activeScanMode != ScanSettings.SCAN_MODE_LOW_LATENCY)) {
                        scheduleScanRestart(reason = "foreground-enter", delayMs = SCAN_RESTART_GAP_MS)
                    }
                } else {
                    pollJob?.cancel()
                    bgDowngradeJob?.cancel()
                    bgDowngradeJob = mainScope.launch {
                        delay(BG_DOWNGRADE_DEBOUNCE_MS)
                        if (!fastForegroundScan && scanning && activeScanMode != ScanSettings.SCAN_MODE_BALANCED) {
                            scheduleScanRestart(reason = "background-downgrade", delayMs = SCAN_RESTART_GAP_MS)
                        }
                    }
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
            if (fastForegroundScan) bgDowngradeJob?.cancel()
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

        val desiredMode = desiredScanMode()
        if (!scanning) {
            // Brief settle delay on cold start (critical after APK update while old process's BT Binder client releases)
            val delayMs = if (lastScanStartedMs == 0L) COLD_START_SETTLE_MS else SCAN_RESTART_GAP_MS
            scheduleScanRestart(reason = "service-start", delayMs = delayMs)
        } else if (activeScanMode != desiredMode) {
            scheduleScanRestart(reason = "service-mode-sync", delayMs = SCAN_RESTART_GAP_MS)
        }

        startScanWatchdog()
        if (fastForegroundScan) {
            startPeriodicPoll()
        }
        probePairedAirPods(connectAap = true)
        refreshNotificationAndWidget(force = true)
        return START_STICKY
    }

    private fun desiredScanMode(): Int = if (fastForegroundScan) {
        ScanSettings.SCAN_MODE_LOW_LATENCY
    } else {
        ScanSettings.SCAN_MODE_BALANCED
    }

    private fun startPeriodicPoll() {
        pollJob?.cancel()
        pollJob = ioScope.launch {
            while (isActive) {
                probePairedAirPods(connectAap = false)
                delay(4_000L)
            }
        }
    }

    /**
     * Self-healing BLE watchdog:
     * 1. Recycles the scan every 18 min before Android's 30-min opportunistic downgrade kicks in.
     * 2. Detects stalled / silent scans (e.g. right after an APK update or after case-open) when
     *    AirPods are connected or the app is open, alternates between compact 2-byte (0x07,0x19)
     *    and broad Apple (0x004C) filters, and restarts with a brand-new ScanCallback.
     */
    private fun startScanWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = mainScope.launch {
            while (isActive) {
                val state = PodStateStore.state.value
                val activeContext = fastForegroundScan || state.bluetoothConnected || !state.detected
                delay(if (activeContext) 5_000L else 20_000L)

                val btAdapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                if (btAdapter == null || !btAdapter.isEnabled) continue
                if (scanTransitionJob?.isActive == true) continue

                val now = System.currentTimeMillis()

                // 0. Expire stale nearby-only battery data when disconnected & case closed / out of range
                if (!state.bluetoothConnected &&
                    state.detected &&
                    lastAnyValidBlePacketMs > 0L &&
                    (now - lastAnyValidBlePacketMs) >= NEARBY_IDLE_EXPIRE_MS
                ) {
                    clearBatteryTelemetry()
                }

                // 1. Scanner died or never started
                if (!scanning) {
                    scheduleScanRestart(reason = "watchdog-not-scanning", delayMs = SCAN_RESTART_GAP_MS)
                    continue
                }

                // 2. Proactive anti-opportunistic refresh every 18 minutes
                if (lastScanStartedMs > 0L && (now - lastScanStartedMs) >= SCAN_REFRESH_INTERVAL_MS) {
                    scheduleScanRestart(reason = "watchdog-18min-refresh", delayMs = SCAN_RESTART_GAP_MS)
                    continue
                }

                // 3. Stale-packet detection ONLY while AirPods are actually Bluetooth-connected.
                // Never thrash scan restarts when AirPods are closed/disconnected.
                if (state.bluetoothConnected) {
                    val scanAge = now - lastScanStartedMs
                    val sinceLastPacket = if (lastAnyValidBlePacketMs > 0L) {
                        now - lastAnyValidBlePacketMs
                    } else {
                        scanAge
                    }
                    val missingBattery = state.leftBattery == null && state.rightBattery == null
                    val staleThreshold = if (missingBattery) {
                        WATCHDOG_CONNECTED_NO_DATA_MS
                    } else {
                        WATCHDOG_STALE_PACKET_MS
                    }
                    val cooldownOk = (now - lastWatchdogRestartMs) >= WATCHDOG_RECOVERY_COOLDOWN_MS

                    if (scanAge >= staleThreshold && sinceLastPacket >= staleThreshold && cooldownOk) {
                        lastWatchdogRestartMs = now
                        Log.i(
                            TAG,
                            "BLE watchdog detected stale connected scan (no packet for ${sinceLastPacket}ms, missingBat=$missingBattery); recycling"
                        )
                        scheduleScanRestart(reason = "watchdog-connected-stale", delayMs = SCAN_RESTART_GAP_MS)
                    }
                }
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

        // Ensure BLE scanner is fresh when AirPods connect (e.g. opening case or switching from another device)
        val now = System.currentTimeMillis()
        val scanTooOld = lastScanStartedMs == 0L || (now - lastScanStartedMs) >= SCAN_CONNECT_STALE_MS
        val packetStale = lastAnyValidBlePacketMs == 0L || (now - lastAnyValidBlePacketMs) >= 5_000L
        val missingBattery = PodStateStore.state.value.leftBattery == null && PodStateStore.state.value.rightBattery == null
        if (!scanning || scanTooOld || (packetStale && missingBattery)) {
            scheduleScanRestart(reason = "airpods-connected", delayMs = SCAN_RESTART_GAP_MS)
        }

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

    private fun handleAirPodsDisconnected() {
        aapController.disconnect()
        earBaselineReady = false
        lastInEarCount = 0
        pausedByEarDetectAtMs = 0L
        lastLidState = LidState.UNKNOWN
        lastDisconnectedAtMs = System.currentTimeMillis()
        clearBatteryTelemetry()
    }

    private fun clearBatteryTelemetry() {
        PodStateStore.update {
            it.copy(
                detected = false,
                bluetoothConnected = false,
                leftBattery = null,
                rightBattery = null,
                caseBattery = null,
                combinedHfpBattery = null,
                leftCharging = false,
                rightCharging = false,
                caseCharging = false,
                leftInEar = false,
                rightInEar = false,
                lidOpen = false,
                exactBatteryFromAap = false,
                batterySource = BatterySource.NONE,
                aapStatus = AapStatus.DISCONNECTED,
                lastSyncEpochSec = 0L
            )
        }
        LidOverlayPopup.dismiss(this)
        refreshNotificationAndWidget(force = true)
    }

    private fun triggerPopup(subtitle: String? = null) {
        if (LidOverlayPopup.canShowOverlay(this)) {
            LidOverlayPopup.show(this, subtitleOverride = subtitle)
        } else {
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

    private fun cancelPendingScanJobs() {
        scanTransitionJob?.cancel()
        scanTransitionJob = null
        bgDowngradeJob?.cancel()
        bgDowngradeJob = null
    }

    /**
     * Serialized, rate-limit-safe BLE scan restart:
     * - If a restart is already pending (e.g. ACL_CONNECTED followed 150ms later by A2DP_CONNECTED),
     *   coalesces into the in-flight restart instead of cancelling and re-delaying it.
     * - Checks Android's 5-starts-per-30s rate limit BEFORE stopping the current scan, so an active
     *   scanner is NEVER killed and left blind waiting for a rate-limit slot.
     * - Stops the old ScanCallback, waits 400ms for GattService teardown, and starts a brand-new ScanCallback.
     */
    private fun scheduleScanRestart(
        reason: String,
        delayMs: Long = SCAN_RESTART_GAP_MS,
        forceReplacePending: Boolean = false
    ) {
        if (!forceReplacePending && scanTransitionJob?.isActive == true) {
            return
        }
        scanTransitionJob?.cancel()
        scanTransitionJob = mainScope.launch {
            val now = System.currentTimeMillis()
            while (recentScanStartTimes.isNotEmpty() && (now - recentScanStartTimes.first()) > RATE_LIMIT_WINDOW_MS) {
                recentScanStartTimes.removeFirst()
            }

            // Wait for a rate-limit slot BEFORE stopping any currently running scan!
            if (recentScanStartTimes.size >= MAX_SCANS_PER_WINDOW) {
                val oldest = recentScanStartTimes.first()
                val slotWait = (oldest + RATE_LIMIT_WINDOW_MS + 500L) - now
                if (slotWait > 0L) {
                    delay(slotWait)
                }
            }

            if (scanning) {
                stopBleScanImmediate()
            }

            delay(delayMs.coerceAtLeast(SCAN_RESTART_GAP_MS))
            startBleScanImmediate(reason)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScanImmediate(reason: String) {
        if (scanning) return
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = btManager?.adapter ?: return
        if (!adapter.isEnabled) return

        val freshScanner = adapter.bluetoothLeScanner ?: return
        val scanMode = desiredScanMode()

        // IMPORTANT: Samsung One UI silently drops ScanFilters with empty manufacturer data arrays.
        // Always supply a non-empty Apple Proximity Pairing (0x07, 0x19) prefix + mask.
        val compactFilter = ScanFilter.Builder()
            .setManufacturerData(
                AirPodsBleParser.APPLE_COMPANY_ID,
                byteArrayOf(AirPodsBleParser.PROXIMITY_PAIRING_TYPE, AirPodsBleParser.PAIRING_MESSAGE_LENGTH),
                byteArrayOf(0xFF.toByte(), 0xFF.toByte())
            )
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setReportDelay(0L)
            .build()

        val gen = ++scanGeneration
        val callback = createScanCallback(gen)

        try {
            freshScanner.startScan(listOf(compactFilter), settings, callback)
            activeScanCallback = callback
            scanning = true
            activeScanMode = scanMode
            val now = System.currentTimeMillis()
            lastScanStartedMs = now
            recentScanStartTimes.addLast(now)
            Log.i(TAG, "BLE scan started (reason=$reason, mode=$scanMode, gen=$gen)")
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing BLE scan / location permission", e)
        } catch (e: Exception) {
            Log.w(TAG, "Compact BLE scan start threw (${e.message}); trying 27-byte filter fallback", e)
            try {
                val paddedData = ByteArray(27).apply {
                    this[0] = AirPodsBleParser.PROXIMITY_PAIRING_TYPE
                    this[1] = AirPodsBleParser.PAIRING_MESSAGE_LENGTH
                }
                val paddedMask = ByteArray(27).apply {
                    this[0] = 0xFF.toByte()
                    this[1] = 0xFF.toByte()
                }
                val paddedFilter = ScanFilter.Builder()
                    .setManufacturerData(AirPodsBleParser.APPLE_COMPANY_ID, paddedData, paddedMask)
                    .build()
                val fallbackGen = ++scanGeneration
                val fallbackCb = createScanCallback(fallbackGen)
                freshScanner.startScan(listOf(paddedFilter), settings, fallbackCb)
                activeScanCallback = fallbackCb
                scanning = true
                activeScanMode = scanMode
                val now = System.currentTimeMillis()
                lastScanStartedMs = now
                recentScanStartTimes.addLast(now)
            } catch (t: Throwable) {
                Log.w(TAG, "BLE fallback scan start also failed", t)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScanImmediate() {
        val cb = activeScanCallback
        activeScanCallback = null
        scanning = false
        activeScanMode = -1
        scanGeneration++
        if (cb == null) return
        try {
            val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            btManager?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Throwable) {
        }
    }

    private fun probePairedAirPods(connectAap: Boolean) {
        val paired = MediaControlHelper.findPairedAirPods(this) ?: return
        val wasConnected = PodStateStore.state.value.bluetoothConnected
        val connected = MediaControlHelper.isDeviceConnected(paired) || MediaControlHelper.isBluetoothAudioConnected(this)

        if (!connected) {
            if (wasConnected) {
                handleAirPodsDisconnected()
            } else {
                PodStateStore.update {
                    it.copy(
                        deviceName = safeDeviceName(paired) ?: it.deviceName,
                        deviceAddress = paired.address
                    )
                }
            }
            return
        }

        val hfpBat = MediaControlHelper.getBluetoothBatteryLevel(paired)
        val nowSec = System.currentTimeMillis() / 1000L

        PodStateStore.update {
            it.copy(
                detected = true,
                bluetoothConnected = true,
                deviceName = safeDeviceName(paired) ?: it.deviceName,
                deviceAddress = paired.address,
                combinedHfpBattery = hfpBat ?: it.combinedHfpBattery,
                batterySource = if (it.batterySource == BatterySource.NONE && hfpBat != null) {
                    BatterySource.HFP
                } else it.batterySource,
                lastSyncEpochSec = if (hfpBat != null) nowSec else it.lastSyncEpochSec
            )
        }
        if (connectAap) {
            aapController.connect(paired)
        }
        if (!wasConnected) {
            val s = PodStateStore.state.value
            val now = System.currentTimeMillis()
            val missingBat = s.leftBattery == null && s.rightBattery == null
            val stale = lastAnyValidBlePacketMs == 0L || (now - lastAnyValidBlePacketMs) >= 5_000L
            if (!scanning || (missingBat && stale)) {
                mainScope.launch {
                    scheduleScanRestart(reason = "probe-newly-connected", delayMs = SCAN_RESTART_GAP_MS)
                }
            }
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
        val btAudioLive = state.bluetoothConnected || MediaControlHelper.isBluetoothAudioConnected(this)
        val now = System.currentTimeMillis()
        if (state.autoEarPauseEnabled && btAudioLive) {
            if (currentCount < lastInEarCount) {
                if (MediaControlHelper.isMusicActive(this)) {
                    MediaControlHelper.pause(this)
                    pausedByEarDetectAtMs = now
                }
            } else if (currentCount > lastInEarCount) {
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

        val title = if (s.detected) s.deviceName else "${s.deviceName} • Disconnected"
        val text = if (s.detected) {
            PodStateStore.batterySummaryText(s)
        } else {
            "No data • Open case or connect via Bluetooth"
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
        watchdogJob?.cancel()
        cancelPendingScanJobs()
        stopBleScanImmediate()
        ioScope.cancel()
        mainScope.cancel()
        aapController.release()
        LidOverlayPopup.dismiss(this)
        try { unregisterReceiver(btReceiver) } catch (_: Throwable) {}
        PodStateStore.update { it.copy(monitoringActive = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
