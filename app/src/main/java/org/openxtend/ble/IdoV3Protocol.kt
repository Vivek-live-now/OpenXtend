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
 * Result of V3 command `0x0016` (`protocol_v3_voice_reply_txt_send` / evt `5025`).
 *
 * Hardware-verified on boAt Xtend (ID206, fw 15): watch renders the text on the native Alexa
 * screen and replies with `payload = [0x01]` (`protocol_v3_voice_reply_txt_handle` maps
 * `payload[0]` directly to JSON `"is_success"`, where `1` = accepted / success).
 */
data class VoiceReplyTxtResult(
    val statusCode: Int
) {
    val isSuccess: Boolean get() = statusCode == 0x01
}

/**
 * Single alarm slot used by iDO V3 commands `0x000E` (`IDOV3SetAlarm`) and `0x000F` (`IDOV3GetAlarm`).
 *
 * Verified byte-for-byte against official VeryFit logcats (`set_alarms_and_sports.txt` & `get_alarm.txt`):
 * - `id`: 1-based slot ID (`1..10`)
 * - `active`: `true` -> `status = 0x55` (displayed/exists), `false` -> `status = 0xAA` (hidden/deleted)
 * - `enabled`: maps to `repeat` bit 0 (`1` = on, `0` = off)
 * - `repeatDaysMask`: 7-bit Mon..Sun mask (maps to `repeat` bits 1..7; `0x00` = once, `0x7F` = daily)
 */
data class WatchAlarmItem(
    val id: Int,
    val active: Boolean = false,
    val enabled: Boolean = false,
    val type: Int = 0,
    val hour: Int = 0,
    val minute: Int = 0,
    val repeatDaysMask: Int = 0x00,
    val snoozeDuration: Int = 0,
    val delayMin: Int = 10,
    val repeatTimes: Int = 0,
    val shockOnOff: Int = 1,
    val name: String = ""
)

data class WatchAlarmList(
    val version: Int,
    val count: Int,
    val items: List<WatchAlarmItem>
)

data class WatchAlarmSetResult(
    val statusCode: Int
) {
    val isSuccess: Boolean get() = statusCode == 0
}

data class WatchScreenInfo(
    val familyName: String,
    val width: Int,
    val height: Int,
    val format: Int,
    val sizeX100: Int,
    val blockSize: Int,
    val isV10: Boolean
) {
    val summary: String
        get() = "${width}×$height fmt=0x${"%02X".format(format)} blk=$blockSize size100=$sizeX100" +
            if (familyName.isNotBlank()) " font=$familyName" else ""
}

