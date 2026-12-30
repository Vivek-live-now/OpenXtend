package org.openxtend.ble

import java.nio.charset.StandardCharsets
import java.util.Calendar

object IdoPacketEncoder {

    /**
     * GET 0x02 0x01: Request Device Info (firmware, device ID, battery status)
     */
    fun buildGetDeviceInfo(): ByteArray {
        return byteArrayOf(0x02, 0x01)
    }

    /**
     * GET 0x02 0x05: Request Battery Status (voltage in mV, charging status, level %)
     */
    fun buildGetBatteryInfo(): ByteArray {
        return byteArrayOf(0x02, 0x05)
    }

    /**
     * GET 0x02 0xA0: Request Live Telemetry (real-time steps and heart rate)
     */
    fun buildGetLiveData(): ByteArray {
        return byteArrayOf(0x02, 0xA0.toByte())
    }

    /**
     * GET 0x02 0x08: Query Activity / Steps
     */
    fun buildGetLiveActivity(): ByteArray {
        return byteArrayOf(0x02, 0x08)
    }

    /**
     * BIND 0x04 0x01: Start VeryFit/iDO pairing handshake
     * Packet: 04 01 F1 01 01 02 02 01 00 (9 bytes)
     * Triggers the pairing checkmark prompt on the boAt Xtend screen.
     */
    fun buildBindStart(): ByteArray {
        return byteArrayOf(
            0x04, 0x01,
            0xF1.toByte(),
            0x01, 0x01, 0x02, 0x02, 0x01, 0x00
        )
    }

    /**
     * UNBIND 0x04 0x02: Unpair watch
     */
    fun buildUnbind(): ByteArray {
        return byteArrayOf(0x04, 0x02)
    }

    /**
     * SET 0x03 0x01: Sync Time (16 bytes total)
     * Format: 03 01 [Y_LO] [Y_HI] [MONTH] [DAY] [HOUR] [MIN] [SEC] [WEEKDAY] 00 00 00 00 00 00
     */
    fun buildSetTime(calendar: Calendar = Calendar.getInstance()): ByteArray {
        val year = calendar.get(Calendar.YEAR)
        val month = (calendar.get(Calendar.MONTH) + 1).toByte()
        val day = calendar.get(Calendar.DAY_OF_MONTH).toByte()
        val hour = calendar.get(Calendar.HOUR_OF_DAY).toByte()
        val min = calendar.get(Calendar.MINUTE).toByte()
        val sec = calendar.get(Calendar.SECOND).toByte()
        val calDay = calendar.get(Calendar.DAY_OF_WEEK)
        // Convert to 1 (Mon) - 7 (Sun)
        val weekday = (if (calDay == Calendar.SUNDAY) 7 else calDay - 1).toByte()

        return byteArrayOf(
            0x03,
            0x01,
            (year and 0xFF).toByte(),
            ((year shr 8) and 0xFF).toByte(),
            month,
            day,
            hour,
            min,
            sec,
            weekday,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )
    }

