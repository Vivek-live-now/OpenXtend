package org.openxtend.ble

import org.openxtend.model.WatchInfo

object IdoPacketDecoder {

    sealed class DecodeResult {
        data class DeviceInfoUpdate(val deviceId: Int, val firmwareVer: Int, val batteryPercent: Int, val isCharging: Boolean, val isLowPower: Boolean) : DecodeResult()
        data class BatteryUpdate(val voltageMv: Int, val batteryPercent: Int, val isCharging: Boolean, val isLowPower: Boolean) : DecodeResult()
        data class LiveDataUpdate(
            val steps: Int,
            val heartRate: Int,
            val calories: Int = 0,
            val distanceMeters: Int = 0
        ) : DecodeResult()
        data class Spo2Update(val percent: Int) : DecodeResult()
        data class StressUpdate(val level: Int) : DecodeResult()
        data class SleepUpdate(val totalMinutes: Int) : DecodeResult()
        data class MusicControlEvent(val action: Int) : DecodeResult()
        data class CallControlEvent(val answer: Boolean) : DecodeResult()
        object CameraShutterTriggered : DecodeResult()
        data class BindResult(val success: Boolean) : DecodeResult()
        data class TimeSyncAck(val success: Boolean) : DecodeResult()
        data class AlexaConfigAck(val key: Int, val payload: ByteArray = ByteArray(0)) : DecodeResult()
        data class VoiceProtocolEvent(val key: Int, val payload: ByteArray) : DecodeResult()
        data class VoiceAssistantTriggered(val key: Int, val payload: ByteArray) : DecodeResult()
        data class DataUpdateNotify(val payload: ByteArray) : DecodeResult()
        object FindPhoneTriggered : DecodeResult()
        object FindPhoneStopped : DecodeResult()
        object FindPhoneToggled : DecodeResult()
        object Unknown : DecodeResult()
    }

