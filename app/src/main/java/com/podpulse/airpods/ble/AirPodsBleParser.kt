package com.podpulse.airpods.ble

/**
 * Bit-exact Apple Continuity / Proximity Pairing BLE decoder (Company ID 0x004C),
 * matching the verified CAPod / OpenPods bit layout for AirPods Pro 2 (Lightning & USB-C)
 * and the rest of the AirPods lineup.
 *
 * Raw manufacturer data (27 bytes):
 *   byte[0]: 0x07  (Proximity Pairing message type)
 *   byte[1]: 0x19  (Remaining length = 25 bytes)
 *   byte[2]: 0x01  (Plaintext status prefix; non-0x01 frames carry non-status bytes and MUST be dropped)
 *   byte[3..4]: 16-bit Model ID (e.g. 0x1420 Pro 2 Lightning, 0x2420 Pro 2 USB-C)
 *   byte[5]: pubStatus
 *            - bit 5 (0x20): primary pod is LEFT when 1, RIGHT when 0 -> areValuesFlipped = !bit5
 *            - bit 6 (0x40): isThisPodInCase
 *            - bit 4 (0x10): isOnePodInCase
 *            - bit 2 (0x04): areBothPodsInCase
 *            - bit 1 (0x02) & bit 3 (0x08): in-ear flags (swapped by areValuesFlipped xor isThisPodInCase)
 *   byte[6]: pubPodsBattery
 *            - lower nibble = left when !areValuesFlipped, right when areValuesFlipped
 *            - upper nibble = right when !areValuesFlipped, left when areValuesFlipped
 *   byte[7]: upper nibble = pubFlags (bit 0 = left/right charging, bit 1 = other bud charging, bit 2 = case charging)
 *            lower nibble = pubCaseBattery (0..10 = 0..100%, 15 = unavailable)
 *   byte[8]: pubCaseLidState (bit 3 == 0 means OPEN, 1 means CLOSED; reliable only when in-case pod broadcasts)
 */
enum class LidState {
    OPEN,
    CLOSED,
    NOT_IN_CASE,
    UNKNOWN
}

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
    val hasCaseContext: Boolean,
    val lidState: LidState
)

object AirPodsBleParser {
    const val APPLE_COMPANY_ID = 0x004C
    const val PROXIMITY_PAIRING_TYPE: Byte = 0x07
    const val PAIRING_MESSAGE_LENGTH: Byte = 0x19
    private const val PAIRING_MESSAGE_PREFIX: Byte = 0x01
    private const val MIN_PAYLOAD_LENGTH = 10

