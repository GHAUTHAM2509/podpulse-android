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
import android.os.SystemClock
import android.provider.Settings
import com.podpulse.airpods.ble.PodStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AudioSyncState(
    val volume: Int = 0,
    val maxVolume: Int = 15,
    val isPlaying: Boolean = false
)

/**
 * 120fps non-blocking bidirectional audio & volume sync engine.
 *
 * ALL AudioManager Binder IPCs (setStreamVolume / getStreamVolume / isMusicActive) run on
 * Dispatchers.IO — NEVER blocking the main Compose UI thread during slider drags.
 * Coalesces duplicate Android volume broadcasts + Settings.System observer callbacks and
 * suppresses echo snap-back for 300ms right after user slider gestures.
 */
class AudioSyncManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var started = false
    private var refreshJob: Job? = null
    private var volumeWriteJob: Job? = null
    @Volatile private var lastUserWriteMs = 0L
    @Volatile private var lastSentVolumeStep = -1

    private val _audioState = MutableStateFlow(
        AudioSyncState(
            volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1),
            isPlaying = audioManager.isMusicActive
        )
    )
    val audioState: StateFlow<AudioSyncState> = _audioState.asStateFlow()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (stream == AudioManager.STREAM_MUSIC || stream == -1) {
                    val newVol = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                    if (newVol >= 0 && SystemClock.uptimeMillis() - lastUserWriteMs > 300L) {
                        val cur = _audioState.value
                        if (cur.volume != newVol) {
                            _audioState.value = cur.copy(volume = newVol.coerceIn(0, cur.maxVolume))
                        }
                    } else {
                        scheduleAsyncRefresh()
                    }
                }
            }
        }
    }

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (SystemClock.uptimeMillis() - lastUserWriteMs > 300L) {
                scheduleAsyncRefresh()
            }
        }
    }

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val active = configs?.any {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    it.audioAttributes.usage == android.media.AudioAttributes.USAGE_MEDIA
                } else true
            } ?: false
            val cur = _audioState.value
            if (cur.isPlaying != active) {
                _audioState.value = cur.copy(isPlaying = active)
            }
            scheduleAsyncRefresh(delayMs = 120L)
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            syncBluetoothAudioFlagAsync()
            scheduleAsyncRefresh(delayMs = 100L)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            syncBluetoothAudioFlagAsync()
            scheduleAsyncRefresh(delayMs = 100L)
        }
    }

    fun start() {
        if (started) return
        started = true
        scheduleAsyncRefresh(delayMs = 0L)
        syncBluetoothAudioFlagAsync()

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
        refreshJob?.cancel()
        volumeWriteJob?.cancel()
        try { context.unregisterReceiver(volumeReceiver) } catch (_: Throwable) {}
        try { context.contentResolver.unregisterContentObserver(settingsObserver) } catch (_: Throwable) {}
        try { audioManager.unregisterAudioPlaybackCallback(playbackCallback) } catch (_: Throwable) {}
        try { audioManager.unregisterAudioDeviceCallback(deviceCallback) } catch (_: Throwable) {}
    }

    /**
     * Non-blocking volume write — safe to call during 120fps drag gestures.
     * Immediately updates local UI state and dispatches the Binder IPC off the main thread.
     */
    fun setVolumeFromUi(newVolume: Int) {
        val max = _audioState.value.maxVolume
        val clamped = newVolume.coerceIn(0, max)
        if (clamped == lastSentVolumeStep && clamped == _audioState.value.volume) return

        lastSentVolumeStep = clamped
        lastUserWriteMs = SystemClock.uptimeMillis()
        _audioState.value = _audioState.value.copy(volume = clamped)

        volumeWriteJob?.cancel()
        volumeWriteJob = ioScope.launch {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
            } catch (_: Throwable) {
            }
        }
    }

    fun adjustVolumeFromUi(direction: Int) {
        lastUserWriteMs = SystemClock.uptimeMillis()
        ioScope.launch {
            try {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI
                )
                val v = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                lastSentVolumeStep = v
                _audioState.value = _audioState.value.copy(volume = v, maxVolume = max)
            } catch (_: Throwable) {
            }
        }
    }

    fun togglePlayPauseAsync() {
        ioScope.launch {
            MediaControlHelper.togglePlayPause(context)
            delay(180L)
            refreshNowIo()
        }
    }

    fun nextTrackAsync() {
        ioScope.launch { MediaControlHelper.nextTrack(context) }
    }

    fun previousTrackAsync() {
        ioScope.launch { MediaControlHelper.previousTrack(context) }
    }

    fun refresh() = scheduleAsyncRefresh(delayMs = 0L)

    private fun scheduleAsyncRefresh(delayMs: Long = 50L) {
        refreshJob?.cancel()
        refreshJob = ioScope.launch {
            if (delayMs > 0L) delay(delayMs)
            refreshNowIo()
        }
    }

    private fun refreshNowIo() {
        try {
            val vol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val playing = audioManager.isMusicActive
            val latest = AudioSyncState(volume = vol, maxVolume = max, isPlaying = playing)
            if (_audioState.value != latest) {
                _audioState.value = latest
            }
        } catch (_: Throwable) {
        }
    }

    private fun syncBluetoothAudioFlagAsync() {
        ioScope.launch {
            val btConnected = MediaControlHelper.isBluetoothAudioConnected(context)
            PodStateStore.update {
                if (it.bluetoothConnected != btConnected) it.copy(bluetoothConnected = btConnected) else it
            }
        }
    }
}
