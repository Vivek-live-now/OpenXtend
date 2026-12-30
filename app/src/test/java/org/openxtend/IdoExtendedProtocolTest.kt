package org.openxtend

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.openxtend.ble.IdoPacketEncoder
import org.openxtend.data.WatchSettingsRepository
import java.nio.charset.StandardCharsets

class IdoExtendedProtocolTest {

    @Before
    fun resetNotificationHistory() {
        WatchSettingsRepository.clearNotificationHistory()
    }

    @Test
    fun testBuildSetAlarm() {
        val enabled = IdoPacketEncoder.buildSetAlarm(
            index = 2,
            enabled = true,
            hour = 7,
            minute = 30,
            repeatMask = 0x1F
        )
        assertEquals(8, enabled.size)
        assertArrayEquals(
            byteArrayOf(0x03, 0x02, 0x02, 0xAA.toByte(), 0x01, 0x07, 0x1E, 0x1F),
            enabled
        )

        val disabled = IdoPacketEncoder.buildSetAlarm(
            index = 15, // clamped to 9
            enabled = false,
            hour = 25, // clamped to 23
            minute = -4, // clamped to 0
            repeatMask = 0xFF // masked to 0x7F
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x02, 0x09, 0x55, 0x01, 0x17, 0x00, 0x7F),
            disabled
        )
    }

    @Test
    fun testBuildSetStepGoalLittleEndian() {
        // 10000 = 0x00002710 -> LE bytes: 10 27 00 00
        val packet = IdoPacketEncoder.buildSetStepGoal(10000)
        assertEquals(6, packet.size)
        assertArrayEquals(byteArrayOf(0x03, 0x03, 0x10, 0x27, 0x00, 0x00), packet)

        // 100000 = 0x000186A0 -> LE bytes: A0 86 01 00
        val large = IdoPacketEncoder.buildSetStepGoal(100000)
        assertArrayEquals(
            byteArrayOf(0x03, 0x03, 0xA0.toByte(), 0x86.toByte(), 0x01, 0x00),
            large
        )

        // Negative clamps to 0
        val clamped = IdoPacketEncoder.buildSetStepGoal(-500)
        assertArrayEquals(byteArrayOf(0x03, 0x03, 0x00, 0x00, 0x00, 0x00), clamped)
    }

    @Test
    fun testBuildSetUnits() {
        val metric24 = IdoPacketEncoder.buildSetUnits(isMetric = true, is24Hour = true)
        assertEquals(17, metric24.size)
        assertArrayEquals(
            byteArrayOf(
                0x03, 0x11, 0x01, 0x01, 0x01, 0x00, 0x02, 0x01,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            ),
            metric24
        )

        val imperial12 = IdoPacketEncoder.buildSetUnits(isMetric = false, is24Hour = false)
        assertEquals(17, imperial12.size)
        assertArrayEquals(
            byteArrayOf(
                0x03, 0x11, 0x02, 0x02, 0x02, 0x00, 0x02, 0x02,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            ),
            imperial12
        )

        val metric12 = IdoPacketEncoder.buildSetUnits(isMetric = true, is24Hour = false)
        assertEquals(17, metric12.size)
        assertEquals(0x02.toByte(), metric12[7])
    }

    @Test
    fun testBuildSetWristHand() {
        assertArrayEquals(
            byteArrayOf(0x03, 0x22, 0x00),
            IdoPacketEncoder.buildSetWristHand(isLeftHand = true)
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x22, 0x01),
            IdoPacketEncoder.buildSetWristHand(isLeftHand = false)
        )
    }

    @Test
    fun testBuildSetSedentaryReminder() {
        val packet = IdoPacketEncoder.buildSetSedentaryReminder(
            enabled = true,
            intervalMinutes = 60,
            startHour = 9,
            startMin = 0,
            endHour = 18,
            endMin = 30
        )
        assertEquals(9, packet.size)
        assertArrayEquals(
            byteArrayOf(0x03, 0x20, 0xAA.toByte(), 60, 9, 0, 18, 30, 0x7F),
            packet
        )

        val clamped = IdoPacketEncoder.buildSetSedentaryReminder(
            enabled = false,
            intervalMinutes = 5, // clamped to 15
            startHour = -1, // clamped to 0
            startMin = 90, // clamped to 59
            endHour = 30, // clamped to 23
            endMin = 70, // clamped to 59
            repeatMask = 0x1F
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x20, 0x55, 15, 0, 59, 23, 59, 0x1F),
            clamped
        )
    }

    @Test(expected = UnsupportedOperationException::class)
    fun testBuildSetAntiLostIsDisabled() {
        @Suppress("DEPRECATION")
        IdoPacketEncoder.buildSetAntiLost(true)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun testBuildSetScreenTimeoutIsDisabledForSafety() {
        @Suppress("DEPRECATION")
        IdoPacketEncoder.buildSetScreenTimeout(15)
    }

    @Test
    fun testBuildSetDoNotDisturb() {
        val packet = IdoPacketEncoder.buildSetDoNotDisturb(
            enabled = true,
            startHour = 22,
            startMin = 15,
            endHour = 7,
            endMin = 45
        )
        assertEquals(7, packet.size)
        assertArrayEquals(
            byteArrayOf(0x03, 0x29, 0xAA.toByte(), 22, 15, 7, 45),
            packet
        )

        val disabled = IdoPacketEncoder.buildSetDoNotDisturb(false, 0, 0, 23, 59)
        assertArrayEquals(byteArrayOf(0x03, 0x29, 0x55, 0, 0, 23, 59), disabled)
    }

    @Test
    fun testBuildSetDisplayBrightnessClamping() {
        assertArrayEquals(
            byteArrayOf(0x03, 0x32, 10, 0x01, 0x00, 0x01, 19, 0, 6, 0, 0x00, 0x05),
            IdoPacketEncoder.buildSetDisplayBrightness(0)
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x32, 40, 0x01, 0x00, 0x03, 19, 0, 6, 0, 0x00, 0x05),
            IdoPacketEncoder.buildSetDisplayBrightness(40, autoNightEnabled = true)
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x32, 100, 0x01, 0x00, 0x01, 19, 0, 6, 0, 0x00, 0x05),
            IdoPacketEncoder.buildSetDisplayBrightness(150)
        )
    }

    @Test(expected = UnsupportedOperationException::class)
    fun testBuildSetHeartRateWarningIsDisabled() {
        @Suppress("DEPRECATION")
        IdoPacketEncoder.buildSetHeartRateWarning(true, 180, 45)
    }

    @Test
    fun testBuildSetNoticeAlert() {
        val packet = IdoPacketEncoder.buildSetNoticeAlert(
            notifySwitch = 0x88,
            notifyItem1 = 0x01,
            notifyItem2 = 0x02,
            callSwitch = true,
            callDelaySec = 5
        )
        assertEquals(22, packet.size)
        assertEquals(0x03.toByte(), packet[0])
        assertEquals(0x30.toByte(), packet[1])
        assertEquals(0x88.toByte(), packet[2])
        assertEquals(0x01.toByte(), packet[3])
        assertEquals(0x02.toByte(), packet[4])
        assertEquals(0xAA.toByte(), packet[5])
        assertEquals(5.toByte(), packet[6])
        assertEquals(0.toByte(), packet[21])
    }

    @Test
    fun testBuildSetDrinkWaterReminder() {
        val packet = IdoPacketEncoder.buildSetDrinkWaterReminder(
            enabled = true,
            intervalMinutes = 30,
            startHour = 9,
            startMin = 0,
            endHour = 18,
            endMin = 0,
            repeatMask = 0x3F
        )
        assertEquals(16, packet.size)
        assertArrayEquals(
            byteArrayOf(0x03, 0x60, 0x01, 9, 0, 18, 0, 0x3F, 0x1E, 0x00, 0x01, 0, 0, 0, 0, 0),
            packet
        )

        val clamped = IdoPacketEncoder.buildSetDrinkWaterReminder(false, 300, 24, 60, -2, -5)
        assertEquals(16, clamped.size)
        assertArrayEquals(
            byteArrayOf(0x03, 0x60, 0x00, 23, 59, 0, 0, 0x7F, 0xF0.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0),
            clamped
        )
    }

    @Test
    fun testBuildHealthMonitoringToggles() {
        val spo2On = IdoPacketEncoder.buildSetContinuousSpo2(true)
        assertEquals(10, spo2On.size)
        assertEquals(0x03.toByte(), spo2On[0])
        assertEquals(0x44.toByte(), spo2On[1])
        assertEquals(0xAA.toByte(), spo2On[2])

        val spo2Off = IdoPacketEncoder.buildSetContinuousSpo2(false)
        assertEquals(10, spo2Off.size)
        assertEquals(0x55.toByte(), spo2Off[2])

        val stressOn = IdoPacketEncoder.buildSetStressMonitoring(true)
        assertArrayEquals(
            byteArrayOf(0x03, 0x45, 0xAA.toByte(), 9, 0, 18, 0, 0x55, 0x3F, 0x3C, 0x00, 0x50, 0x00, 0x01, 0x00, 0x1E),
            stressOn
        )
        val stressOff = IdoPacketEncoder.buildSetStressMonitoring(false)
        assertArrayEquals(
            byteArrayOf(0x03, 0x45, 0x55, 9, 0, 18, 0, 0x55, 0x3F, 0x3C, 0x00, 0x50, 0x00, 0x01, 0x00, 0x1E),
            stressOff
        )
    }

    @Test
    fun testBuildHealthGettersAndMiscCommands() {
        assertArrayEquals(byteArrayOf(0x02, 0x09), IdoPacketEncoder.buildGetSleepSummary())
        assertArrayEquals(byteArrayOf(0x02, 0x0A), IdoPacketEncoder.buildGetLiveSpo2())
        assertArrayEquals(byteArrayOf(0x02, 0x0B), IdoPacketEncoder.buildGetStress())
        assertArrayEquals(byteArrayOf(0x03, 0x26, 0x00, 0x00), IdoPacketEncoder.buildFindPhoneStop())
        assertArrayEquals(byteArrayOf(0x06, 0x02, 0x01), IdoPacketEncoder.buildSetCameraMode(true))
        assertArrayEquals(byteArrayOf(0x06, 0x02, 0x00), IdoPacketEncoder.buildSetCameraMode(false))
        assertArrayEquals(byteArrayOf(0x06, 0x01, 0x00), IdoPacketEncoder.buildMusicPlayPause(true))
        assertArrayEquals(byteArrayOf(0x06, 0x01, 0x01), IdoPacketEncoder.buildMusicPlayPause(false))
        assertArrayEquals(byteArrayOf(0xF0.toByte(), 0x02), IdoPacketEncoder.buildFactoryReset())
    }

    @Test
    fun testBuildMusicPlaybackStateAndTruncation() {
        val shortTitle = IdoPacketEncoder.buildMusicPlaybackState(isPlaying = true, title = "Song")
        assertEquals(8, shortTitle.size)
        assertEquals(0x06.toByte(), shortTitle[0])
        assertEquals(0x01.toByte(), shortTitle[1])
        assertEquals(0x00.toByte(), shortTitle[2])
        assertEquals(4.toByte(), shortTitle[3])
        assertEquals("Song", String(shortTitle, 4, 4, StandardCharsets.UTF_8))

        val longTitle = "Very Long Track Title Exceeding Limit"
        val paused = IdoPacketEncoder.buildMusicPlaybackState(isPlaying = false, title = longTitle)
        assertEquals(20, paused.size)
        assertEquals(0x01.toByte(), paused[2])
        assertEquals(16.toByte(), paused[3])
        assertEquals(
            longTitle.substring(0, 16),
            String(paused, 4, 16, StandardCharsets.UTF_8)
        )
    }

    @Test
    fun testDndOvernightWindow() {
        // 22:00 -> 07:00
        assertTrue(WatchSettingsRepository.isWithinDndWindow(22, 0, 22, 0, 7, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(23, 59, 22, 0, 7, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(0, 0, 22, 0, 7, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(6, 59, 22, 0, 7, 0))
        assertFalse(WatchSettingsRepository.isWithinDndWindow(7, 0, 22, 0, 7, 0))
        assertFalse(WatchSettingsRepository.isWithinDndWindow(12, 30, 22, 0, 7, 0))
        assertFalse(WatchSettingsRepository.isWithinDndWindow(21, 59, 22, 0, 7, 0))
    }

    @Test
    fun testDndSameDayAndEmptyWindow() {
        // 09:00 -> 17:00
        assertFalse(WatchSettingsRepository.isWithinDndWindow(8, 59, 9, 0, 17, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(9, 0, 9, 0, 17, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(13, 15, 9, 0, 17, 0))
        assertTrue(WatchSettingsRepository.isWithinDndWindow(16, 59, 9, 0, 17, 0))
        assertFalse(WatchSettingsRepository.isWithinDndWindow(17, 0, 9, 0, 17, 0))

        // Zero-length window returns false
        assertFalse(WatchSettingsRepository.isWithinDndWindow(22, 0, 22, 0, 22, 0))
    }

    @Test
    fun testNotificationHistoryRingBuffer() {
        for (i in 1..30) {
            WatchSettingsRepository.recordNotification(
                appName = "WhatsApp",
                title = "Sender $i",
                text = "Message $i",
                timestampMs = i.toLong()
            )
        }
        val history = WatchSettingsRepository.notificationHistory.value
        assertEquals(WatchSettingsRepository.MAX_NOTIFICATION_HISTORY, history.size)
        assertEquals("Sender 30", history.first().title)
        assertEquals("Sender 6", history.last().title)

        WatchSettingsRepository.clearNotificationHistory()
        assertTrue(WatchSettingsRepository.notificationHistory.value.isEmpty())
    }
}
