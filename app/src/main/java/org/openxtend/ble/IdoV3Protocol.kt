package org.openxtend.ble

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Installed watch face entry parsed from iDO V3 command `0x0006` (`IDOV3GetDialList`).
 *
 * Note: per live firmware observations (`d3nd3/toobur-veryfit-research/DIAL.md`),
 * [isActiveReported] can be stale after switching faces via `0x0008`. Treat it as advisory only.
 */
data class WatchDialEntry(
    val name: String,
    val dialType: Int,
    val isActiveReported: Boolean
)

/**
 * Result of V3 command `0x0006` (`IDOV3GetDialList`).
 */
data class WatchDialList(
    val version: Int,
    val availableCount: Int,
    val fileMaxSize: Long,
    val dials: List<WatchDialEntry>
)

/**
 * Result of V3 command `0x0008` (`IDOV3SetDial`).
 */
data class WatchDialSetResult(
    val errCode: Int,
    val operate: Int,
    val fileName: String
) {
    /**
     * Vendor schema puts `err_code` at payload[0] (`0` = success) and `operate` echo at payload[1].
     * (Avoids the known Gadgetbridge bug that reads payload[1] == 1 instead of payload[0] == 0.)
     */
    val isSuccess: Boolean get() = errCode == 0
}

/**
 * Decoded V3 response frame after reassembly and CRC validation.
 */
data class V3Frame(
    val cmd: Int,
    val seq: Int,
    val payload: ByteArray,
    val crcValid: Boolean
)

/**
 * Verified iDO / VeryFit V3 (`0x33 DA AD DA AD`) framing, CRC16-CCITT, and dial-list helpers.
 *
 * Wire layout:
 * ```
 * [0]      0x33
 * [1..4]   DA AD DA AD   (v3 preamble)
 * [5]      0x01          (protocol version)
 * [6..7]   len u16 LE    (= frame.size - 3, i.e. bytes [1 .. frame.size - 3] before 2B CRC)
 * [8..9]   cmd u16 LE
 * [10..11] seq u16 LE
 * [12..]   payload
 * [last 2] CRC16-CCITT-FALSE (poly 0x1021, init 0xFFFF) over bytes [1 .. frame.size - 3], LE
 * ```
 *
 * Verified byte-for-byte against live captures from `d3nd3/toobur-veryfit-research`:
 * - `0x001A` (seq `0x0002`): `33 DA AD DA AD 01 0B 00 1A 00 02 00 5F F9`
 * - `0x0007` (seq `0x0150`): `33 DA AD DA AD 01 0B 00 07 00 50 01 82 A3`
 * - `0x0006` (seq `0x0200`): `33 DA AD DA AD 01 0B 00 06 00 00 02 EA EB`
 */
object IdoV3Protocol {

    const val START_BYTE: Byte = 0x33
    const val PROTOCOL_VERSION: Byte = 0x01
    val PREAMBLE = byteArrayOf(0xDA.toByte(), 0xAD.toByte(), 0xDA.toByte(), 0xAD.toByte())

    const val CMD_HEALTH_SYNC = 0x0004
    const val CMD_HEALTH_SIZES = 0x0005
    const val CMD_GET_DIAL_LIST = 0x0006
    const val CMD_WRITE_DIAL_META = 0x0007
    const val CMD_SET_DIAL = 0x0008
    const val CMD_SET_HR_MODE = 0x0009
    const val CMD_GET_ALARMS = 0x000F
    const val CMD_GET_FUNC_TABLE_V3 = 0x001A

    const val DIAL_OPERATE_QUERY = 0x00
    const val DIAL_OPERATE_SET = 0x01
    const val DIAL_OPERATE_REPLACE_PREPARE = 0x03

    /**
     * Maximum payload bytes before switching from normal pipe (`0x0AF6`/`0x0AF7`)
     * to bulk pipe (`0x0AF1`/`0x0AF2`).
     */
    const val NORMAL_PIPE_MAX_FRAME_BYTES = 50

    /**
     * VeryFit connect prelude required before V3 commands are accepted by the watch.
     */
    fun buildConnectPrelude(seqFuncTableV3: Int = 0x0002): List<ByteArray> = listOf(
        byteArrayOf(0x02, 0x01), // GET device info
        byteArrayOf(0x02, 0x02), // GET base func table
        byteArrayOf(0x02, 0x07), // GET extended func table
        byteArrayOf(0x02, 0xF0.toByte()), // GET MTU / PHY
        buildGetFuncTableV3(seqFuncTableV3)
    )

