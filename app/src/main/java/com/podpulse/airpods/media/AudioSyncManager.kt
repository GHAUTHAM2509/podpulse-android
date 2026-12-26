package com.podpulse.airpods.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.podpulse.airpods.ble.PodStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioSyncState(
    val volume: Int = 0,
    val maxVolume: Int = 15,
    val isPlaying: Boolean = false
)

/**
 * Keeps the app's volume slider and play/pause indicator in real-time bidirectional sync
 * with Android's system media volume (hardware buttons, system panel, Bluetooth Absolute Volume)
 * and active audio playback state.
 */
class AudioSyncManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var started = false

    private val _audioState = MutableStateFlow(readCurrentState())
    val audioState: StateFlow<AudioSyncState> = _audioState.asStateFlow()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (stream == AudioManager.STREAM_MUSIC || stream == -1) {
                    refresh()
                }
            }
        }
    }

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            refresh()
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            syncBluetoothAudioFlag()
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            syncBluetoothAudioFlag()
            refresh()
        }
    }

    fun start() {
        if (started) return
        started = true
        refresh()
        syncBluetoothAudioFlag()

        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(volumeReceiver, filter)
        }

        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            settingsObserver
        )
        audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
    }

    fun stop() {
        if (!started) return
        started = false
        try {
            context.unregisterReceiver(volumeReceiver)
        } catch (_: Throwable) {
        }
        try {
            context.contentResolver.unregisterContentObserver(settingsObserver)
        } catch (_: Throwable) {
        }
        try {
            audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        } catch (_: Throwable) {
        }
        try {
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        } catch (_: Throwable) {
        }
    }

    fun setVolumeFromUi(newVolume: Int) {
        MediaControlHelper.setMediaVolume(context, newVolume, showUi = false)
        refresh()
    }

    fun adjustVolumeFromUi(direction: Int) {
        MediaControlHelper.stepMediaVolume(context, direction)
        refresh()
    }

    fun refresh() {
        val latest = readCurrentState()
        if (_audioState.value != latest) {
            _audioState.value = latest
        }
    }

    private fun readCurrentState(): AudioSyncState {
        val vol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val playing = audioManager.isMusicActive
        return AudioSyncState(volume = vol, maxVolume = max, isPlaying = playing)
    }

    private fun syncBluetoothAudioFlag() {
        val btConnected = MediaControlHelper.isBluetoothAudioConnected(context)
        PodStateStore.update {
            if (it.bluetoothConnected != btConnected) it.copy(bluetoothConnected = btConnected) else it
        }
    }
}
