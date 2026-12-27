package com.podpulse.airpods.ble

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class NoiseControlMode(val label: String, val shortLabel: String, val protocolByte: Byte) {
    OFF("Off", "Off", 0x01),
    TRANSPARENCY("Transparency", "Ambient", 0x03),
    ADAPTIVE("Adaptive", "Adaptive", 0x04),
    ANC("Noise Cancellation", "ANC", 0x02);

    companion object {
        fun fromByte(value: Byte): NoiseControlMode? = entries.firstOrNull { it.protocolByte == value }
    }
}

enum class AapStatus(val label: String, val detail: String) {
    DISCONNECTED("Standby", "Connect your AirPods via Bluetooth to link direct controls"),
    CONNECTING("Connecting...", "Opening Bluetooth Classic L2CAP 0x1001"),
    CONNECTED("Connected", "Direct ANC, Adaptive & 1% battery active"),
    UNAVAILABLE(
        "Stem control only",
        "Android's Bluetooth stack rejected Classic L2CAP 0x1001 on this device. Press & hold an AirPod stem to switch ANC, Transparency, or Adaptive."
    )
}

enum class AirPodsModel(val displayName: String, val modelIdHex: Int, val supportsAnc: Boolean) {
    AIRPODS_1("AirPods (1st gen)", 0x0220, false),
    AIRPODS_2("AirPods (2nd gen)", 0x0F20, false),
    AIRPODS_3("AirPods (3rd gen)", 0x1320, false),
    AIRPODS_4("AirPods (4th gen)", 0x1920, false),
    AIRPODS_4_ANC("AirPods 4 (ANC)", 0x1B20, true),
    AIRPODS_PRO_1("AirPods Pro", 0x0E20, true),
    AIRPODS_PRO_2_LIGHTNING("AirPods Pro 2", 0x1420, true),
    AIRPODS_PRO_2_USBC("AirPods Pro 2", 0x2420, true),
    AIRPODS_MAX("AirPods Max", 0x0A20, true),
    AIRPODS_MAX_USBC("AirPods Max (USB-C)", 0x1F20, true),
    UNKNOWN("AirPods", 0x0000, true);

    companion object {
        fun fromModelId(id: Int): AirPodsModel =
            entries.firstOrNull { it.modelIdHex == id } ?: UNKNOWN
    }
}

enum class BatterySource(val badge: String) {
    NONE("Waiting"),
    HFP("Bluetooth"),
    BLE("Live BLE"),
    AAP("1% Exact")
}

data class AirPodsState(
    val detected: Boolean = false,
    val bluetoothConnected: Boolean = false,
    val deviceName: String = "AirPods Pro 2",
    val deviceAddress: String? = null,
    val model: AirPodsModel = AirPodsModel.AIRPODS_PRO_2_USBC,
    val leftBattery: Int? = null,
    val rightBattery: Int? = null,
    val caseBattery: Int? = null,
    val combinedHfpBattery: Int? = null,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    val caseCharging: Boolean = false,
    val leftInEar: Boolean = false,
    val rightInEar: Boolean = false,
    val lidOpen: Boolean = false,
    val exactBatteryFromAap: Boolean = false,
    val batterySource: BatterySource = BatterySource.NONE,
    val noiseMode: NoiseControlMode = NoiseControlMode.ANC,
    val conversationAwareness: Boolean = false,
    val aapStatus: AapStatus = AapStatus.DISCONNECTED,
    val autoEarPauseEnabled: Boolean = true,
    val lidPopupEnabled: Boolean = true,
    val monitoringActive: Boolean = false,
    val locationServiceEnabled: Boolean = true,
    val lastSyncEpochSec: Long = 0L,
    val statusNote: String? = null,
    val aapRxCount: Int = 0,
    val bleRxCount: Int = 0
)

object PodStateStore {
    private const val PREFS = "podpulse_prefs"
    private const val KEY_AUTO_EAR = "pref_auto_ear_pause"
    private const val KEY_LID_POPUP = "pref_lid_popup"

    private val _state = MutableStateFlow(AirPodsState())
    val state: StateFlow<AirPodsState> = _state.asStateFlow()

    fun loadPrefs(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val autoEar = p.getBoolean(KEY_AUTO_EAR, true)
        val lidPopup = p.getBoolean(KEY_LID_POPUP, true)
        _state.update { it.copy(autoEarPauseEnabled = autoEar, lidPopupEnabled = lidPopup) }
    }

    fun setAutoEarPause(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_EAR, enabled).apply()
        _state.update { it.copy(autoEarPauseEnabled = enabled) }
    }

    fun setLidPopup(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LID_POPUP, enabled).apply()
        _state.update { it.copy(lidPopupEnabled = enabled) }
    }

    fun update(transform: (AirPodsState) -> AirPodsState) {
        _state.update(transform)
    }

    fun batterySummaryText(s: AirPodsState = _state.value): String {
        if (s.leftBattery == null && s.rightBattery == null && s.caseBattery == null) {
            return s.combinedHfpBattery?.let { "AirPods $it%" } ?: "No data"
        }
        val l = s.leftBattery?.let { "L $it%${if (s.leftCharging) "⚡" else ""}" } ?: "L --"
        val r = s.rightBattery?.let { "R $it%${if (s.rightCharging) "⚡" else ""}" } ?: "R --"
        val c = s.caseBattery?.let { "Case $it%${if (s.caseCharging) "⚡" else ""}" } ?: "Case --"
        return "$l  •  $r  •  $c"
    }
}
