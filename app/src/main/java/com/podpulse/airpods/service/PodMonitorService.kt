package com.podpulse.airpods.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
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
import com.podpulse.airpods.ble.NoiseControlMode
import com.podpulse.airpods.ble.PodStateStore
import com.podpulse.airpods.media.MediaControlHelper
import com.podpulse.airpods.widget.PodBatteryWidget

class PodMonitorService : Service() {

    companion object {
        private const val TAG = "PodMonitorService"
        private const val NOTIFICATION_ID = 1001
        private const val POPUP_COOLDOWN_MS = 18_000L
        private const val NOTIF_MIN_INTERVAL_MS = 2_500L
        private const val BLE_PROCESS_INTERVAL_MS = 900L
        private const val MIN_VALID_RSSI = -82
        private const val ACTION_BT_BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        const val ACTION_START = "com.podpulse.airpods.ACTION_START"
        const val ACTION_STOP = "com.podpulse.airpods.ACTION_STOP"
        const val ACTION_SET_NOISE_MODE = "com.podpulse.airpods.ACTION_SET_NOISE_MODE"
        const val ACTION_SET_CONV_AWARENESS = "com.podpulse.airpods.ACTION_SET_CONV_AWARENESS"
        const val ACTION_RETRY_AAP = "com.podpulse.airpods.ACTION_RETRY_AAP"
        const val ACTION_SELECT_DEVICE = "com.podpulse.airpods.ACTION_SELECT_DEVICE"
        const val EXTRA_NOISE_MODE = "noise_mode"
        const val EXTRA_CONV_AWARENESS = "conv_awareness"
        const val EXTRA_DEVICE_ADDRESS = "device_address"

        fun start(context: Context) {
            val intent = Intent(context, PodMonitorService::class.java).apply { action = ACTION_START }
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

    private var scanner: BluetoothLeScanner? = null
    private var scanning = false
    private lateinit var aapController: AapController

    private var lastLeftInEar = false
    private var lastRightInEar = false
    private var pausedByEarDetect = false
    private var lastLidOpen = false
    private var lastPopupTimeMs = 0L
    private var lastBleProcessMs = 0L
    private var lastNotifUpdateMs = 0L
    private var lastNotifSignature = ""
    private var strongestRssiSeen = -100
    private var strongestRssiTimeMs = 0L

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState == BluetoothAdapter.STATE_ON) {
                        startBleScan()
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
                    if (locOn && !scanning) startBleScan()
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
                        val hfpBat = MediaControlHelper.getBluetoothBatteryLevel(device)
                        PodStateStore.update {
                            it.copy(
                                detected = true,
                                bluetoothConnected = true,
                                deviceName = safeDeviceName(device) ?: it.deviceName,
                                deviceAddress = device?.address ?: it.deviceAddress,
                                combinedHfpBattery = hfpBat ?: it.combinedHfpBattery,
                                batterySource = if (it.batterySource == BatterySource.NONE && hfpBat != null) {
                                    BatterySource.HFP
                                } else it.batterySource
                            )
                        }
                        device?.let { aapController.connect(it) }
                        refreshNotificationAndWidget(force = true)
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
                                    } else it.batterySource
                                )
                            }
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
            // Ignore weaker neighbor AirPods if a much stronger local beacon was seen recently
            if (now - strongestRssiTimeMs < 8_000L && rssi < strongestRssiSeen - 14) {
                return
            }
            if (rssi >= strongestRssiSeen || now - strongestRssiTimeMs >= 8_000L) {
                strongestRssiSeen = rssi
                strongestRssiTimeMs = now
            }

            // Throttle processing to prevent Binder/UI flood & lag
            val lidJustOpened = parsed.lidOpen && !lastLidOpen
            val earChanged = (parsed.leftInEar != lastLeftInEar) || (parsed.rightInEar != lastRightInEar)
            if (!lidJustOpened && !earChanged && (now - lastBleProcessMs < BLE_PROCESS_INTERVAL_MS)) {
                return
            }
            lastBleProcessMs = now

            val current = PodStateStore.state.value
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

            val updated = current.copy(
                detected = true,
                model = parsed.model,
                deviceName = if (current.deviceName == "AirPods Pro (2nd gen)" && parsed.model.displayName.isNotBlank()) {
                    parsed.model.displayName
                } else current.deviceName,
                leftBattery = leftBat,
                rightBattery = rightBat,
                caseBattery = caseBat,
                leftCharging = parsed.leftCharging,
                rightCharging = parsed.rightCharging,
                caseCharging = parsed.caseCharging,
                leftInEar = parsed.leftInEar,
                rightInEar = parsed.rightInEar,
                lidOpen = parsed.lidOpen,
                batterySource = newSource
            )

            // Only emit to StateFlow when data actually changed — prevents unnecessary Compose recompositions!
            if (updated != current) {
                PodStateStore.update { updated }
            }

            if (current.aapStatus != AapStatus.CONNECTED) {
                handleEarDetectionChange(parsed.leftInEar, parsed.rightInEar)
            }

            if (lidJustOpened && current.lidPopupEnabled && (now - lastPopupTimeMs > POPUP_COOLDOWN_MS)) {
                lastPopupTimeMs = now
                val popupIntent = Intent(this@PodMonitorService, PopupActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                try {
                    startActivity(popupIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to launch lid popup activity", e)
                }
            }
            lastLidOpen = parsed.lidOpen

            refreshNotificationAndWidget()
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed with code $errorCode")
            scanning = false
        }
    }

    override fun onCreate() {
        super.onCreate()
        aapController = AapController(
            onEarDetectionChanged = { left, right ->
                handleEarDetectionChange(left, right)
                refreshNotificationAndWidget()
            },
            onBatteryUpdated = {
                PodStateStore.update { it.copy(batterySource = BatterySource.AAP) }
                refreshNotificationAndWidget()
            }
        )

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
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
                stopBleScan()
                aapController.disconnect()
                PodStateStore.update { it.copy(monitoringActive = false) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_NOISE_MODE -> {
                val name = intent.getStringExtra(EXTRA_NOISE_MODE)
                val mode = NoiseControlMode.entries.firstOrNull { it.name == name }
                if (mode != null) {
                    val sent = aapController.setNoiseControlMode(mode)
                    if (!sent) {
                        PodStateStore.update {
                            it.copy(
                                statusNote = "Noise Control requires an active AAP L2CAP 0x1001 link. " +
                                    "Tap Refresh to retry, or press & hold your AirPods stem."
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
        startBleScan()
        probePairedAirPods(connectAap = true)
        refreshNotificationAndWidget(force = true)
        return START_STICKY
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

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (scanning) return
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = btManager?.adapter ?: return
        if (!adapter.isEnabled) return

        scanner = adapter.bluetoothLeScanner ?: return

        // Match ALL Apple (0x004C) advertisements with empty data/mask so Android never rejects
        // 27-byte AirPods packets due to exact-length filter mismatch.
        val filter = ScanFilter.Builder()
            .setManufacturerData(AirPodsBleParser.APPLE_COMPANY_ID, byteArrayOf(), byteArrayOf())
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .build()

        try {
            scanner?.startScan(listOf(filter), settings, scanCallback)
            scanning = true
            Log.i(TAG, "BLE Apple 0x004C scan started (BALANCED)")
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing BLE scan / location permission", e)
        } catch (e: Exception) {
            Log.w(TAG, "BLE scan failed with filter, trying unfiltered fallback", e)
            try {
                scanner?.startScan(emptyList(), settings, scanCallback)
                scanning = true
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
    }

    private fun probePairedAirPods(connectAap: Boolean) {
        val paired = MediaControlHelper.findPairedAirPods(this) ?: return
        val hfpBat = MediaControlHelper.getBluetoothBatteryLevel(paired)
        val connected = MediaControlHelper.isDeviceConnected(paired) || MediaControlHelper.isBluetoothAudioConnected(this)
        PodStateStore.update {
            it.copy(
                detected = it.detected || connected || hfpBat != null,
                bluetoothConnected = connected,
                deviceName = safeDeviceName(paired) ?: it.deviceName,
                deviceAddress = paired.address,
                combinedHfpBattery = hfpBat ?: it.combinedHfpBattery,
                batterySource = if (it.batterySource == BatterySource.NONE && hfpBat != null) {
                    BatterySource.HFP
                } else it.batterySource
            )
        }
        if (connectAap && connected) {
            aapController.connect(paired)
        }
        refreshNotificationAndWidget()
    }

    private fun handleEarDetectionChange(leftInEar: Boolean, rightInEar: Boolean) {
        val state = PodStateStore.state.value
        if (!state.autoEarPauseEnabled) {
            lastLeftInEar = leftInEar
            lastRightInEar = rightInEar
            return
        }

        val wasAnyInEar = lastLeftInEar || lastRightInEar
        val isAnyInEar = leftInEar || rightInEar

        if (wasAnyInEar && !isAnyInEar) {
            if (MediaControlHelper.isMusicActive(this)) {
                MediaControlHelper.pause(this)
                pausedByEarDetect = true
            }
        } else if (!wasAnyInEar && isAnyInEar && pausedByEarDetect) {
            MediaControlHelper.play(this)
            pausedByEarDetect = false
        }

        lastLeftInEar = leftInEar
        lastRightInEar = rightInEar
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
        return try {
            device?.name
        } catch (_: SecurityException) {
            null
        }
    }

    private fun isSelectedDevice(device: BluetoothDevice?): Boolean {
        val addr = device?.address ?: return false
        val saved = MediaControlHelper.getSelectedDeviceAddress(this) ?: return false
        return addr.equals(saved, ignoreCase = true)
    }

    override fun onDestroy() {
        stopBleScan()
        aapController.release()
        try {
            unregisterReceiver(btReceiver)
        } catch (_: Throwable) {
        }
        PodStateStore.update { it.copy(monitoringActive = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
