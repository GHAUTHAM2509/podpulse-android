package com.podpulse.airpods.media

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.location.LocationManagerCompat
import org.lsposed.hiddenapibypass.HiddenApiBypass

object MediaControlHelper {

    // Apple Accessory Protocol (AAP) SDP service UUID present on all AirPods regardless of custom name
    private const val AAP_UUID = "74ec2172-0bad-4d01-8f77-997b2be0722a"
    private const val PREFS_NAME = "podpulse_prefs"
    private const val KEY_SELECTED_DEVICE_ADDR = "selected_device_addr"

    fun sendMediaKey(context: Context, keyCode: Int) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0)
        )
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0)
        )
    }

    fun togglePlayPause(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    fun pause(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
    fun play(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
    fun nextTrack(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previousTrack(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    fun isMusicActive(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return audioManager.isMusicActive
    }

    fun getMediaVolume(context: Context): Pair<Int, Int> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) to
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }

    fun setMediaVolume(context: Context, volume: Int, showUi: Boolean = false) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val clamped = volume.coerceIn(0, max)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (clamped != current) {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                clamped,
                if (showUi) AudioManager.FLAG_SHOW_UI else 0
            )
        }
    }

    fun stepMediaVolume(context: Context, direction: Int) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    fun isBluetoothAudioConnected(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    }

    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    fun saveSelectedDeviceAddress(context: Context, address: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_DEVICE_ADDR, address).apply()
    }

    fun getSelectedDeviceAddress(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SELECTED_DEVICE_ADDR, null)
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(context: Context): List<BluetoothDevice> {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = btManager?.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    fun isAirPodsDevice(device: BluetoothDevice?): Boolean {
        device ?: return false
        try {
            val uuids = device.uuids
            if (uuids != null && uuids.any { it.uuid.toString().equals(AAP_UUID, ignoreCase = true) }) {
                return true
            }
            val name = device.name?.lowercase() ?: ""
            if (name.contains("airpod") || name.contains("pods")) return true
        } catch (_: SecurityException) {
        }
        return false
    }

    /**
     * Finds the user's AirPods even if renamed (by matching Apple's AAP SDP UUID,
     * manual user selection, or device name).
     */
    @SuppressLint("MissingPermission")
    fun findPairedAirPods(context: Context): BluetoothDevice? {
        val bonded = getPairedDevices(context)
        if (bonded.isEmpty()) return null

        val savedAddr = getSelectedDeviceAddress(context)
        if (savedAddr != null) {
            bonded.firstOrNull { it.address.equals(savedAddr, ignoreCase = true) }?.let { return it }
        }

        // Prefer currently connected AirPods first
        val airPodsCandidates = bonded.filter { isAirPodsDevice(it) }
        airPodsCandidates.firstOrNull { isDeviceConnected(it) }?.let { return it }
        airPodsCandidates.firstOrNull()?.let { return it }

        return null
    }

    fun isDeviceConnected(device: BluetoothDevice): Boolean {
        return try {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                HiddenApiBypass.invoke(BluetoothDevice::class.java, device, "isConnected")
            } else {
                val m = BluetoothDevice::class.java.getMethod("isConnected")
                m.invoke(device)
            }
            res as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Reads Android's native HFP/Bluetooth battery percentage (0..100, or null if unknown/-1).
     */
    fun getBluetoothBatteryLevel(device: BluetoothDevice?): Int? {
        device ?: return null
        return try {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                HiddenApiBypass.invoke(BluetoothDevice::class.java, device, "getBatteryLevel")
            } else {
                val m = BluetoothDevice::class.java.getMethod("getBatteryLevel")
                m.invoke(device)
            }
            val pct = res as? Int ?: -1
            if (pct in 0..100) pct else null
        } catch (_: Throwable) {
            null
        }
    }

    fun openBluetoothSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openLocationSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