data class WallpaperDialStyleResult(
    val errCode: Int,
    val operate: Int,
    val location: Int,
    val hideType: Int,
    val timeColor: Int,
    val widgetType: Int,
    val widgetIconColor: Int,
    val widgetNumColor: Int
) {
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
 * Parsed payload of iDO V3 `0x0004` health sync response (`START` or `STOP`).
 * Note: live VeryFit captures confirm `0x0004` RX frames carry NO trailing 2-byte CRC16
 * and use `len = total_wire_len - 1`.
 */
data class HealthSyncReply(
    val operate: Int,
    val dataType: Int,
    val flag1: Int,
    val saveOffset: Int,
    val itemCount: Int,
    val headSize: Int,
    val dataSize: Int,
    val latestValue: Int = 0,
    val averageValue: Int = 0,
    val sampleCount: Int = 0,
    val year: Int = 0,
    val month: Int = 0,
    val day: Int = 0
) {
    val isStart: Boolean get() = operate == IdoV3Protocol.HEALTH_OPERATE_START
    val isStop: Boolean get() = operate == IdoV3Protocol.HEALTH_OPERATE_STOP
}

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
    const val CMD_SET_ALARMS = 0x000E
    const val CMD_GET_ALARMS = 0x000F
    const val CMD_VOICE_REPLY_TXT = 0x0016
    const val CMD_GET_FUNC_TABLE_V3 = 0x001A
    const val CMD_SET_WALLPAPER_DIAL = 0x0032

    const val ALARM_SLOT_COUNT = 10
    const val ALARM_ITEM_BYTES = 34
    const val ALARM_NAME_BYTES = 24
    const val ALARM_MAX_NAME_UTF8_BYTES = 23
    const val ALARM_STATUS_ACTIVE = 0x55
    const val ALARM_STATUS_HIDDEN = 0xAA

    const val VOICE_REPLY_DEFAULT_VERSION = 0x02
    const val MAX_VOICE_REPLY_TITLE_BYTES = 31
    const val MAX_VOICE_REPLY_TEXT_BYTES = 511

    const val DIAL_OPERATE_QUERY = 0x00
    const val DIAL_OPERATE_SET = 0x01
    const val DIAL_OPERATE_DELETE = 0x02
    const val DIAL_OPERATE_REPLACE_PREPARE = 0x03

    const val HEALTH_OPERATE_START = 0x00
    const val HEALTH_OPERATE_STOP = 0x01

    const val HEALTH_TYPE_SPO2 = 0x01
    const val HEALTH_TYPE_STRESS = 0x02
    const val HEALTH_TYPE_HR = 0x03
    const val HEALTH_TYPE_SLEEP = 0x07

    /**
     * Build V3 `0x0004` health sync request (19 B on wire, sent over `0x0AF6`).
     * Verified against official VeryFit Android btsnoop captures:
     * `33 DA AD DA AD 01 10 00 04 00 [seq LE] [operate] [dataType] [isDayData] [saveOffset16 LE] [CRC16 LE]`
     *
     * - `dataType`: `0x01` SpO2, `0x02` Stress/pressure, `0x03` HR (`isDayData = true` / `0x01`);
     *   `0x07` Sleep (`isDayData = false` / `0x00`).
     */
    fun buildHealthSyncRequest(
        seq: Int,
        operate: Int,
        dataType: Int,
        saveOffset: Int = 0
    ): ByteArray {
        val isDayData = dataType == HEALTH_TYPE_SPO2 ||
            dataType == HEALTH_TYPE_STRESS ||
            dataType == HEALTH_TYPE_HR
        val payload = ByteArray(5)
        payload[0] = (operate and 0xFF).toByte()
        payload[1] = (dataType and 0xFF).toByte()
        payload[2] = if (isDayData) 0x01 else 0x00
        val offsetToSend = if (operate == HEALTH_OPERATE_STOP) 0 else saveOffset
        writeU16LE(payload, 3, offsetToSend)
        return buildFrame(CMD_HEALTH_SYNC, seq, payload)
    }

    /**
     * Parse payload of V3 `0x0004` health sync RX (no trailing CRC16).
     * Common header (14 B): `[operate:1] [dataType:1] [flag1:1] [saveOffset:2 LE] [itemCount:2 LE] [headSize:2 LE] [dataSize:4 LE] [reserved:1]`
     * Type-specific header starts at `payload[14]` (wire offset 26).
     */
    fun parseHealthSyncPayload(payload: ByteArray): HealthSyncReply? {
        if (payload.size < 14) return null
        val operate = payload[0].toInt() and 0xFF
        val dataType = payload[1].toInt() and 0xFF
        val flag1 = payload[2].toInt() and 0xFF
        val saveOffset = readU16LE(payload, 3)
        val itemCount = readU16LE(payload, 5)
        val headSize = readU16LE(payload, 7)
        val dataSize = readU32LE(payload, 9).toInt().coerceAtLeast(0)

        var latest = 0
        var avg = 0
        var validCount = 0
        var year = 0
        var month = 0
        var day = 0

        val typeHeaderOffset = 14
        val itemsOffset = typeHeaderOffset + headSize
        if (operate == HEALTH_OPERATE_START && payload.size >= typeHeaderOffset + headSize) {
            when (dataType) {
                HEALTH_TYPE_HR -> {
                    // Verified 29-byte header: year(2), month(1), day(1), startSec(4), ..., itemsLen(4)
                    if (headSize >= 4) {
                        year = readU16LE(payload, typeHeaderOffset)
                        month = payload[typeHeaderOffset + 2].toInt() and 0xFF
                        day = payload[typeHeaderOffset + 3].toInt() and 0xFF
                    }
                    // Samples: (delta_sec u8, bpm u8); bpm == 0 is a delta-overflow spacer!
                    var sum = 0
                    var i = itemsOffset
                    val end = (itemsOffset + dataSize).coerceAtMost(payload.size)
                    while (i + 1 < end) {
                        val bpm = payload[i + 1].toInt() and 0xFF
                        if (bpm in 30..220) {
                            latest = bpm
                            sum += bpm
                            validCount++
                        }
                        i += 2
                    }
                    if (validCount > 0) avg = sum / validCount
                }
                HEALTH_TYPE_STRESS -> {
                    // Verified 13-byte header: year(2), month(1), day(1), startMin(4), flag(1), itemsLen(4)
                    if (headSize >= 4) {
                        year = readU16LE(payload, typeHeaderOffset)
                        month = payload[typeHeaderOffset + 2].toInt() and 0xFF
                        day = payload[typeHeaderOffset + 3].toInt() and 0xFF
                    }
                    // Samples: (delta_min u8, score 1..99 u8)
                    var sum = 0
                    var i = itemsOffset
                    val end = (itemsOffset + dataSize).coerceAtMost(payload.size)
                    while (i + 1 < end) {
                        val score = payload[i + 1].toInt() and 0xFF
                        if (score in 1..99) {
                            latest = score
                            sum += score
                            validCount++
                        }
                        i += 2
                    }
                    if (validCount > 0) avg = sum / validCount
                }
                HEALTH_TYPE_SPO2 -> {
                    // 13-byte header matches stress; sample pairs parsed defensively (50..100%)
                    if (headSize >= 4) {
                        year = readU16LE(payload, typeHeaderOffset)
                        month = payload[typeHeaderOffset + 2].toInt() and 0xFF
                        day = payload[typeHeaderOffset + 3].toInt() and 0xFF
                    }
                    var sum = 0
                    var i = itemsOffset
                    val end = (itemsOffset + dataSize).coerceAtMost(payload.size)
                    while (i + 1 < end) {
                        val spo2 = payload[i + 1].toInt() and 0xFF
                        if (spo2 in 50..100) {
                            latest = spo2
                            sum += spo2
                            validCount++
                        }
                        i += 2
                    }
                    if (validCount > 0) avg = sum / validCount
                }
                HEALTH_TYPE_SLEEP -> {
                    // V3 sleep 40-byte header: getUp(6) @8, totalMinute u16 LE @14..15
                    if (headSize >= 16) {
                        year = readU16LE(payload, typeHeaderOffset + 2)
                        month = payload[typeHeaderOffset + 4].toInt() and 0xFF
                        day = payload[typeHeaderOffset + 5].toInt() and 0xFF
                        val totalMin = readU16LE(payload, typeHeaderOffset + 14)
                        if (totalMin in 1..1440) {
                            latest = totalMin
                            avg = totalMin
                            validCount = 1
                        }
                    }
                }
            }
        }

        return HealthSyncReply(
            operate = operate,
            dataType = dataType,
            flag1 = flag1,
            saveOffset = saveOffset,
            itemCount = itemCount,
            headSize = headSize,
            dataSize = dataSize,
            latestValue = latest,
            averageValue = avg,
            sampleCount = validCount,
            year = year,
            month = month,
            day = day
        )
    }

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
     * Build V3 `0x000F` (`IDOV3GetAlarm` / evt `5018`).
     * Verified byte-for-byte against `get_alarm.txt`:
     * `33 DA AD DA AD 01 0C 00 0F 00 [seq LE] [flag=0x00] [CRC16 LE]`
     */
    fun buildGetAlarms(seq: Int, flag: Int = 0): ByteArray =
        buildFrame(CMD_GET_ALARMS, seq, byteArrayOf((flag and 0xFF).toByte()))

    /**
     * Build V3 `0x000E` (`IDOV3SetAlarm` / evt `5017`, 356 B incl. leading `0x33`, 10 × 34 B slots).
     *
     * Verified byte-for-byte (including CRC16 `0xC27D`) against VeryFit capture `set_alarms_and_sports.txt`:
     * - `[0]` version (`0x00`)
     * - `[1]` num (`0x0A` = 10)
     * - Per 34-byte item:
     *   - `[0]` alarm_id (`1..10`)
     *   - `[1]` status (`0x55` = active/displayed, `0xAA` = hidden/deleted)
     *   - `[2]` type (`0` = wake up .. `7` = other)
     *   - `[3]` hour (`0..23`)
     *   - `[4]` minute (`0..59`)
     *   - `[5]` repeat (`bit0` = master on/off switch, `bit1..7` = Mon..Sun)
     *   - `[6]` tsnooze_duration (`0x00`)
     *   - `[7]` delay_min (`0x0A` = 10)
     *   - `[8]` repeat_times (`0x00`)
     *   - `[9]` shock_on_off (`0x01` = vibration on)
     *   - `[10..33]` name UTF-8 null-padded (max 23 bytes + NUL)
     */
    fun buildSetAlarms(
        seq: Int,
        alarms: List<WatchAlarmItem>,
        version: Int = 0
    ): ByteArray {
        val byId = alarms.associateBy { it.id.coerceIn(1, ALARM_SLOT_COUNT) }
        val payload = ByteArray(2 + ALARM_SLOT_COUNT * ALARM_ITEM_BYTES)
        payload[0] = (version and 0xFF).toByte()
        payload[1] = ALARM_SLOT_COUNT.toByte()

        for (slotId in 1..ALARM_SLOT_COUNT) {
            val item = byId[slotId]
            val off = 2 + (slotId - 1) * ALARM_ITEM_BYTES
            payload[off] = slotId.toByte()
            if (item == null || !item.active) {
                payload[off + 1] = ALARM_STATUS_HIDDEN.toByte()
                payload[off + 2] = 0x00
                payload[off + 3] = 0x00
                payload[off + 4] = 0x00
                payload[off + 5] = 0x00
                payload[off + 6] = 0x00
                payload[off + 7] = 0x0A
                payload[off + 8] = 0x00
                payload[off + 9] = 0x01
            } else {
                val repeatByte = (((item.repeatDaysMask and 0x7F) shl 1) or if (item.enabled) 1 else 0) and 0xFF
                payload[off + 1] = ALARM_STATUS_ACTIVE.toByte()
                payload[off + 2] = (item.type and 0xFF).toByte()
                payload[off + 3] = item.hour.coerceIn(0, 23).toByte()
                payload[off + 4] = item.minute.coerceIn(0, 59).toByte()
                payload[off + 5] = repeatByte.toByte()
                payload[off + 6] = (item.snoozeDuration and 0xFF).toByte()
                payload[off + 7] = (item.delayMin.coerceIn(0, 60)).toByte()
                payload[off + 8] = (item.repeatTimes and 0xFF).toByte()
                payload[off + 9] = (item.shockOnOff and 0xFF).toByte()
                val nameBytes = truncateUtf8(item.name.trim(), ALARM_MAX_NAME_UTF8_BYTES)
                if (nameBytes.isNotEmpty()) {
                    System.arraycopy(nameBytes, 0, payload, off + 10, nameBytes.size)
                }
            }
        }
        return buildFrame(CMD_SET_ALARMS, seq, payload)
    }

    fun parseGetAlarmsPayload(payload: ByteArray): WatchAlarmList? {
        if (payload.size < 2) return null
        val version = payload[0].toInt() and 0xFF
        val count = payload[1].toInt() and 0xFF
        val items = mutableListOf<WatchAlarmItem>()
        for (i in 0 until count.coerceAtMost(ALARM_SLOT_COUNT)) {
            val off = 2 + i * ALARM_ITEM_BYTES
            if (off + ALARM_ITEM_BYTES > payload.size) break
            val id = (payload[off].toInt() and 0xFF).let { if (it == 0) i + 1 else it }
            val status = payload[off + 1].toInt() and 0xFF
            val type = payload[off + 2].toInt() and 0xFF
            val hour = (payload[off + 3].toInt() and 0xFF).coerceIn(0, 23)
            val minute = (payload[off + 4].toInt() and 0xFF).coerceIn(0, 59)
            val repeatByte = payload[off + 5].toInt() and 0xFF
            val snooze = payload[off + 6].toInt() and 0xFF
            val delayMin = payload[off + 7].toInt() and 0xFF
            val repeatTimes = payload[off + 8].toInt() and 0xFF
            val shock = payload[off + 9].toInt() and 0xFF
            var nameEnd = off + 10
            while (nameEnd < off + ALARM_ITEM_BYTES && payload[nameEnd] != 0.toByte()) {
                nameEnd++
            }
            val name = if (nameEnd > off + 10) {
                String(payload, off + 10, nameEnd - (off + 10), StandardCharsets.UTF_8)
            } else ""
            val active = (status == ALARM_STATUS_ACTIVE)
            items.add(
                WatchAlarmItem(
                    id = id,
                    active = active,
                    enabled = active && ((repeatByte and 0x01) != 0),
                    type = type,
                    hour = hour,
                    minute = minute,
                    repeatDaysMask = (repeatByte ushr 1) and 0x7F,
                    snoozeDuration = snooze,
                    delayMin = delayMin,
                    repeatTimes = repeatTimes,
                    shockOnOff = shock,
                    name = name
                )
            )
        }
        return WatchAlarmList(version = version, count = count, items = items)
    }

    fun parseSetAlarmsPayload(payload: ByteArray): WatchAlarmSetResult? {
        if (payload.isEmpty()) return null
        return WatchAlarmSetResult(statusCode = payload[0].toInt() and 0xFF)
    }

    fun buildGetScreenInfo(seq: Int): ByteArray =
        buildFrame(CMD_WRITE_DIAL_META, seq)

    /**
     * Build V3 `0x0016` (`protocol_v3_voice_reply_txt_send` / `IDOV3SetVoiceReplyTxt`, evt `5025`).
     *
     * Verified byte-for-byte from unstripped `protocol_c` (`_protocol_v3_voice_reply_txt_send` at
     * `0x19ccc8`, `_send_packet` at `0x196d64`, JSON handler at `0x91638..0x959d4`):
     * ```
     * [0]       version:u8           (official doc: 2)
     * [1]       flag_is_continue:u8  (0 = stop/final answer, 1 = continue listening)
     * [2]       title_len:u8         (max 31 UTF-8 bytes)
     * [3..4]    text_len:u16 LE      (max 511 UTF-8 bytes)
     * [5..]     title UTF-8 bytes
     * [5+tLen.] text_content UTF-8 bytes
     * ```
     * Use [splitFrameForTx] before writing over `0x0AF6` so frames longer than the watch TX MTU
     * are split with a leading `0x33` byte on every chunk (matching `_process_tx_buff` `0x164334`).
     */
    fun buildVoiceReplyTxt(
        seq: Int,
        title: String,
        text: String,
        version: Int = VOICE_REPLY_DEFAULT_VERSION,
        flagIsContinue: Boolean = false
    ): ByteArray {
        val titleBytes = truncateUtf8(title.trim(), MAX_VOICE_REPLY_TITLE_BYTES)
        val textBytes = truncateUtf8(text.trim(), MAX_VOICE_REPLY_TEXT_BYTES)
        val payload = ByteArray(5 + titleBytes.size + textBytes.size)
        payload[0] = (version and 0xFF).toByte()
        payload[1] = if (flagIsContinue) 0x01 else 0x00
        payload[2] = (titleBytes.size and 0xFF).toByte()
        writeU16LE(payload, 3, textBytes.size)
        if (titleBytes.isNotEmpty()) {
            System.arraycopy(titleBytes, 0, payload, 5, titleBytes.size)
        }
        if (textBytes.isNotEmpty()) {
            System.arraycopy(textBytes, 0, payload, 5 + titleBytes.size, textBytes.size)
        }
        return buildFrame(CMD_VOICE_REPLY_TXT, seq, payload)
    }

    /**
     * Parse payload of V3 `0x0016` (`protocol_v3_voice_reply_txt_cmd_evt_cb_handle` at `0x19ce64`).
     * `payload[0]` maps directly to JSON `"is_success"` (`0x01` = success, confirmed on live
     * boAt Xtend `fw 15` hardware where `[01]` rendered the reply on the native Alexa screen).
     */
    fun parseVoiceReplyTxtPayload(payload: ByteArray): VoiceReplyTxtResult? {
        if (payload.isEmpty()) return null
        return VoiceReplyTxtResult(statusCode = payload[0].toInt() and 0xFF)
    }

    /**
     * Split a V3 frame built by [buildFrame] into BLE write packets matching `_process_tx_buff`
     * (`0x164334`): every packet begins with `0x33` followed by up to `maxPacketSize - 1` bytes
     * of the frame body (excluding the single logical leading `0x33`).
     *
     * On boAt Xtend (`mtu = 140`, `02 F0` `txMax = 132`): `maxPacketSize = 132`, `maxBody = 131`.
     */
    fun splitFrameForTx(frame: ByteArray, mtu: Int, f0TxMax: Int = 0): List<ByteArray> {
        if (frame.isEmpty()) return emptyList()
        val attPayloadMax = if (mtu > 23) mtu - 3 else 20
        val maxPacketSize = if (f0TxMax > 4) minOf(attPayloadMax, f0TxMax) else attPayloadMax
        val safeMaxPacket = maxPacketSize.coerceAtLeast(20)
        if (frame.size <= safeMaxPacket) return listOf(frame)

        val hasLeadingStart = frame[0] == START_BYTE
        val bodyStart = if (hasLeadingStart) 1 else 0
        val maxBody = (safeMaxPacket - 1).coerceAtLeast(16)
        val packets = mutableListOf<ByteArray>()
        var offset = bodyStart
        while (offset < frame.size) {
            val len = (frame.size - offset).coerceAtMost(maxBody)
            val pkt = ByteArray(1 + len)
            pkt[0] = START_BYTE
            System.arraycopy(frame, offset, pkt, 1, len)
            packets.add(pkt)
            offset += len
        }
        return packets
    }

    /**
     * Truncates [value] on a valid UTF-8 character boundary so the encoded byte count is `<= maxBytes`.
     */
    internal fun truncateUtf8(value: String, maxBytes: Int): ByteArray {
        if (maxBytes <= 0 || value.isEmpty()) return ByteArray(0)
        val full = value.toByteArray(StandardCharsets.UTF_8)
        if (full.size <= maxBytes) return full
        var end = maxBytes
        // Back off past UTF-8 continuation bytes (10xxxxxx) to stay on a codepoint start
        while (end > 0 && (full[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return full.copyOf(end)
    }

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

    /**
     * Build V3 `0x0032` (`IDOV3SetWallpaperDialStyle` / `protocol_watch_face_set_wallpaper_dial`).
     * Verified byte-for-byte from `libprotocol_c.so` (`0x20937c..0x209444`, `0x3b1f78`):
     * 26-byte payload: `[operate:u8] [location:u8] [hideType:u8] [timeColor:u32 LE] [widgetType:u8] [widgetIconColor:u32 LE] [widgetNumColor:u32 LE] [10 zero bytes]`.
     */
    fun buildSetWallpaperDialStyle(
        seq: Int,
        operate: Int = 1,
        location: Int = 0,
        hideType: Int = 0,
        timeColor: Int = 0xFFFFFF,
        widgetType: Int = 1,
        widgetIconColor: Int = 0xFFFFFF,
        widgetNumColor: Int = 0xFFFFFF
    ): ByteArray {
        val payload = ByteArray(26)
        payload[0] = (operate and 0xFF).toByte()
        payload[1] = (location and 0xFF).toByte()
        payload[2] = (hideType and 0xFF).toByte()
        writeU32LE(payload, 3, timeColor.toLong() and 0xFFFFFFFFL)
        payload[7] = (widgetType and 0xFF).toByte()
        writeU32LE(payload, 8, widgetIconColor.toLong() and 0xFFFFFFFFL)
        writeU32LE(payload, 12, widgetNumColor.toLong() and 0xFFFFFFFFL)
        return buildFrame(CMD_SET_WALLPAPER_DIAL, seq, payload)
    }

    /**
     * Parse V3 `0x0032` reply (`_ZL42protocol_watch_face_new_set_data_cb_handle` at `0x20a36c`).
     */
    fun parseSetWallpaperDialPayload(payload: ByteArray): WallpaperDialStyleResult? {
        if (payload.size < 17) return null
        return WallpaperDialStyleResult(
            errCode = payload[0].toInt() and 0xFF,
            operate = payload[1].toInt() and 0xFF,
            location = payload[2].toInt() and 0xFF,
            hideType = payload[3].toInt() and 0xFF,
            timeColor = readU32LE(payload, 4).toInt(),
            widgetType = payload[8].toInt() and 0xFF,
            widgetIconColor = readU32LE(payload, 9).toInt(),
            widgetNumColor = readU32LE(payload, 13).toInt()
        )
    }

    /**
     * Parse V3 `0x0007` screen info reply (`protocol_watch_face_get_screen_info`), supporting both
     * legacy (19 B) and v10 (20 B with leading status/version byte) layouts from `libprotocol_c.so`.
     */
    fun parseScreenInfoPayload(payload: ByteArray): WatchScreenInfo? {
        if (payload.size < 19) return null
        val v10 = if (payload.size >= 20) {
            val w10 = readU16LE(payload, 11)
            val h10 = readU16LE(payload, 13)
            val blk10 = readU16LE(payload, 18)
            val wLeg = readU16LE(payload, 10)
            val hLeg = readU16LE(payload, 12)
            val blkLeg = readU16LE(payload, 17)
            val v10Plausible = w10 in 80..600 && h10 in 80..600 && blk10 in setOf(512, 1024, 2048, 4096)
            val legPlausible = wLeg in 80..600 && hLeg in 80..600 && blkLeg in setOf(512, 1024, 2048, 4096)
            v10Plausible && !legPlausible || ((payload[0].toInt() and 0xFF) < 0x20 && v10Plausible)
        } else {
            false
        }
        val nameOffset = if (v10) 1 else 0
        val wOffset = if (v10) 11 else 10
        val hOffset = if (v10) 13 else 12
        val fmtOffset = if (v10) 15 else 14
        val sizeOffset = if (v10) 16 else 15
        val blkOffset = if (v10) 18 else 17
        val rawName = String(payload, nameOffset, 10, StandardCharsets.US_ASCII)
            .substringBefore('\u0000')
            .filter { it.code in 0x20..0x7E }
        return WatchScreenInfo(
            familyName = rawName,
            width = readU16LE(payload, wOffset),
            height = readU16LE(payload, hOffset),
            format = payload[fmtOffset].toInt() and 0xFF,
            sizeX100 = readU16LE(payload, sizeOffset),
            blockSize = readU16LE(payload, blkOffset),
            isV10 = v10
        )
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
     *
     * Important verified quirk (`d3nd3/toobur-veryfit-research` btsnoop captures):
     * - `0x0004` (`CMD_HEALTH_SYNC`) RX frames have **NO trailing 2-byte CRC16** and use
     *   `len = total_wire_len - 1`.
     * - All other V3 frames (and all TX frames) use `len = total_wire_len - 3` with trailing CRC16.
     */
    fun parseFrame(raw: ByteArray): V3Frame? {
        if (raw.size < 12 || !isV3Header(raw)) return null
        val lenField = readU16LE(raw, 6)
        val cmd = readU16LE(raw, 8)
        val seq = readU16LE(raw, 10)

        if (cmd == CMD_HEALTH_SYNC) {
            val expectedTotal = lenField + 1
            if (raw.size < expectedTotal) return null
            val payload = if (expectedTotal > 12) raw.copyOfRange(12, expectedTotal) else ByteArray(0)
            return V3Frame(
                cmd = cmd,
                seq = seq,
                payload = payload,
                crcValid = true // 0x0004 RX omits CRC16 on iDO firmware
            )
        }

        if (raw.size < 14) return null
        val expectedTotal = lenField + 3
        if (raw.size < expectedTotal) return null

        val frame = if (raw.size == expectedTotal) raw else raw.copyOf(expectedTotal)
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
                val cmd = readU16LE(packet, 8)
                val lenField = readU16LE(packet, 6)
                expectedTotal = if (cmd == CMD_HEALTH_SYNC) lenField + 1 else lenField + 3
                val minLen = if (cmd == CMD_HEALTH_SYNC) 12 else 14
                if (expectedTotal < minLen || expectedTotal > 8192) {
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

    private fun writeU32LE(out: ByteArray, offset: Int, value: Long) {
        out[offset] = (value and 0xFFL).toByte()
        out[offset + 1] = ((value shr 8) and 0xFFL).toByte()
        out[offset + 2] = ((value shr 16) and 0xFFL).toByte()
        out[offset + 3] = ((value shr 24) and 0xFFL).toByte()
    }
}