    fun crc16CcittFalse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        val end = (offset + length).coerceAtMost(data.size)
        for (i in offset until end) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc and 0xFFFF
    }

    fun buildFrame(cmd: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val totalLen = 14 + payload.size
        val lenField = totalLen - 3 // every byte after leading 0x33, before 2B CRC
        val frame = ByteArray(totalLen)

        frame[0] = START_BYTE
        frame[1] = PREAMBLE[0]
        frame[2] = PREAMBLE[1]
        frame[3] = PREAMBLE[2]
        frame[4] = PREAMBLE[3]
        frame[5] = PROTOCOL_VERSION
        writeU16LE(frame, 6, lenField)
        writeU16LE(frame, 8, cmd)
        writeU16LE(frame, 10, seq)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, frame, 12, payload.size)
        }
        val crc = crc16CcittFalse(frame, offset = 1, length = totalLen - 3)
        writeU16LE(frame, totalLen - 2, crc)
        return frame
    }

    fun buildGetFuncTableV3(seq: Int = 0x0002): ByteArray =
        buildFrame(CMD_GET_FUNC_TABLE_V3, seq)

    fun buildGetDialList(seq: Int): ByteArray =
        buildFrame(CMD_GET_DIAL_LIST, seq)

    /**
     * Build V3 `0x0008` request to switch (`operate = 1`) or request dynamic size change /
     * prepare replacement (`operate = 3`) for an existing dial slot.
     *
     * Payload is exactly 31 bytes: `[operate:1B] [ASCII name zero-padded to 30B]`.
     */
    fun buildSetDial(seq: Int, fileName: String, operate: Int = DIAL_OPERATE_SET): ByteArray {
        val payload = ByteArray(31)
        payload[0] = (operate and 0xFF).toByte()
        val nameBytes = fileName.toByteArray(StandardCharsets.US_ASCII)
        val copyLen = nameBytes.size.coerceAtMost(30)
        System.arraycopy(nameBytes, 0, payload, 1, copyLen)
        return buildFrame(CMD_SET_DIAL, seq, payload)
    }

    fun isV3Header(data: ByteArray): Boolean {
        return data.size >= 12 &&
            data[0] == START_BYTE &&
            data[1] == PREAMBLE[0] &&
            data[2] == PREAMBLE[1] &&
            data[3] == PREAMBLE[2] &&
            data[4] == PREAMBLE[3]
    }

    fun isV3Continuation(data: ByteArray): Boolean {
        return data.size >= 2 && data[0] == START_BYTE && !isV3Header(data)
    }

    /**
     * Parse a complete, reassembled V3 frame.
     */
    fun parseFrame(raw: ByteArray): V3Frame? {
        if (raw.size < 14 || !isV3Header(raw)) return null
        val lenField = readU16LE(raw, 6)
        val expectedTotal = lenField + 3
        if (raw.size < expectedTotal) return null

        val frame = if (raw.size == expectedTotal) raw else raw.copyOf(expectedTotal)
        val cmd = readU16LE(frame, 8)
        val seq = readU16LE(frame, 10)
        val payloadEnd = expectedTotal - 2
        val payload = if (payloadEnd > 12) frame.copyOfRange(12, payloadEnd) else ByteArray(0)
        val receivedCrc = readU16LE(frame, expectedTotal - 2)
        val computedCrc = crc16CcittFalse(frame, offset = 1, length = expectedTotal - 3)
        return V3Frame(
            cmd = cmd,
            seq = seq,
            payload = payload,
            crcValid = (receivedCrc == computedCrc)
        )
    }

    /**
     * Parse payload of V3 `0x0006` (`IDOV3GetDialList`).
     *
     * Verified byte-for-byte against the CRC-valid A200 capture (`CRC 0x0E18`, 43-byte payload):
     * Header (7 B): `[version:1B] [available_count:1B] [file_max_size_lo16:u16 LE] [pad:1B] [hdr_extra:1B] [active_idx:1B]`
     * Item:         `[dial_type:1B] [name_len:1B] [00 00 00] [name ASCII]`
     */
    fun parseDialListPayload(payload: ByteArray): WatchDialList? {
        if (payload.size < 7) return null
        val version = payload[0].toInt() and 0xFF
        val count = payload[1].toInt() and 0xFF
        // Toobur A200 stores fileMaxSize at offset 2..3 (0x0100 = 256);
        // boAt Xtend (ID206, fw 15) returned `01 07 00 00 00 58 02` (0x0258 = 600 at offset 5..6).
        val maxFrom2 = readU16LE(payload, 2).toLong()
        val fileMaxSize = if (maxFrom2 > 0L) maxFrom2 else readU16LE(payload, 5).toLong()
        val reportedActiveIndex = payload[6].toInt() and 0xFF // 1-based advisory index (can be stale)

        val dials = mutableListOf<WatchDialEntry>()
        var offset = 7
        var idx = 1
        while (offset + 5 <= payload.size && dials.size < count) {
            val dialType = payload[offset].toInt() and 0xFF
            val nameLen = payload[offset + 1].toInt() and 0xFF
            offset += 5 // type (1B) + nameLen (1B) + 3 reserved bytes
            if (nameLen == 0 || offset + nameLen > payload.size) break
            val name = String(payload, offset, nameLen, StandardCharsets.US_ASCII)
                .trimEnd('\u0000')
            dials.add(
                WatchDialEntry(
                    name = name,
                    dialType = dialType,
                    isActiveReported = (idx == reportedActiveIndex)
                )
            )
            offset += nameLen
            idx++
        }

        return WatchDialList(
            version = version,
            availableCount = count,
            fileMaxSize = fileMaxSize,
            dials = dials
        )
    }

    /**
     * Parse payload of V3 `0x0008` (`IDOV3SetDial`).
     *
     * Payload: `[err_code:1B] [operate:1B] [file_name ASCII zero-padded]`
     */
    fun parseSetDialPayload(payload: ByteArray): WatchDialSetResult? {
        if (payload.size < 2) return null
        val errCode = payload[0].toInt() and 0xFF
        val operate = payload[1].toInt() and 0xFF
        val rawName = if (payload.size > 2) {
            String(payload, 2, payload.size - 2, StandardCharsets.US_ASCII)
                .substringBefore('\u0000')
        } else {
            ""
        }
        return WatchDialSetResult(
            errCode = errCode,
            operate = operate,
            fileName = rawName
        )
    }

    /**
     * Reassembles multi-packet V3 notifications arriving on `0x0AF7` / `0x0AF2`.
     * Continuation chunks on iDO firmware start with `0x33` (e.g. `33 00 ...`) and strip
     * their single leading `0x33` byte (or `33` byte prefix) — wait: live A200 captures show
     * continuation notifications have a `0x33` start byte followed immediately by the remaining
     * body bytes (e.g. `33 ...` + `33 00...`).
     */
    class FrameReassembler {
        private val buffer = ByteArrayOutputStream()
        private var expectedTotal = 0

        @Synchronized
        fun reset() {
            buffer.reset()
            expectedTotal = 0
        }

        /**
         * Feed one incoming BLE notification. Returns a complete [V3Frame] once all bytes arrive,
         * or `null` if more continuation chunks are needed or the packet is not V3.
         */
        @Synchronized
        fun accept(packet: ByteArray): V3Frame? {
            if (packet.isEmpty() || packet[0] != START_BYTE) return null

            if (isV3Header(packet)) {
                buffer.reset()
                expectedTotal = readU16LE(packet, 6) + 3
                if (expectedTotal < 14 || expectedTotal > 4096) {
                    reset()
                    return null
                }
                buffer.write(packet)
            } else if (expectedTotal > 0) {
                // Continuation packet: strip the leading 0x33 framing byte if present
                if (packet.size > 1) {
                    buffer.write(packet, 1, packet.size - 1)
                }
            } else {
                return null
            }

            if (buffer.size() >= expectedTotal) {
                val complete = buffer.toByteArray()
                reset()
                return parseFrame(complete)
            }
            return null
        }
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readU32LE(data: ByteArray, offset: Int): Long {
        return (data[offset].toLong() and 0xFFL) or
            ((data[offset + 1].toLong() and 0xFFL) shl 8) or
            ((data[offset + 2].toLong() and 0xFFL) shl 16) or
            ((data[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun writeU16LE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
