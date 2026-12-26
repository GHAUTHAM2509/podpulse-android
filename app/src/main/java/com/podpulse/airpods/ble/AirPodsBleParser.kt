package com.podpulse.airpods.ble

/**
 * Decodes Apple Continuity / Proximity Pairing BLE manufacturer-specific data
 * under Company ID 0x004C, packet type 0x07 (27 bytes standard).
 *
 * Byte offsets inside 0x004C payload:
 *   0x00: Packet type (0x07 = Proximity Pairing)
 *   0x01: Remaining length (typically 0x19 = 25 bytes)
 *   0x02: Prefix / context byte
 *   0x03..0x04: 16-bit Model ID (e.g., 0x1420 AirPods Pro 2 Lightning, 0x2420 USB-C)
 *   0x05: Status flags (bit 5 = 0x20 primary pod flip; bits 1/3 = in-ear states)
 *   0x06: Bud battery nibbles (high/low = 0..10; 0xF = unavailable)
 *   0x07: Charging flags (high nibble) + Case battery (low nibble)
 *   0x08: Lid open counter / state
 */
data class ParsedBlePacket(
    val model: AirPodsModel,
    val leftBattery: Int?,
    val rightBattery: Int?,
    val caseBattery: Int?,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val caseCharging: Boolean,
    val leftInEar: Boolean,
    val rightInEar: Boolean,
    val lidOpen: Boolean
)

object AirPodsBleParser {
    const val APPLE_COMPANY_ID = 0x004C
    private const val PROXIMITY_PAIRING_TYPE: Byte = 0x07
    private const val MIN_PAYLOAD_LENGTH = 9

    fun parse(data: ByteArray?): ParsedBlePacket? {
        if (data == null || data.size < MIN_PAYLOAD_LENGTH) return null
        if (data[0] != PROXIMITY_PAIRING_TYPE) return null

        val remainingLen = data[1].toInt() and 0xFF
        if (remainingLen < 0x13) return null

        val modelId = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        val model = AirPodsModel.fromModelId(modelId)

        // Ignore unrelated Apple Continuity frames if model isn't recognized and length != 0x19
        if (model == AirPodsModel.UNKNOWN && remainingLen != 0x19) return null

        val status = data[5].toInt() and 0xFF
        val flip = (status and 0x20) != 0

        val batteryByte = data[6].toInt() and 0xFF
        val podHigh = (batteryByte ushr 4) and 0x0F
        val podLow = batteryByte and 0x0F

        val chargingAndCase = data[7].toInt() and 0xFF
        val chargeFlags = (chargingAndCase ushr 4) and 0x0F
        val rawCase = chargingAndCase and 0x0F

        val rawLeft = if (flip) podLow else podHigh
        val rawRight = if (flip) podHigh else podLow

        val leftBat = decodeNibble(rawLeft)
        val rightBat = decodeNibble(rawRight)
        val caseBat = decodeNibble(rawCase)

        // Charging bits: bit 0 & bit 1 map to primary/secondary buds based on flip; bit 2 = case
        val leftChargingRaw = if (flip) (chargeFlags and 0x02) != 0 else (chargeFlags and 0x01) != 0
        val rightChargingRaw = if (flip) (chargeFlags and 0x01) != 0 else (chargeFlags and 0x02) != 0
        val caseCharging = (chargeFlags and 0x04) != 0

        // In-ear bits in status byte: bit 1 (0x02) = primary in ear, bit 3 (0x08) = secondary in ear
        val primaryInEar = (status and 0x02) != 0
        val secondaryInEar = (status and 0x08) != 0
        val leftInEar = if (flip) secondaryInEar else primaryInEar
        val rightInEar = if (flip) primaryInEar else secondaryInEar

        val lidByte = data[8].toInt() and 0xFF
        val lidOpen = (lidByte and 0x08) == 0 && (caseBat != null)

        return ParsedBlePacket(
            model = model,
            leftBattery = leftBat,
            rightBattery = rightBat,
            caseBattery = caseBat,
            leftCharging = leftChargingRaw && leftBat != null,
            rightCharging = rightChargingRaw && rightBat != null,
            caseCharging = caseCharging && caseBat != null,
            leftInEar = if (leftChargingRaw) false else leftInEar,
            rightInEar = if (rightChargingRaw) false else rightInEar,
            lidOpen = lidOpen
        )
    }

    /**
     * Converts a 4-bit battery nibble (0x0..0xA) to percentage.
     * Standard OpenPods/CAPod mapping: 0xA -> 100%, 0..9 -> (raw * 10) + 5%, 0xF -> null.
     */
    private fun decodeNibble(raw: Int): Int? = when {
        raw == 10 -> 100
        raw in 0..9 -> (raw * 10) + 5
        else -> null
    }
}
