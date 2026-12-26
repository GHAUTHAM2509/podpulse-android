package com.podpulse.airpods.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.podpulse.airpods.MainActivity
import com.podpulse.airpods.ble.AapStatus
import com.podpulse.airpods.ble.NoiseControlMode
import com.podpulse.airpods.ble.PodStateStore

class PodQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val s = PodStateStore.state.value
        if (s.aapStatus == AapStatus.CONNECTED) {
            val next = when (s.noiseMode) {
                NoiseControlMode.ANC -> NoiseControlMode.TRANSPARENCY
                NoiseControlMode.TRANSPARENCY -> NoiseControlMode.ADAPTIVE
                NoiseControlMode.ADAPTIVE -> NoiseControlMode.OFF
                NoiseControlMode.OFF -> NoiseControlMode.ANC
            }
            PodMonitorService.sendNoiseMode(this, next)
        } else {
            val open = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(
                        this,
                        10,
                        open,
                        android.app.PendingIntent.FLAG_IMMUTABLE
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(open)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val s = PodStateStore.state.value
        tile.label = if (s.detected) {
            val l = s.leftBattery?.let { "$it%" } ?: "--"
            val r = s.rightBattery?.let { "$it%" } ?: "--"
            "Pods $l/$r"
        } else {
            "PodPulse"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (s.aapStatus == AapStatus.CONNECTED) s.noiseMode.label else "Tap to open"
        }
        tile.state = if (s.detected || s.bluetoothConnected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