    fun decodePacket(data: ByteArray, current: WatchInfo): DecodeResult {
        if (data.size < 2) return DecodeResult.Unknown

        val cmd = data[0].toInt() and 0xFF
        val key = data[1].toInt() and 0xFF

        when (cmd) {
            0x02 -> { // GET reply
                when (key) {
                    0x01 -> { // Device Info reply
                        if (data.size >= 8) {
                            val deviceId = (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
                            val fwVer = data[4].toInt() and 0xFF
                            val battStatus = data[6].toInt() and 0xFF
                            val levelPct = data[7].toInt() and 0xFF

                            val isCharging = (battStatus == 1)
                            val isLowPower = (battStatus == 3)

                            return DecodeResult.DeviceInfoUpdate(
                                deviceId = deviceId,
                                firmwareVer = fwVer,
                                batteryPercent = levelPct,
                                isCharging = isCharging,
                                isLowPower = isLowPower
                            )
                        }
                    }
                    0x05 -> { // Battery Info reply
                        if (data.size >= 7) {
                            val voltageMv = (data[3].toInt() and 0xFF) or ((data[4].toInt() and 0xFF) shl 8)
                            val status = data[5].toInt() and 0xFF
                            val levelPct = data[6].toInt() and 0xFF

                            val isCharging = (status == 1)
                            val isLowPower = (status == 3)

                            return DecodeResult.BatteryUpdate(
                                voltageMv = voltageMv,
                                batteryPercent = levelPct,
                                isCharging = isCharging,
                                isLowPower = isLowPower
                            )
                        }
                    }
                    0x07 -> { // Extended Function Table (20 B) — NOT live heart rate!
                        // Hardware-confirmed on boAt Xtend (ID206) & A200-PROTOCOL.md:
                        // byte 3 (0x24 = 36) previously caused fake 36 BPM readings.
                        return DecodeResult.Unknown
                    }
                    0x69 -> { // Continuous HR live report
                        val hr = when {
                            data.size >= 3 && (data[2].toInt() and 0xFF) in 30..220 -> data[2].toInt() and 0xFF
                            data.size >= 4 && (data[3].toInt() and 0xFF) in 30..220 -> data[3].toInt() and 0xFF
                            else -> 0
                        }
                        if (hr in 30..220) {
                            return DecodeResult.LiveDataUpdate(
                                steps = current.liveSteps,
                                heartRate = hr,
                                calories = current.liveCalories,
                                distanceMeters = current.liveDistanceMeters
                            )
                        }
                    }
                    0x08 -> { // Activity reply
                        // Format: 02 08 [steps 4B LE] [calories 4B LE] [distance 4B LE]
                        if (data.size >= 6) {
                            val steps = readInt32LE(data, 2)
                            val calories = if (data.size >= 10) readInt32LE(data, 6) else current.liveCalories
                            val distance = if (data.size >= 14) readInt32LE(data, 10) else current.liveDistanceMeters
                            return DecodeResult.LiveDataUpdate(
                                steps = steps,
                                heartRate = current.liveHeartRate,
                                calories = calories,
                                distanceMeters = distance
                            )
                        }
                    }
                    0x09 -> { // Sleep summary reply: 02 09 [totalMin 2B LE]
                        if (data.size >= 4) {
                            val mins = (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
                            return DecodeResult.SleepUpdate(mins.coerceIn(0, 1440))
                        }
                    }
                    0x0A -> { // SpO2 reply: 02 0A [spo2%]
                        if (data.size >= 3) {
                            val spo2 = data[2].toInt() and 0xFF
                            if (spo2 in 50..100) {
                                return DecodeResult.Spo2Update(spo2)
                            }
                        }
                    }
                    0x0B -> { // Stress reply: 02 0B [stress 1..100]
                        if (data.size >= 3) {
                            val stress = data[2].toInt() and 0xFF
                            if (stress in 1..100) {
                                return DecodeResult.StressUpdate(stress)
                            }
                        }
                    }
                    0xA0 -> { // Live Data reply: 02 A0 [steps 4B] [calories 4B] [dist 4B] [reserved 4B] [hr 1B at index 18]
                        if (data.size >= 6) {
                            val steps = readInt32LE(data, 2)
                            val calories = if (data.size >= 10) readInt32LE(data, 6) else current.liveCalories
                            val distance = if (data.size >= 14) readInt32LE(data, 10) else current.liveDistanceMeters

                            // Confirmed in IDO wire capture: HR byte is at offset 18
                            val hrFrom18 = if (data.size >= 19) data[18].toInt() and 0xFF else 0
                            val hrFrom14 = if (data.size in 15..18) data[14].toInt() and 0xFF else 0
                            val finalHr = when {
                                hrFrom18 in 30..220 -> hrFrom18
                                hrFrom14 in 30..220 -> hrFrom14
                                else -> current.liveHeartRate
                            }

                            return DecodeResult.LiveDataUpdate(
                                steps = steps,
                                heartRate = finalHr,
                                calories = calories,
                                distanceMeters = distance
                            )
                        }
                    }
                }
            }
            0x03 -> { // SET reply or watch events
                if (key == 0x01) {
                    return DecodeResult.TimeSyncAck(true)
                }
                // 0x01 triggers Find Phone; 0x00 stops active Find Phone alert
                if (key == 0x26 && data.size >= 3) {
                    return when (data[2].toInt() and 0xFF) {
                        0x01 -> DecodeResult.FindPhoneTriggered
                        0x00 -> DecodeResult.FindPhoneStopped
                        else -> DecodeResult.Unknown
                    }
                }
            }
            0x04 -> { // BIND reply: err_code == 0 indicates success
                if (key == 0x01) {
                    val success = data.size >= 3 && (data[2].toInt() and 0xFF) == 0
                    return DecodeResult.BindResult(success)
                }
            }
            0x06 -> { // Control events (verified A200-PROTOCOL.md: 06 01 = music, 06 02 = camera)
                when (key) {
                    0x01 -> {
                        val action = if (data.size >= 3) data[2].toInt() and 0xFF else 0
                        return DecodeResult.MusicControlEvent(action)
                    }
                    0x02 -> return DecodeResult.CameraShutterTriggered
                }
            }
            0x07 -> { // Watch initiated BLE event (verified from orangebrush/angelfit protocol_val.h)
                when (key) {
                    0x40 -> return DecodeResult.DataUpdateNotify(data)
                    0x01 -> {
                        val cmd1 = when {
                            data.size >= 4 -> (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
                            data.size >= 3 -> data[2].toInt() and 0xFF
                            else -> 0
                        }
                        return when (cmd1) {
                            1, 2, 3, 4, 5, 8, 9 -> DecodeResult.MusicControlEvent(cmd1)
                            6, 7 -> DecodeResult.CameraShutterTriggered
                            12 -> DecodeResult.CallControlEvent(answer = true)
                            13 -> DecodeResult.CallControlEvent(answer = false)
                            else -> DecodeResult.Unknown
                        }
                    }
                    0x02 -> {
                        if (data.size >= 3) {
                            return when (data[2].toInt() and 0xFF) {
                                // Hardware-confirmed on boAt Xtend (ID206, fw 15):
                                // 0x00 = start ringing (ON), 0x01 = stop ringing (OFF),
                                // matching 06 04 00/01 (Find Watch) and 06 01 00/01 (Play/Pause).
                                0x00 -> DecodeResult.FindPhoneTriggered
                                0x01 -> DecodeResult.FindPhoneStopped
                                else -> DecodeResult.Unknown
                            }
                        }
                        return DecodeResult.FindPhoneToggled
                    }
                }
            }
            0x11 -> { // Real iDO voice/Alexa protocol family (11 10 live on boAt Xtend, 11 30 = VBUS 7625, 11 02 = alexa_time)
                return DecodeResult.VoiceProtocolEvent(key, data)
            }
            0x12 -> { // Alexa control/config sub-commands (func-table: 12 01 jump sport, 12 21 easy operate, 12 24 on/off type)
                when (key) {
                    0x01, 0x02, 0x03 -> return DecodeResult.VoiceAssistantTriggered(key, data)
                    else -> return DecodeResult.AlexaConfigAck(key, data)
                }
            }
            0x13 -> { // SBC voice audio / UI protocol ACKs from watch (support_app_send_voice_to_ble_13)
                return DecodeResult.AlexaConfigAck(key, data)
            }
        }

        return DecodeResult.Unknown
    }

    private fun readInt32LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
    }
}