    fun parse(data: ByteArray?): ParsedBlePacket? {
        val slice = extractProximityPairingSlice(data) ?: return null

        // CRITICAL: Drop type-0x07 frames whose prefix is not 0x01 (e.g. 0x07 connect frames),
        // which otherwise corrupt charging & in-ear bits with garbage values.
        if (slice[2] != PAIRING_MESSAGE_PREFIX) return null

        val modelId = ((slice[3].toInt() and 0xFF) shl 8) or (slice[4].toInt() and 0xFF)
        val model = AirPodsModel.fromModelId(modelId)
        if (model == AirPodsModel.UNKNOWN) return null

        val pubStatus = slice[5].toInt() and 0xFF
        val pubPodsBattery = slice[6].toInt() and 0xFF
        val pubFlags = (slice[7].toInt() ushr 4) and 0x0F
        val pubCaseBattery = slice[7].toInt() and 0x0F
        val pubLid = slice[8].toInt() and 0xFF

        // Exact CAPod DualApplePods bit definitions:
        val areValuesFlipped = !pubStatus.isBitSet(5)
        val isThisPodInCase = pubStatus.isBitSet(6)
        val isOnePodInCase = pubStatus.isBitSet(4)
        val areBothPodsInCase = pubStatus.isBitSet(2)
        val hasCaseContext = isThisPodInCase || isOnePodInCase || areBothPodsInCase

        val lowerBatNibble = pubPodsBattery and 0x0F
        val upperBatNibble = (pubPodsBattery ushr 4) and 0x0F

        val rawLeft = if (areValuesFlipped) upperBatNibble else lowerBatNibble
        val rawRight = if (areValuesFlipped) lowerBatNibble else upperBatNibble

        val leftBat = decodeNibble(rawLeft)
        val rightBat = decodeNibble(rawRight)
        val caseBat = decodeNibble(pubCaseBattery)

        val rawLeftCharging = if (areValuesFlipped) pubFlags.isBitSet(1) else pubFlags.isBitSet(0)
        val rawRightCharging = if (areValuesFlipped) pubFlags.isBitSet(0) else pubFlags.isBitSet(1)
        val caseCharging = pubFlags.isBitSet(2) && caseBat != null

        val inEarSwap = areValuesFlipped xor isThisPodInCase
        val rawLeftInEar = if (inEarSwap) pubStatus.isBitSet(3) else pubStatus.isBitSet(1)
        val rawRightInEar = if (inEarSwap) pubStatus.isBitSet(1) else pubStatus.isBitSet(3)

        // Physically impossible for a pod to be both in-ear and charging inside the case:
        // If no pods are in the case (hasCaseContext == false), neither pod can be charging.
        val leftCharging = hasCaseContext && rawLeftCharging && leftBat != null && !rawLeftInEar
        val rightCharging = hasCaseContext && rawRightCharging && rightBat != null && !rawRightInEar
        val leftInEar = !leftCharging && rawLeftInEar && leftBat != null
        val rightInEar = !rightCharging && rawRightInEar && rightBat != null

        // Lid bit (bit 3 of byte 8): only reliable when a pod inside the case is broadcasting.
        val lidReadingReliable = isThisPodInCase || areBothPodsInCase
        val lidState = when {
            !hasCaseContext -> LidState.NOT_IN_CASE
            !lidReadingReliable -> LidState.UNKNOWN
            ((pubLid ushr 3) and 0x01) == 0 -> LidState.OPEN
            else -> LidState.CLOSED
        }

        return ParsedBlePacket(
            model = model,
            leftBattery = leftBat,
            rightBattery = rightBat,
            caseBattery = caseBat,
            leftCharging = leftCharging,
            rightCharging = rightCharging,
            caseCharging = caseCharging,
            leftInEar = leftInEar,
            rightInEar = rightInEar,
            hasCaseContext = hasCaseContext,
            lidState = lidState
        )
    }

    private fun extractProximityPairingSlice(data: ByteArray?): ByteArray? {
        if (data == null || data.size < MIN_PAYLOAD_LENGTH) return null
        val targetLen = PAIRING_MESSAGE_LENGTH.toInt() and 0xFF
        // Fast path: standard standalone Continuity Proximity Pairing payload at offset 0
        if (data[0] == PROXIMITY_PAIRING_TYPE && (data[1].toInt() and 0xFF) == targetLen) {
            return data
        }
        // Compound Apple Continuity TLV walk: multiple sub-messages packed in one 0x004C payload
        var offset = 0
        while (offset + 2 <= data.size) {
            val type = data[offset]
            val len = data[offset + 1].toInt() and 0xFF
            if (len <= 0 || offset + 2 + len > data.size) break
            if (type == PROXIMITY_PAIRING_TYPE && len == targetLen && (2 + len) >= MIN_PAYLOAD_LENGTH) {
                return data.copyOfRange(offset, offset + 2 + len)
            }
            offset += 2 + len
        }
        return null
    }

    private fun Int.isBitSet(bitIndex: Int): Boolean = ((this ushr bitIndex) and 0x01) == 1

    private fun decodeNibble(raw: Int): Int? = when {
        raw == 15 -> null
        raw >= 10 -> 100
        raw in 0..9 -> (raw * 10).coerceIn(0, 100)
        else -> null
    }
}
