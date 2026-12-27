package com.podpulse.airpods.aap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.podpulse.airpods.ble.AapStatus
import com.podpulse.airpods.ble.NoiseControlMode
import com.podpulse.airpods.ble.PodStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Apple Accessory Protocol (AAP / AACP) controller over Bluetooth Classic L2CAP PSM 0x1001.
 *
 * Uses HiddenApiBypass to open Classic L2CAP PSM 0x1001, starts the input stream reader
 * BEFORE sending the handshake so zero early notifications are missed, parses multi-frame
 * concatenated L2CAP reads cleanly, and retries notification subscription if battery telemetry
 * hasn't arrived yet.
 */
class AapController(
    private val onEarDetectionChanged: (leftInEar: Boolean, rightInEar: Boolean) -> Unit,
    private val onBatteryUpdated: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var sessionJob: Job? = null
    private var connectedAddress: String? = null

    @Volatile private var receivedBatteryPacket = false
    @Volatile private var rxFrameCount = 0
    @Volatile private var rxBatteryCount = 0

    companion object {
        private const val TAG = "PodPulseAAP"
        private const val AAP_PSM = 0x1001
        private const val TYPE_L2CAP = 3 // BluetoothSocket.TYPE_L2CAP

        // 1. AAP Handshake
        private val HANDSHAKE_PACKET = byteArrayOf(
            0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )

        // 2. Enable Pro 2 features (Adaptive Audio + Conversation Awareness)
        private val SET_FEATURES_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x4D, 0x00,
            0xFF.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )

        // 3. Subscribe to battery, ear-detection, and listening-mode notifications
        private val REQUEST_NOTIFICATIONS_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x0F, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )

        // Alternate mask used by some AirPods Pro 2 firmware builds
        private val REQUEST_NOTIFICATIONS_ALT = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x0F, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0xFF.toByte()
        )
    }

    val isConnected: Boolean
        get() = socket?.isConnected == true && outputStream != null

    val isConnectingOrConnected: Boolean
        get() = isConnected || sessionJob?.isActive == true

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice, forceReconnect: Boolean = false) {
        // Do NOT tear down an in-flight connection when ACL_CONNECTED and A2DP_CONNECTED fire 150ms apart
        if (!forceReconnect && connectedAddress == device.address && isConnectingOrConnected) {
            if (isConnected && !receivedBatteryPacket) {
                scope.launch {
                    writePacket(REQUEST_NOTIFICATIONS_PACKET)
                    delay(120)
                    writePacket(REQUEST_NOTIFICATIONS_ALT)
                }
            }
            return
        }
        disconnect()

        connectedAddress = device.address
        receivedBatteryPacket = false
        rxFrameCount = 0
        rxBatteryCount = 0

        PodStateStore.update {
            it.copy(
                aapStatus = AapStatus.CONNECTING,
                deviceAddress = device.address,
                statusNote = "Opening Bluetooth Classic L2CAP 0x1001..."
            )
        }

        sessionJob = scope.launch {
            val attempts = listOf(
                "createL2capSocket" to { invokeCreateL2cap(device, secure = true) },
                "createInsecureL2capSocket" to { invokeCreateL2cap(device, secure = false) },
                "BluetoothSocket(enc)" to { createSocketDirect(device, encrypted = true) },
                "BluetoothSocket(raw)" to { createSocketDirect(device, encrypted = false) }
            )

            var lastError = "No Classic L2CAP API available"
            var connectedSocket: BluetoothSocket? = null

            for ((label, creator) in attempts) {
                if (!isActive) return@launch
                val candidate = try {
                    creator()
                } catch (t: Throwable) {
                    lastError = "$label: ${t.cause?.message ?: t.message ?: t.javaClass.simpleName}"
                    Log.i(TAG, "Socket creation failed ($lastError)")
                    null
                } ?: continue

                try {
                    candidate.connect()
                    connectedSocket = candidate
                    Log.i(TAG, "Connected AAP L2CAP via $label")
                    break
                } catch (e: IOException) {
                    lastError = "$label connect failed: ${e.message ?: "stack rejected PSM 0x1001"}"
                    Log.i(TAG, lastError)
                    try {
                        candidate.close()
                    } catch (_: Throwable) {
                    }
                } catch (e: SecurityException) {
                    lastError = "Bluetooth Connect permission denied"
                    try {
                        candidate.close()
                    } catch (_: Throwable) {
                    }
                    break
                }
            }

            if (connectedSocket == null) {
                val androidVer = Build.VERSION.RELEASE
                PodStateStore.update {
                    it.copy(
                        aapStatus = AapStatus.UNAVAILABLE,
                        statusNote = "Your phone's Bluetooth stack (Android $androidVer) rejected Classic L2CAP 0x1001 ($lastError). " +
                            "Battery, ear detection & media sync work normally; press & hold an AirPod stem to switch ANC/Transparency/Adaptive."
                    )
                }
                return@launch
            }

            socket = connectedSocket
            outputStream = connectedSocket.outputStream

            PodStateStore.update {
                it.copy(
                    aapStatus = AapStatus.CONNECTED,
                    statusNote = "AAP L2CAP 0x1001 connected — live ANC & 1% battery active"
                )
            }

            // Launch handshake + notification subscription in parallel AFTER starting readLoop,
            // so early battery & ear-detection frames are never dropped or piled up before reading.
            val initJob = launch {
                delay(100)
                writePacket(HANDSHAKE_PACKET)
                delay(150)
                writePacket(SET_FEATURES_PACKET)
                delay(150)
                writePacket(REQUEST_NOTIFICATIONS_PACKET)

                // If no battery notification arrived within 2s, retry both notification masks
                delay(2_000)
                if (isActive && isConnected && !receivedBatteryPacket) {
                    Log.i(TAG, "No AAP 0x04 battery yet after 2s; retrying notification subscription")
                    writePacket(REQUEST_NOTIFICATIONS_ALT)
                    delay(200)
                    writePacket(REQUEST_NOTIFICATIONS_PACKET)
                }

                // One more retry at 5s for slow device switches (e.g. Mac/iPad -> Android)
                delay(3_000)
                if (isActive && isConnected && !receivedBatteryPacket) {
                    Log.i(TAG, "No AAP 0x04 battery yet after 5s; re-running handshake + subscribe")
                    writePacket(HANDSHAKE_PACKET)
                    delay(150)
                    writePacket(REQUEST_NOTIFICATIONS_PACKET)
                    delay(150)
                    writePacket(REQUEST_NOTIFICATIONS_ALT)
                }
            }

            try {
                readLoop(connectedSocket.inputStream)
            } finally {
                initJob.cancel()
            }
        }
    }

    fun setNoiseControlMode(mode: NoiseControlMode): Boolean {
        if (!isConnected) return false
        val packet = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x09, 0x00,
            0x0D, mode.protocolByte, 0x00, 0x00, 0x00
        )
        scope.launch {
            if (writePacket(packet)) {
                PodStateStore.update { it.copy(noiseMode = mode) }
            }
        }
        return true
    }

    fun setConversationAwareness(enabled: Boolean): Boolean {
        if (!isConnected) return false
        val flag: Byte = if (enabled) 0x01 else 0x02
        val packet = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x09, 0x00,
            0x28, flag, 0x00, 0x00, 0x00
        )
        scope.launch {
            if (writePacket(packet)) {
                PodStateStore.update { it.copy(conversationAwareness = enabled) }
            }
        }
        return true
    }

    private suspend fun writePacket(packet: ByteArray): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            outputStream?.apply {
                write(packet)
                flush()
            }
            true
        } catch (e: IOException) {
            Log.w(TAG, "AAP write failed", e)
            false
        }
    }

    private fun readLoop(input: InputStream) {
        val buffer = ByteArray(2048)
        while (scope.isActive) {
            val len = try {
                input.read(buffer)
            } catch (_: IOException) {
                break
            }
            if (len <= 0) break
            parseIncomingBuffer(buffer.copyOf(len))
        }
        PodStateStore.update {
            if (it.aapStatus == AapStatus.CONNECTED) {
                it.copy(aapStatus = AapStatus.DISCONNECTED, exactBatteryFromAap = false)
            } else it
        }
    }

    /**
     * L2CAP stream reads can contain multiple concatenated AAP frames in a single read()
     * (e.g. Handshake ACK + 0x04 Battery + 0x06 Ear Detection + 0x09 Listening Mode).
     * Scan for every `04 00 04 00` header inside [data] so no frame is ever lost.
     */
    private fun parseIncomingBuffer(data: ByteArray) {
        if (data.size < 6) return

        val headerOffsets = ArrayList<Int>(4)
        var i = 0
        while (i <= data.size - 6) {
            if (data[i] == 0x04.toByte() &&
                data[i + 1] == 0x00.toByte() &&
                data[i + 2] == 0x04.toByte() &&
                data[i + 3] == 0x00.toByte()
            ) {
                headerOffsets.add(i)
                i += 6
            } else {
                i++
            }
        }

        if (headerOffsets.isEmpty()) {
            rxFrameCount++
            updateDiagNote()
            return
        }

        for (idx in headerOffsets.indices) {
            val start = headerOffsets[idx]
            val end = if (idx + 1 < headerOffsets.size) headerOffsets[idx + 1] else data.size
            val frame = if (start == 0 && end == data.size) data else data.copyOfRange(start, end)
            rxFrameCount++
            parseSingleFrame(frame)
        }
        updateDiagNote()
    }

    private fun parseSingleFrame(frame: ByteArray) {
        if (frame.size < 6) return
        val opcode = frame[4].toInt() and 0xFF
        when (opcode) {
            0x04 -> parseBatteryNotification(frame)
            0x06 -> {
                if (frame.size >= 8) {
                    val primaryInEar = (frame[6].toInt() and 0xFF) == 0x00
                    val secondaryInEar = (frame[7].toInt() and 0xFF) == 0x00
                    PodStateStore.update {
                        it.copy(
                            leftInEar = primaryInEar,
                            rightInEar = secondaryInEar
                        )
                    }
                    onEarDetectionChanged(primaryInEar, secondaryInEar)
                }
            }
            0x09 -> {
                if (frame.size >= 8) {
                    when (frame[6].toInt() and 0xFF) {
                        0x0D -> NoiseControlMode.fromByte(frame[7])?.let { mode ->
                            PodStateStore.update { it.copy(noiseMode = mode) }
                        }
                        0x28 -> {
                            val enabled = (frame[7].toInt() and 0xFF) == 0x01
                            PodStateStore.update { it.copy(conversationAwareness = enabled) }
                        }
                    }
                }
            }
        }
    }

    private fun parseBatteryNotification(data: ByteArray) {
        if (data.size < 7) return
        val count = (data[6].toInt() and 0xFF).coerceAtMost(6)
        var offset = 7

        val cur = PodStateStore.state.value
        var left = cur.leftBattery
        var right = cur.rightBattery
        var caseBat = cur.caseBattery
        var leftCh = cur.leftCharging
        var rightCh = cur.rightCharging
        var caseCh = cur.caseCharging
        var gotAnyValidLevel = false

        repeat(count) {
            if (offset + 4 >= data.size) return@repeat
            val component = data[offset].toInt() and 0xFF
            val level = data[offset + 2].toInt() and 0xFF
            val status = data[offset + 3].toInt() and 0xFF
            val isDisconnectedComponent = status == 0x04
            val validLevel = if (!isDisconnectedComponent && level in 0..100) level else null
            val charging = status == 0x01

            when (component) {
                0x04 -> {
                    if (validLevel != null) {
                        left = validLevel
                        gotAnyValidLevel = true
                    }
                    leftCh = if (isDisconnectedComponent) false else charging
                }
                0x02 -> {
                    if (validLevel != null) {
                        right = validLevel
                        gotAnyValidLevel = true
                    }
                    rightCh = if (isDisconnectedComponent) false else charging
                }
                0x08 -> {
                    if (validLevel != null) {
                        caseBat = validLevel
                        gotAnyValidLevel = true
                    }
                    caseCh = if (isDisconnectedComponent) false else charging
                }
                0x01 -> {
                    if (validLevel != null) {
                        left = validLevel
                        right = validLevel
                        gotAnyValidLevel = true
                    }
                    leftCh = charging
                    rightCh = charging
                }
            }
            offset += 5
        }

        if (!gotAnyValidLevel) return

        receivedBatteryPacket = true
        rxBatteryCount++

        PodStateStore.update {
            it.copy(
                leftBattery = left,
                rightBattery = right,
                caseBattery = caseBat,
                leftCharging = leftCh,
                rightCharging = rightCh,
                caseCharging = caseCh,
                exactBatteryFromAap = true,
                detected = true
            )
        }
        onBatteryUpdated()
    }

    private fun updateDiagNote() {
        PodStateStore.update {
            it.copy(aapRxCount = rxFrameCount)
        }
    }

    private fun invokeCreateL2cap(device: BluetoothDevice, secure: Boolean): BluetoothSocket? {
        val methodName = if (secure) "createL2capSocket" else "createInsecureL2capSocket"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.invoke(BluetoothDevice::class.java, device, methodName, AAP_PSM) as? BluetoothSocket
        } else {
            val m = BluetoothDevice::class.java.getDeclaredMethod(methodName, Int::class.javaPrimitiveType)
            m.isAccessible = true
            m.invoke(device, AAP_PSM) as? BluetoothSocket
        }
    }

    private fun createSocketDirect(device: BluetoothDevice, encrypted: Boolean): BluetoothSocket? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.newInstance(
                BluetoothSocket::class.java,
                TYPE_L2CAP,
                -1,
                encrypted,
                encrypted,
                device,
                AAP_PSM,
                null as ParcelUuid?
            ) as? BluetoothSocket
        } else {
            val ctor = BluetoothSocket::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                BluetoothDevice::class.java,
                Int::class.javaPrimitiveType,
                ParcelUuid::class.java
            )
            ctor.isAccessible = true
            ctor.newInstance(TYPE_L2CAP, -1, encrypted, encrypted, device, AAP_PSM, null)
        }
    }

    fun disconnect() {
        sessionJob?.cancel()
        sessionJob = null
        receivedBatteryPacket = false
        try {
            outputStream?.close()
        } catch (_: Throwable) {
        }
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        outputStream = null
        socket = null
        connectedAddress = null
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
