package org.openxtend.ble

import java.util.Locale
import java.util.UUID

object IdoGattAttributes {
    // Realtek / IDO Proprietary Primary GATT Service
    val SERVICE_UUID: UUID = UUID.fromString("00000af0-0000-1000-8000-00805f9b34fb")

    // Normal Command Pipe (Phone -> Watch: GET, SET, BIND, MSG, APP, short V3, D1 dial transfer)
    val CHAR_WRITE_NORMAL: UUID = UUID.fromString("00000af6-0000-1000-8000-00805f9b34fb")

    // Normal Notification Pipe (Watch -> Phone: Telemetry, ACKs, Events, D1 ACKs)
    val CHAR_NOTIFY_NORMAL: UUID = UUID.fromString("00000af7-0000-1000-8000-00805f9b34fb")

    // Bulk Data Pipe (Phone -> Watch: large V3 frames >50 B, OTA)
    val CHAR_WRITE_BULK: UUID = UUID.fromString("00000af1-0000-1000-8000-00805f9b34fb")

    // Bulk Notification Pipe (Watch -> Phone: Bulk sync replies)
    val CHAR_NOTIFY_BULK: UUID = UUID.fromString("00000af2-0000-1000-8000-00805f9b34fb")

    // Amazon Alexa Mobile Accessory (AMA) BLE Service & Tx characteristic
    val ALEXA_AMA_SERVICE_UUID: UUID = UUID.fromString("0000fe03-0000-1000-8000-00805f9b34fb")
    val ALEXA_AMA_WRITE_UUID: UUID = UUID.fromString("f04eb177-3005-43a7-ac61-a390ddf83076")

    // Standard Client Characteristic Configuration Descriptor (CCCD)
    val CLIENT_CHARACTERISTIC_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun shortUuid(uuid: UUID): String {
        val s = uuid.toString().uppercase(Locale.US)
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805F9B34FB")) {
            "0x" + s.substring(4, 8)
        } else {
            s
        }
    }

    fun describeUuid(uuid: UUID): String {
        return when (uuid) {
            SERVICE_UUID -> "IDO Service (0x0AF0)"
            CHAR_WRITE_NORMAL -> "IDO Write Normal (0x0AF6)"
            CHAR_NOTIFY_NORMAL -> "IDO Notify Normal (0x0AF7)"
            CHAR_WRITE_BULK -> "IDO Write Bulk (0x0AF1)"
            CHAR_NOTIFY_BULK -> "IDO Notify Bulk (0x0AF2)"
            ALEXA_AMA_SERVICE_UUID -> "Amazon Alexa AMA Service (0xFE03)"
            ALEXA_AMA_WRITE_UUID -> "Amazon Alexa AMA Write"
            else -> shortUuid(uuid)
        }
    }
}
