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
 * Uses HiddenApiBypass to invoke Android's hidden Classic L2CAP socket creation APIs
 * (BluetoothDevice.createL2capSocket / createInsecureL2capSocket / BluetoothSocket constructor)
 * and runs the full AirPods Pro 2 handshake + feature flags + notification subscription.
 *
 * Note: On stock Android 15 and below without an OEM Bluetooth stack patch, Android's native
 * Fluoride/Bluedroid L2CAP FSM (l2c_fcr_chk_chan_modes) may reject or time out on PSM 0x1001.
 * On patched stock builds (e.g., Android 16+, OxygenOS/ColorOS 16+) or rooted devices with
 * btl2capfix, this connects directly and unlocks ANC, Transparency, Adaptive, Conversation
 * Awareness, and 1%-accurate battery telemetry.
 */
class AapController(
    private val onEarDetectionChanged: (leftInEar: Boolean, rightInEar: Boolean) -> Unit,
    private val onBatteryUpdated: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var readerJob: Job? = null
    private var connectedAddress: String? = null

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
    }

    val isConnected: Boolean
        get() = socket?.isConnected == true && outputStream != null

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        if (connectedAddress == device.address && isConnected) return
        disconnect()

        connectedAddress = device.address
        PodStateStore.update {
            it.copy(
                aapStatus = AapStatus.CONNECTING,
                deviceAddress = device.address,
                statusNote = "Opening Bluetooth Classic L2CAP 0x1001..."
            )
        }

        readerJob = scope.launch {
            val attempts = listOf(
                "createL2capSocket" to { invokeCreateL2cap(device, secure = true) },
                "createInsecureL2capSocket" to { invokeCreateL2cap(device, secure = false) },
                "BluetoothSocket(enc)" to { createSocketDirect(device, encrypted = true) },
                "BluetoothSocket(raw)" to { createSocketDirect(device, encrypted = false) }
            )

            var lastError = "No Classic L2CAP API available"
            var connectedSocket: BluetoothSocket? = null

            for ((label, creator) in attempts) {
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

            writePacket(HANDSHAKE_PACKET)
            delay(80)
            writePacket(SET_FEATURES_PACKET)
            delay(80)
            writePacket(REQUEST_NOTIFICATIONS_PACKET)

            PodStateStore.update {
                it.copy(
                    aapStatus = AapStatus.CONNECTED,
                    statusNote = "AAP L2CAP 0x1001 connected — live ANC & 1% battery active"
                )
            }

            readLoop(connectedSocket.inputStream)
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
        val buffer = ByteArray(1024)
        while (scope.isActive) {
            val len = try {
                input.read(buffer)
            } catch (_: IOException) {
                break
            }
            if (len <= 0) break
            parseIncomingPacket(buffer.copyOf(len))
        }
        PodStateStore.update {
            if (it.aapStatus == AapStatus.CONNECTED) {
                it.copy(aapStatus = AapStatus.DISCONNECTED, exactBatteryFromAap = false)
            } else it
        }
    }

    private fun parseIncomingPacket(data: ByteArray) {
        if (data.size < 6) return
        val opcode = data[4].toInt() and 0xFF
        when (opcode) {
            0x04 -> parseBatteryNotification(data)
            0x06 -> {
                if (data.size >= 8) {
                    val primaryInEar = (data[6].toInt() and 0xFF) == 0x00
                    val secondaryInEar = (data[7].toInt() and 0xFF) == 0x00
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
                if (data.size >= 8) {
                    when (data[6].toInt() and 0xFF) {
                        0x0D -> NoiseControlMode.fromByte(data[7])?.let { mode ->
                            PodStateStore.update { it.copy(noiseMode = mode) }
                        }
                        0x28 -> {
                            val enabled = (data[7].toInt() and 0xFF) == 0x01
                            PodStateStore.update { it.copy(conversationAwareness = enabled) }
                        }
                    }
                }
            }
        }
    }

    private fun parseBatteryNotification(data: ByteArray) {
        if (data.size < 7) return
        val count = data[6].toInt() and 0xFF
        var offset = 7

        val cur = PodStateStore.state.value
        var left = cur.leftBattery
        var right = cur.rightBattery
        var caseBat = cur.caseBattery
        var leftCh = cur.leftCharging
        var rightCh = cur.rightCharging
        var caseCh = cur.caseCharging

        repeat(count) {
            if (offset + 4 >= data.size) return@repeat
            val component = data[offset].toInt() and 0xFF
            val level = data[offset + 2].toInt() and 0xFF
            val status = data[offset + 3].toInt() and 0xFF
            val validLevel = if (level in 0..100) level else null
            val charging = status == 0x01

            when (component) {
                0x04 -> {
                    left = validLevel
                    leftCh = charging
                }
                0x02 -> {
                    right = validLevel
                    rightCh = charging
                }
                0x08 -> {
                    caseBat = validLevel
                    caseCh = charging
                }
            }
            offset += 5
        }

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
        readerJob?.cancel()
        readerJob = null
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
