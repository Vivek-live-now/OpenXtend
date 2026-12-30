package org.openxtend

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.ble.IdoBulkTransferManager
import org.openxtend.watchface.WatchFaceGenerator
import org.openxtend.watchface.WatchFacePreset
import org.openxtend.watchface.presetConfig
import org.openxtend.watchface.presetConfigs
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WatchFaceGeneratorTest {

    @Test
    fun testPresetConfigsContainEightDistinctOledDesigns() {
        val presets = presetConfigs()
        assertEquals(8, presets.size)
        assertEquals(
            WatchFacePreset.entries.toSet(),
            presets.map { it.preset }.toSet()
        )
        val hexRegex = Regex("^#[0-9A-Fa-f]{6}$")
        presets.forEach { cfg ->
            assertTrue("Preset name should not be blank", cfg.name.isNotBlank())
            assertEquals(240, cfg.sizePx)
            assertTrue("Invalid primary hex: ${cfg.primaryColorHex}", hexRegex.matches(cfg.primaryColorHex))
            assertTrue("Invalid secondary hex: ${cfg.secondaryColorHex}", hexRegex.matches(cfg.secondaryColorHex))
            assertTrue("Invalid bgTop hex: ${cfg.bgTopHex}", hexRegex.matches(cfg.bgTopHex))
            assertTrue("Invalid bgBottom hex: ${cfg.bgBottomHex}", hexRegex.matches(cfg.bgBottomHex))
        }
    }

    @Test
    fun testComputeCrc32MatchesStandardVector() {
        val crc = WatchFaceGenerator.computeCrc32("123456789".toByteArray(Charsets.US_ASCII))
        assertEquals(0xCBF43926L, crc)
    }

    @Test
    fun testBuildIwfPackageHeaderMetadataAndCrc32() {
        val config = presetConfig(WatchFacePreset.CYBER_OLED).copy(
            customLabel = "TEST \"OS\" \\ 1",
            name = "Cyber Test"
        )
        val pkg = WatchFaceGenerator.buildIwfPackage(config, previewBitmap = null)
        assertTrue("Package too small: ${pkg.size}", pkg.size > 24)

        val buf = ByteBuffer.wrap(pkg).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        buf.get(magic)
        assertArrayEquals("IWF1".toByteArray(Charsets.US_ASCII), magic)

        val version = buf.short.toInt() and 0xFFFF
        val flags = buf.short.toInt() and 0xFFFF
        val width = buf.short.toInt() and 0xFFFF
        val height = buf.short.toInt() and 0xFFFF
        assertEquals(1, version)
        assertEquals(0, flags) // No bitmap supplied
        assertEquals(240, width)
        assertEquals(240, height)

        val metaLen = buf.int
        assertTrue(metaLen > 0)
        val metaBytes = ByteArray(metaLen)
        buf.get(metaBytes)
        val metaJson = String(metaBytes, Charsets.UTF_8)
        assertTrue(metaJson.contains("\"format\":\"IWF1\""))
        assertTrue(metaJson.contains("\"preset\":\"CYBER_OLED\""))
        assertTrue(metaJson.contains("\"sizePx\":240"))
        assertTrue(metaJson.contains("\"version\":1"))
        assertTrue(metaJson.contains("TEST \\\"OS\\\" \\\\ 1"))
        assertTrue(metaJson.contains("\"widgets\":["))

        val frameLen = buf.int
        assertEquals(0, frameLen)

        val storedCrc = buf.int.toLong() and 0xFFFFFFFFL
        assertEquals(0, buf.remaining())

        val bodyBytes = pkg.copyOfRange(0, pkg.size - 4)
        val computedCrc = WatchFaceGenerator.computeCrc32(bodyBytes)
        assertEquals(computedCrc, storedCrc)
    }

    @Test
    fun testBuildTransferFramesEmptyPayload() {
        val frames = IdoBulkTransferManager.buildTransferFrames(ByteArray(0), chunkSize = 134, fileName = "a.iwf")
        // announce + start + finish = 3 frames
        assertEquals(3, frames.size)

        val announce = ByteBuffer.wrap(frames[0]).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xD1.toByte(), announce.get())
        assertEquals(0x01.toByte(), announce.get())
        assertEquals(0xFF.toByte(), announce.get())
        assertEquals(0, announce.int)
        assertEquals(0x02.toByte(), announce.get())

        assertArrayEquals(byteArrayOf(0xD1.toByte(), 0x05.toByte(), 0x0A.toByte()), frames[1])

        val finish = ByteBuffer.wrap(frames[2]).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(6, frames[2].size)
        assertEquals(0xD1.toByte(), finish.get())
        assertEquals(0x03.toByte(), finish.get())
        assertEquals(0, finish.int)
    }

    @Test
    fun testBuildTransferFramesFramingSequenceAndReassembly() {
        val payload = ByteArray(300) { idx -> (idx * 31 + 7).toByte() }
        val chunkSize = 134
        val frames = IdoBulkTransferManager.buildTransferFrames(payload, chunkSize = chunkSize, fileName = "face.iwf")

        // 300 bytes / 134 => 3 data chunks + announce + start + finish = 6 frames
        assertEquals(6, frames.size)

        // Announce frame
        val announce = ByteBuffer.wrap(frames[0]).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xD1.toByte(), announce.get())
        assertEquals(0x01.toByte(), announce.get())
        assertEquals(0xFF.toByte(), announce.get())
        assertEquals(payload.size, announce.int)
        assertEquals(0x02.toByte(), announce.get())

        // Start frame (batch_size = 10)
        assertArrayEquals(byteArrayOf(0xD1.toByte(), 0x05.toByte(), 0x0A.toByte()), frames[1])

        // Data frames: D1 02 00 + payload chunk
        val dataFrames = frames.subList(2, frames.size - 1)
        val expectedSizes = listOf(137, 137, 35) // 3-byte D1 02 00 header + chunk
        val reassembled = ByteArrayOutputStream()

        dataFrames.forEachIndexed { idx, frame ->
            assertEquals(expectedSizes[idx], frame.size)
            assertEquals(0xD1.toByte(), frame[0])
            assertEquals(0x02.toByte(), frame[1])
            assertEquals(0x00.toByte(), frame[2])
            reassembled.write(frame, 3, frame.size - 3)
        }
        assertArrayEquals(payload, reassembled.toByteArray())

        // Finish frame uses plain additive byte sum (NOT CRC32)
        val finish = ByteBuffer.wrap(frames.last()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(6, frames.last().size)
        assertEquals(0xD1.toByte(), finish.get())
        assertEquals(0x03.toByte(), finish.get())
        val expectedSum = IdoBulkTransferManager.computeAdditiveChecksum(payload)
        assertEquals(expectedSum, finish.int.toLong() and 0xFFFFFFFFL)
    }
}