    /**
     * SET 0x03 0x28: Raise-to-wake gesture toggle (9 bytes)
     * 0xAA = Enabled, 0x55 = Disabled
     */
    fun buildSetRaiseToWake(enabled: Boolean): ByteArray {
        val switchVal = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03, 0x28,
            switchVal,
            0x05, 0x01, 0x00, 0x00, 0x17, 0x3B
        )
    }

    /**
     * SET 0x03 0x2A: Music Control switch (4 bytes)
     * 0xAA = Enabled, 0x55 = Disabled
     */
    fun buildSetMusicControl(enabled: Boolean): ByteArray {
        val switchVal = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(0x03, 0x2A, switchVal, 0x55)
    }

    /**
     * SET 0x03 0x26: Find My Phone (Watch -> Phone)
     */
    fun buildFindPhone(timeoutSeconds: Int = 30): ByteArray {
        return byteArrayOf(0x03, 0x26, 0x01, timeoutSeconds.toByte())
    }

    /**
     * Find Watch / Find Device (Phone -> Watch vibration & buzzer).
     * Per A200-PROTOCOL.md: APP `06 04 00` start / `06 04 01` stop.
     * (Legacy `03 21` = VBUS 102 Lost Find.)
     */
    fun buildFindWatch(): ByteArray {
        return byteArrayOf(0x06, 0x04, 0x00)
    }

    /**
     * Stop Find Watch / Find Device alert (`06 04 01`).
     */
    fun buildFindWatchStop(): ByteArray {
        return byteArrayOf(0x06, 0x04, 0x01)
    }

    /**
     * Reboot MCU
     */
    fun buildReboot(): ByteArray {
        return byteArrayOf(0xF0.toByte(), 0x01)
    }

    /**
     * Shutdown MCU
     */
    fun buildShutdown(): ByteArray {
        return byteArrayOf(0xF0.toByte(), 0x03)
    }

    /**
     * MSG 0x05 0x01: Incoming Call Notification
     */
    fun buildCallAlert(callerName: String): ByteArray {
        val nameBytes = callerName.toByteArray(StandardCharsets.UTF_8).take(14).toByteArray()
        val payload = ByteArray(16)
        payload[0] = 0x00 // phone number length
        payload[1] = nameBytes.size.toByte()
        System.arraycopy(nameBytes, 0, payload, 2, nameBytes.size)

        val packet = ByteArray(20)
        packet[0] = 0x05 // MSG
        packet[1] = 0x01 // CALL
        packet[2] = 0x01 // total chunks
        packet[3] = 0x01 // serial
        System.arraycopy(payload, 0, packet, 4, 16)
        return packet
    }

    /**
     * MSG 0x05 0x02: Dismiss / End Call on Watch (`ID115Support.sendStopCallNotification()`).
     */
    fun buildCallEnd(): ByteArray {
        return byteArrayOf(0x05, 0x02, 0x01)
    }

    /**
     * Truncate [text] cleanly on a UTF-8 character boundary without exceeding [maxBytes].
     */
    private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        if (maxBytes <= 0 || text.isEmpty()) return ByteArray(0)
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charStr = String(Character.toChars(cp))
            val bytes = charStr.toByteArray(StandardCharsets.UTF_8)
            if (used + bytes.size > maxBytes) break
            sb.append(charStr)
            used += bytes.size
            i += Character.charCount(cp)
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * MSG 0x05 0x03: App Notification (WhatsApp, SMS, Telegram, Gemini mirror, etc.)
     * Verified against `orangebrush/angelfit` `protocol_send_notice.c` and Gadgetbridge `SendNotificationOperation.java`:
     * Payload header: `[typeId, messageLen, phoneLen, contactLen]` followed by `[phoneBytes, senderBytes, messageBytes]`.
     * Returns 20-byte BLE frames with 1-based `serial = 1..totalChunks` (ACKed on `0x0AF7` with `05 03 .. serial`).
     */
    fun buildNotificationPackets(
        typeId: Int,
        sender: String,
        message: String
    ): List<ByteArray> {
        val senderBytes = truncateUtf8(sender, 32)
        val messageBytes = truncateUtf8(message, 200)

        // Contiguous payload: [type(1B), data_length(1B = messageBytes.size), phone_len(1B), contact_len(1B), sender..., message...]
        val totalDataLen = (4 + senderBytes.size + messageBytes.size).coerceAtMost(255)
        val fullPayload = ByteArray(totalDataLen)

        fullPayload[0] = typeId.toByte()
        fullPayload[1] = messageBytes.size.coerceAtMost(255).toByte()
        fullPayload[2] = 0x00 // No phone number
        fullPayload[3] = senderBytes.size.coerceAtMost(255).toByte()

        val senderCopy = senderBytes.size.coerceAtMost(totalDataLen - 4)
        System.arraycopy(senderBytes, 0, fullPayload, 4, senderCopy)
        val msgCopy = messageBytes.size.coerceAtMost((totalDataLen - 4 - senderCopy).coerceAtLeast(0))
        if (msgCopy > 0) {
            System.arraycopy(messageBytes, 0, fullPayload, 4 + senderCopy, msgCopy)
        }

        // Split fullPayload into 16-byte chunks
        val chunkSize = 16
        val totalChunks = (fullPayload.size + chunkSize - 1) / chunkSize
        val frames = mutableListOf<ByteArray>()

        for (i in 0 until totalChunks) {
            val frame = ByteArray(20)
            frame[0] = 0x05 // PROTOCOL_CMD_MSG
            frame[1] = 0x03 // KEY_MSG_MSG
            frame[2] = totalChunks.toByte()
            frame[3] = (i + 1).toByte() // 1-based serial index

            val offset = i * chunkSize
            val remaining = fullPayload.size - offset
            val copyLen = remaining.coerceAtMost(chunkSize)
            System.arraycopy(fullPayload, offset, frame, 4, copyLen)

            frames.add(frame)
        }

        return frames
    }

    /**
     * GET 0x02 0x07: Request Extended Function Table (20 B capability bitmap).
     * NOTE: Hardware-confirmed on boAt Xtend (ID206) and A200-PROTOCOL.md — `02 07` is NOT heart rate!
     * Real-time HR snapshot arrives in `02 A0` byte 18 (`buildGetLiveData()`).
     */
    fun buildGetFuncTableEx(): ByteArray {
        return byteArrayOf(0x02, 0x07)
    }

    /**
     * Legacy alias redirected to `02 A0` (`buildGetLiveData()`).
     * Previously returned `02 07`, which is the Extended Function Table and caused fake 36 BPM
     * readings from capability byte `data[3] = 0x24`.
     */
    @Deprecated(
        message = "02 07 is Extended Function Table, not heart rate; use buildGetLiveData() (02 A0).",
        replaceWith = ReplaceWith("buildGetLiveData()")
    )
    fun buildGetHeartRate(): ByteArray {
        return buildGetLiveData()
    }

    /**
     * SET 0x03 0x25: Continuous Heart Rate PPG sensor control (8 bytes)
     * Activates continuous optical PPG tracking on the back of the watch.
     * 0xAA = Enabled (continuous 5 min monitoring 00:00 - 23:59), 0x55 = Disabled
     */
    fun buildSetContinuousHeartRate(enabled: Boolean = true): ByteArray {
        val switchVal = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03, 0x25,
            switchVal,
            0x05, // 5 min sampling interval
            0x00, 0x00, // start 00:00
            0x17, 0x3B  // end 23:59
        )
    }

    /**
     * SET 0x03 0x2D: Weather Display Switch (6 bytes)
     * Activates the weather screen / widget on the boAt Xtend.
     * 0xAA = Enabled, 0x55 = Disabled
     */
    fun buildSetWeatherSwitch(enabled: Boolean = true): ByteArray {
        val switchVal = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(0x03, 0x2D, switchVal, 0x00, 0x00, 0x00)
    }

    /**
     * APP_WEATHER (0x0A 0x01): Push today's weather data to watch (EXACTLY 18 bytes matching VeryFit wire capture)
     * Format:
     * 0A 01 [type] [current_temp_c] [max_temp_c] [min_temp_c] [humidity] [uv] [aqi]
     *       [day1_type] [day1_max] [day1_min]
     *       [day2_type] [day2_max] [day2_min]
     *       [day3_type] [day3_max] [day3_min]
     */
    fun buildWeatherDataPacket(
        currentTempC: Int,
        maxTempC: Int,
        minTempC: Int,
        weatherType: Int = 1, // 1: Sunny, 2: Cloudy, 3: Overcast, 4: Rain, 5: Snow, 6: Storm, 7: Fog
        humidity: Int = 50,
        uvIndex: Int = 1,
        aqi: Int = 0,
        day1Type: Int = weatherType,
        day1Max: Int = maxTempC,
        day1Min: Int = minTempC,
        day2Type: Int = weatherType,
        day2Max: Int = maxTempC,
        day2Min: Int = minTempC,
        day3Type: Int = weatherType,
        day3Max: Int = maxTempC,
        day3Min: Int = minTempC
    ): ByteArray {
        val packet = ByteArray(18)
        packet[0] = 0x0A.toByte() // PROTOCOL_CMD_WEATHER
        packet[1] = 0x01.toByte() // KEY_WEATHER_TODAY
        packet[2] = weatherType.toByte()
        packet[3] = (currentTempC and 0xFF).toByte()
        packet[4] = (maxTempC and 0xFF).toByte()
        packet[5] = (minTempC and 0xFF).toByte()
        packet[6] = humidity.coerceIn(0, 100).toByte()
        packet[7] = uvIndex.coerceIn(0, 15).toByte()
        packet[8] = (aqi and 0xFF).toByte()

        // Day 1 forecast
        packet[9] = day1Type.toByte()
        packet[10] = (day1Max and 0xFF).toByte()
        packet[11] = (day1Min and 0xFF).toByte()

        // Day 2 forecast
        packet[12] = day2Type.toByte()
        packet[13] = (day2Max and 0xFF).toByte()
        packet[14] = (day2Min and 0xFF).toByte()

        // Day 3 forecast
        packet[15] = day3Type.toByte()
        packet[16] = (day3Max and 0xFF).toByte()
        packet[17] = (day3Min and 0xFF).toByte()

        return packet
    }

    /**
     * APP_WEATHER_CITY_NAME (0x0A 0x02): Push city name to watch (EXACTLY 20 bytes matching VeryFit wire capture)
     * Format: 0A 02 <city_len> <city_ascii...> <00 00 ...>
     */
    fun buildWeatherCityPacket(cityName: String): ByteArray {
        val cityBytes = cityName.toByteArray(StandardCharsets.UTF_8).take(17).toByteArray()
        val packet = ByteArray(20)
        packet[0] = 0x0A.toByte() // PROTOCOL_CMD_WEATHER
        packet[1] = 0x02.toByte() // KEY_WEATHER_CITY_NAME
        packet[2] = cityBytes.size.toByte()
        System.arraycopy(cityBytes, 0, packet, 3, cityBytes.size)
        return packet
    }

    /**
     * VOICE 0x11 0x10: Reply to `VBUS_EVT_VOICE_BLE_GET_PHONE_LOGIN_STATE` (event 7630).
     *
     * Verified against official `idoosmart/Flutter_GitBook` (`IDOAlexaDeviceGetLoginState.md`)
     * and live boAt Xtend (ID206) hardware capture where tapping Alexa emits `11 10` and shows
     * "Connection lost" after ~6 s with no reply.
     *
     * @param logState 0 = logged in / ready, 1 = not logged in, 2 = network disconnected, 3 = unknown
     */
    fun buildAlexaLoginStateReply(logState: Int = 0x00): ByteArray {
        return byteArrayOf(0x11, 0x10, (logState and 0xFF).toByte())
    }

    /**
     * VOICE 0x11 0x08: Stop receiving voice stream from watch (`stopReceiveVoiceDataFromBle()`).
     * Referenced in official `idoosmart/Flutter_Demo` (`voice_impl.dart`).
     */
    fun buildVoiceStopReceive(): ByteArray {
        return byteArrayOf(0x11, 0x08)
    }

    /**
     * UNVERIFIED ON ID206 — per `func-tables/function_table.json`:
     * `0x12 0x24` is `alexa_set_set_on_off_type_12_24` (NOT general voice-assistant enable).
     * Real watch-initiated Alexa traffic observed on boAt Xtend uses `0x11` (e.g. `11 10`).
     */
    fun buildSetAlexaVoiceState(enabled: Boolean = true): ByteArray {
        val switchVal = if (enabled) 0x01.toByte() else 0x00.toByte()
        return byteArrayOf(0x12, 0x24, switchVal, 0x00, 0x00)
    }

    /**
     * UNVERIFIED ON ID206 — per `func-tables/function_table.json`:
     * `0x12 0x21` is `alexa_set_easy_operate_12_21` (NOT an operational-ready handshake).
     */
    fun buildSetAlexaReady(): ByteArray {
        return byteArrayOf(0x12, 0x21, 0x01, 0x00)
    }

    /**
     * ACK 0x12 [key]: Acknowledge watch `0x12` event (unverified on ID206).
     */
    fun buildAlexaVoiceAck(key: Int): ByteArray {
        return byteArrayOf(0x12, key.toByte(), 0x00, 0x00)
    }

    /**
     * DO NOT USE FOR TEXT — `0x13` is strictly `support_app_send_voice_to_ble_13`
     * (compressed SBC audio file transfer phone -> watch). Sending text here is ignored
     * or misinterpreted. Use `buildNotificationPackets()` (`0x05 0x03`) to mirror replies.
     */
    @Deprecated("0x13 is SBC audio transfer, not text reply; use buildNotificationPackets(0x18, ...).")
    fun buildVoiceAssistantResponse(replyText: String): List<ByteArray> {
        val textBytes = replyText.toByteArray(StandardCharsets.UTF_8).take(180).toByteArray()
        val chunkSize = 16
        val totalChunks = (textBytes.size + chunkSize - 1) / chunkSize
        val frames = mutableListOf<ByteArray>()

        for (i in 0 until totalChunks) {
            val frame = ByteArray(20)
            frame[0] = 0x13.toByte() // support_app_send_voice_to_ble_13 (unverified for text)
            frame[1] = 0x01.toByte()
            frame[2] = totalChunks.toByte()
            frame[3] = (i + 1).toByte()

            val offset = i * chunkSize
            val remaining = textBytes.size - offset
            val copyLen = remaining.coerceAtMost(chunkSize)
            System.arraycopy(textBytes, offset, frame, 4, copyLen)
            frames.add(frame)
        }

        return frames
    }

    /**
     * DEPRECATED / UNVERIFIED — `0x13` is SBC audio transfer; no generic Alexa UI state opcode exists publicly.
     */
    @Deprecated("0x13 is SBC audio transfer; do not emit unverified Alexa UI state frames.")
    fun buildAlexaState(state: Int): ByteArray {
        return byteArrayOf(0x13, 0x02, state.toByte(), 0x00)
    }

    // -------------------------------------------------------------------------
    // Extended iDO / VeryFit V2 Protocol Command Builders
    // -------------------------------------------------------------------------

    /**
     * SET 0x03 0x02: Configure an alarm slot on the watch (8 bytes).
     * Format: 03 02 [index] [status AA/55] [type=0x01] [hour] [minute] [repeatMask]
     * [repeatMask] is a 7-bit day mask (default 0x7F = every day).
     */
    fun buildSetAlarm(
        index: Int,
        enabled: Boolean,
        hour: Int,
        minute: Int,
        repeatMask: Int = 0x7F
    ): ByteArray {
        val status = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03,
            0x02,
            index.coerceIn(0, 9).toByte(),
            status,
            0x01,
            hour.coerceIn(0, 23).toByte(),
            minute.coerceIn(0, 59).toByte(),
            (repeatMask and 0x7F).toByte()
        )
    }

    /**
     * SET 0x03 0x03: Set daily step goal (6 bytes).
     * Format: 03 03 [steps_b0] [steps_b1] [steps_b2] [steps_b3] (4-byte little-endian uint32).
     */
    fun buildSetStepGoal(targetSteps: Int): ByteArray {
        val steps = targetSteps.coerceAtLeast(0).toLong()
        return byteArrayOf(
            0x03,
            0x03,
            (steps and 0xFFL).toByte(),
            ((steps shr 8) and 0xFFL).toByte(),
            ((steps shr 16) and 0xFFL).toByte(),
            ((steps shr 24) and 0xFFL).toByte()
        )
    }

    /**
     * SET 0x03 0x11: Set measurement and clock units (17 bytes).
     *
     * Verified byte-for-byte against unstripped `protocol_c` (`0x81764..0x818e8`),
     * `IDOSetUint.html`, and live VeryFit capture (`app_fresh_launch.txt`):
     * `03 11 [dist] [weight] [temp] [stride] [language] [is_12hour_format] [stride_run]
     *        [stride_gps_cal] [week_start] [cal_unit] [pool_unit] [cycle_unit] [walk_unit]
     *        [stride_len_unit] [height_unit]`
     *
     * Values:
     * - `dist / weight / temp`: `0x01` = metric (km / kg / °C), `0x02` = imperial (mi / lb / °F)
     * - `byte[6] language`: `0x02` = English
     * - `byte[7] is_12hour_format`: `0x01` = 24-hour clock, `0x02` = 12-hour clock
     */
    fun buildSetUnits(isMetric: Boolean, is24Hour: Boolean): ByteArray {
        val unitByte = if (isMetric) 0x01.toByte() else 0x02.toByte()
        val timeByte = if (is24Hour) 0x01.toByte() else 0x02.toByte()
        return byteArrayOf(
            0x03, 0x11,
            unitByte,   // [2] dist_unit (1=km, 2=mi)
            unitByte,   // [3] weight_unit (1=kg, 2=lb)
            unitByte,   // [4] temp (1=°C, 2=°F)
            0x00,       // [5] walking stride (0 = unchanged)
            0x02,       // [6] language (2 = English)
            timeByte,   // [7] is_12hour_format (1 = 24-hour, 2 = 12-hour)
            0x00,       // [8] stride_run
            0x00,       // [9] stride_gps_cal
            0x00,       // [10] week_start_date (0 = Monday)
            0x01,       // [11] calorie_unit (1 = kcal)
            0x01,       // [12] swim_pool_unit (1 = meters)
            unitByte,   // [13] cycling_unit (1=km, 2=mi)
            unitByte,   // [14] walking_running_unit (1=km, 2=mi)
            0x00,       // [15] stride_length_unit
            0x00        // [16] height_unit
        )
    }

    /**
     * SET 0x03 0x22: Set which wrist the watch is worn on (3 bytes).
     * Verified against A200-PROTOCOL.md (`VBUS 109`): `03 22 00` = left, `03 22 01` = right.
     * (Previously used `03 12`, which is legacy watch dial `VBUS 124`.)
     */
    fun buildSetWristHand(isLeftHand: Boolean): ByteArray {
        return byteArrayOf(0x03, 0x22, if (isLeftHand) 0x00 else 0x01)
    }

    /**
     * SET 0x03 0x20: Configure sedentary / move reminder (9 bytes).
     * Format: 03 20 [status AA/55] [intervalMin] [startH] [startM] [endH] [endM] [repeatMask]
     * [intervalMinutes] is coerced into 15..180.
     */
    fun buildSetSedentaryReminder(
        enabled: Boolean,
        intervalMinutes: Int,
        startHour: Int,
        startMin: Int,
        endHour: Int,
        endMin: Int,
        repeatMask: Int = 0x7F
    ): ByteArray {
        val status = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03,
            0x20,
            status,
            intervalMinutes.coerceIn(15, 180).toByte(),
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte(),
            (repeatMask and 0x7F).toByte()
        )
    }

    /**
     * DISABLED — `0x03 0x22` is Wrist L/R (`VBUS 109`), NOT anti-lost!
     * No anti-lost SET command is documented in A200-PROTOCOL.md.
     */
    @Deprecated("0x03 0x22 is Wrist L/R orientation, not anti-lost.")
    fun buildSetAntiLost(@Suppress("UNUSED_PARAMETER") enabled: Boolean): ByteArray {
        throw UnsupportedOperationException("0x03 0x22 is Wrist L/R orientation on iDO/A200, not anti-lost.")
    }

    /**
     * DISABLED FOR SAFETY — `0x03 0x27` is `FACTORY DEFAULT` (`VBUS 115`) on iDO/A200!
     * Never emit `0x03 0x27` for screen timeout.
     */
    @Deprecated("SAFETY: 0x03 0x27 is FACTORY DEFAULT (VBUS 115) on iDO/A200.")
    fun buildSetScreenTimeout(@Suppress("UNUSED_PARAMETER") seconds: Int): ByteArray {
        throw UnsupportedOperationException("SAFETY: 0x03 0x27 is FACTORY DEFAULT (VBUS 115) on iDO/A200.")
    }

    /**
     * SET 0x03 0x29: Configure Do Not Disturb schedule (7 bytes).
     * Format: 03 29 [status AA/55] [startHour] [startMin] [endHour] [endMin]
     */
    fun buildSetDoNotDisturb(
        enabled: Boolean,
        startHour: Int,
        startMin: Int,
        endHour: Int,
        endMin: Int
    ): ByteArray {
        val status = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03,
            0x29,
            status,
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte()
        )
    }

    /**
     * SET 0x03 0x32: Set display brightness / auto-brightness schedule (12 bytes).
     * Verified A200 wire capture:
     * - OFF: `03 32 [level] 01 00 01 13 00 06 00 00 05`
     * - ON:  `03 32 [level] 01 00 03 13 00 06 00 00 05` (19:00–06:00)
     * (Previously sent `0x03 0x2B`, which is Screen Orientation `VBUS 118`!)
     */
    fun buildSetDisplayBrightness(
        levelPercent: Int,
        autoNightEnabled: Boolean = false,
        startHour: Int = 19,
        startMin: Int = 0,
        endHour: Int = 6,
        endMin: Int = 0
    ): ByteArray {
        return byteArrayOf(
            0x03,
            0x32,
            levelPercent.coerceIn(10, 100).toByte(),
            0x01,
            0x00,
            if (autoNightEnabled) 0x03 else 0x01,
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte(),
            0x00,
            0x05
        )
    }

    /**
     * SET 0x03 0x30: `protocol_set_notice` (22 bytes total: `03 30` + 5B struct + 15B zero pad).
     * Confirmed live on boAt Xtend (`[0AF7] 03 30 55 01 00` ACK echoing `notify_switch`).
     */
    fun buildSetNoticeAlert(
        notifySwitch: Int = 0x88,
        notifyItem1: Int = 0x00,
        notifyItem2: Int = 0x00,
        callSwitch: Boolean = true,
        callDelaySec: Int = 0
    ): ByteArray {
        val packet = ByteArray(22)
        packet[0] = 0x03
        packet[1] = 0x30
        packet[2] = (notifySwitch and 0xFF).toByte()
        packet[3] = (notifyItem1 and 0xFF).toByte()
        packet[4] = (notifyItem2 and 0xFF).toByte()
        packet[5] = if (callSwitch) 0xAA.toByte() else 0x55.toByte()
        packet[6] = callDelaySec.coerceIn(0, 255).toByte()
        return packet
    }

    /**
     * DISABLED — `0x03 0x30` is `protocol_set_notice` (`VBUS 111`), NOT heart-rate warning!
     * Sending `03 30 55 ...` disables watch notifications (confirmed live on boAt Xtend).
     */
    @Deprecated("0x03 0x30 is protocol_set_notice, not HR warning; use buildSetNoticeAlert().")
    fun buildSetHeartRateWarning(
        @Suppress("UNUSED_PARAMETER") enabled: Boolean,
        @Suppress("UNUSED_PARAMETER") maxBpm: Int,
        @Suppress("UNUSED_PARAMETER") minBpm: Int
    ): ByteArray {
        throw UnsupportedOperationException("0x03 0x30 is protocol_set_notice on iDO/A200, not HR warning.")
    }

    /**
     * SET 0x03 0x60: Configure drink water reminder schedule (16 bytes).
     * Verified A200 wire capture:
     * - ON:  `03 60 01 09 00 12 00 3F 1E 00 01 00 00 00 00 00`
     * - OFF: `03 60 00 09 00 12 00 3E 1E 00 01 00 00 00 00 00`
     * (Previously sent `0x03 0x35`, which is Connection Parameters `VBUS 157`!)
     */
    fun buildSetDrinkWaterReminder(
        enabled: Boolean,
        intervalMinutes: Int,
        startHour: Int,
        startMin: Int,
        endHour: Int,
        endMin: Int,
        repeatMask: Int = 0x7F
    ): ByteArray {
        val clampedInterval = intervalMinutes.coerceIn(15, 240)
        return byteArrayOf(
            0x03,
            0x60,
            if (enabled) 0x01 else 0x00,
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte(),
            (repeatMask and 0x7F).toByte(),
            (clampedInterval and 0xFF).toByte(),
            ((clampedInterval shr 8) and 0xFF).toByte(),
            0x01,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00
        )
    }

    /**
     * SET 0x03 0x44: Toggle continuous SpO2 monitoring (10 bytes, A200 layout).
     * Format: `03 44 [onOff AA/55] [startH] [startM] [endH] [endM] [lowOnOff] [lowValue] [notifyFlag]`
     * (Previously sent `0x03 0x36`.)
     */
    fun buildSetContinuousSpo2(
        enabled: Boolean,
        startHour: Int = 0,
        startMin: Int = 0,
        endHour: Int = 23,
        endMin: Int = 59
    ): ByteArray {
        val status = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03,
            0x44,
            status,
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte(),
            0x55, // low SpO2 alert off by default
            0x58, // 88% threshold
            0x00
        )
    }

    /**
     * SET 0x03 0x45: Toggle automatic stress monitoring (16 bytes, verified A200 wire capture).
     * Format: `03 45 [onOff] [sH sM eH eM] [remindOnOff] [repeat] [remindMin:u16LE] [highThr:u16LE] [notify:u16LE] [measureMin]`
     * (Previously sent `0x03 0x37`.)
     */
    fun buildSetStressMonitoring(
        enabled: Boolean,
        startHour: Int = 9,
        startMin: Int = 0,
        endHour: Int = 18,
        endMin: Int = 0,
        measureIntervalMin: Int = 30
    ): ByteArray {
        val status = if (enabled) 0xAA.toByte() else 0x55.toByte()
        return byteArrayOf(
            0x03,
            0x45,
            status,
            startHour.coerceIn(0, 23).toByte(),
            startMin.coerceIn(0, 59).toByte(),
            endHour.coerceIn(0, 23).toByte(),
            endMin.coerceIn(0, 59).toByte(),
            0x55, // remind off
            0x3F, // Mon-Sat
            0x3C, 0x00, // 60 min remind spacing
            0x50, 0x00, // threshold 80
            0x01, 0x00, // notify flag
            measureIntervalMin.coerceIn(10, 60).toByte()
        )
    }

    /**
     * GET 0x02 0x09: Request latest sleep summary data (2 bytes).
     */
    fun buildGetSleepSummary(): ByteArray {
        return byteArrayOf(0x02, 0x09)
    }

    /**
     * GET 0x02 0x0A: Request live SpO2 measurement (2 bytes).
     */
    fun buildGetLiveSpo2(): ByteArray {
        return byteArrayOf(0x02, 0x0A)
    }

    /**
     * GET 0x02 0x0B: Request current stress reading (2 bytes).
     */
    fun buildGetStress(): ByteArray {
        return byteArrayOf(0x02, 0x0B)
    }

    /**
     * SET 0x03 0x26: Stop active Find My Phone alert (4 bytes).
     * Format: 03 26 00 00
     */
    fun buildFindPhoneStop(): ByteArray {
        return byteArrayOf(0x03, 0x26, 0x00, 0x00)
    }

    /**
     * CMD 0x06 0x02: Enter or exit remote camera shutter mode on the watch (3 bytes).
     * Verified against A200-PROTOCOL.md (`APP 06 02` Camera shutter; `06 01` is Music play/pause!).
     */
    fun buildSetCameraMode(enabled: Boolean): ByteArray {
        return byteArrayOf(0x06, 0x02, if (enabled) 0x01 else 0x00)
    }

    /**
     * CMD 0x06 0x01: Phone music play/pause control (per A200-PROTOCOL.md: `00` play / `01` pause).
     */
    fun buildMusicPlayPause(isPlaying: Boolean): ByteArray {
        return byteArrayOf(0x06, 0x01, if (isPlaying) 0x00 else 0x01)
    }

    /**
     * CMD 0x06 0x01: Legacy music playback state + optional title (title suffix unverified on A200).
     */
    fun buildMusicPlaybackState(isPlaying: Boolean, title: String): ByteArray {
        val titleBytes = title.toByteArray(StandardCharsets.UTF_8).take(16).toByteArray()
        val packet = ByteArray(4 + titleBytes.size)
        packet[0] = 0x06
        packet[1] = 0x01
        packet[2] = if (isPlaying) 0x00 else 0x01
        packet[3] = titleBytes.size.toByte()
        System.arraycopy(titleBytes, 0, packet, 4, titleBytes.size)
        return packet
    }

    /**
     * CMD 0xF0 0x02: Trigger factory reset on the watch MCU (2 bytes).
     */
    fun buildFactoryReset(): ByteArray {
        return byteArrayOf(0xF0.toByte(), 0x02)
    }
}

