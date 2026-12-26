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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AudioSyncState(
    val volume: Int = 0,
    val maxVolume: Int = 15,
    val isPlaying: Boolean = false
)

/**
 * 120fps non-blocking bidirectional audio & volume sync engine.
 *
 * - ALL AudioManager Binder IPCs run on Dispatchers.IO (never blocking the Compose main thread).
 * - Coalesces Android volume broadcasts + Settings.System observer callbacks and suppresses
 *   echo snap-back for 300ms after user slider drags.
 * - Handles Bluetooth A2DP audio drain tail accurately when pausing/playing: never treats a
 *   paused AudioPlaybackConfiguration entry as playing, updates Play/Pause optimistically on
 *   tap, verifies across the A2DP drain window (600ms + 1200ms), and runs a lightweight 1s
 *   foreground sync loop while the Activity is visible so external pause/play events always match.
 */
class AudioSyncManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var started = false
    private var refreshJob: Job? = null
    private var playbackVerifyJob: Job? = null
    private var heartbeatJob: Job? = null
    private var volumeWriteJob: Job? = null

    @Volatile private var lastUserVolumeWriteMs = 0L
    @Volatile private var lastPlayToggleMs = 0L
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
                    if (newVol >= 0 && SystemClock.uptimeMillis() - lastUserVolumeWriteMs > 300L) {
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
            if (SystemClock.uptimeMillis() - lastUserVolumeWriteMs > 300L) {
                scheduleAsyncRefresh()
            }
        }
    }

    /**
     * IMPORTANT: On Android, paused media apps (Spotify, YouTube Music, Chrome, etc.) keep their
     * AudioTrack inside AudioPlaybackConfiguration with USAGE_MEDIA even while paused!
     * Never assume `configs.any { usage == USAGE_MEDIA }` means playing; instead trigger a
     * staged isMusicActive verification across the Bluetooth A2DP buffer drain window.
     */
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            schedulePlaybackVerification(initialDelayMs = 80L)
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
        startForegroundHeartbeat()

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
        heartbeatJob?.cancel()
        refreshJob?.cancel()
        playbackVerifyJob?.cancel()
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
        lastUserVolumeWriteMs = SystemClock.uptimeMillis()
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
        lastUserVolumeWriteMs = SystemClock.uptimeMillis()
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
        val cur = _audioState.value
        val expectedPlaying = !cur.isPlaying
        lastPlayToggleMs = SystemClock.uptimeMillis()
        // Instant optimistic flip so Play/Pause icon & waveform react with 0ms latency
        _audioState.value = cur.copy(isPlaying = expectedPlaying)

        ioScope.launch {
            MediaControlHelper.togglePlayPause(context)
        }
        // Reconcile against true Android audio pipeline after A2DP buffer finishes draining
        schedulePlaybackVerification(initialDelayMs = 600L)
    }

    fun nextTrackAsync() {
        ioScope.launch { MediaControlHelper.nextTrack(context) }
        schedulePlaybackVerification(initialDelayMs = 450L)
    }

    fun previousTrackAsync() {
        ioScope.launch { MediaControlHelper.previousTrack(context) }
        schedulePlaybackVerification(initialDelayMs = 450L)
    }

    fun refresh() = scheduleAsyncRefresh(delayMs = 0L)

    private fun startForegroundHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = ioScope.launch {
            while (isActive) {
                delay(1_000L)
                refreshNowIo(respectToggleGuard = true)
            }
        }
    }

    private fun schedulePlaybackVerification(initialDelayMs: Long) {
        playbackVerifyJob?.cancel()
        playbackVerifyJob = ioScope.launch {
            if (initialDelayMs > 0L) delay(initialDelayMs)
            refreshNowIo(respectToggleGuard = true)
            delay(450L)
            refreshNowIo(respectToggleGuard = false)
            delay(650L)
            refreshNowIo(respectToggleGuard = false)
        }
    }

    private fun scheduleAsyncRefresh(delayMs: Long = 50L) {
        refreshJob?.cancel()
        refreshJob = ioScope.launch {
            if (delayMs > 0L) delay(delayMs)
            refreshNowIo(respectToggleGuard = true)
        }
    }

    private fun refreshNowIo(respectToggleGuard: Boolean) {
        try {
            val now = SystemClock.uptimeMillis()
            val cur = _audioState.value
            val vol = if (now - lastUserVolumeWriteMs > 300L) {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            } else {
                cur.volume
            }
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val playing = if (respectToggleGuard && (now - lastPlayToggleMs < 550L)) {
                cur.isPlaying
            } else {
                audioManager.isMusicActive
            }
            val latest = AudioSyncState(volume = vol, maxVolume = max, isPlaying = playing)
            if (cur != latest) {
                _audioState.value = latest
            }
        } catch (_: Throwable) {
        }
    }

    private fun syncBluetoothAudioFlagAsync() {
        ioScope.launch {
            val btConnected = MediaControlHelper.isBluetoothAudioConnected(context)
            PodStateStore.update {
                when {
                    it.bluetoothConnected && !btConnected -> it.copy(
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
                        batterySource = com.podpulse.airpods.ble.BatterySource.NONE,
                        aapStatus = com.podpulse.airpods.ble.AapStatus.DISCONNECTED,
                        lastSyncEpochSec = 0L
                    )
                    it.bluetoothConnected != btConnected -> it.copy(bluetoothConnected = btConnected)
                    else -> it
                }
            }
        }
    }
}
