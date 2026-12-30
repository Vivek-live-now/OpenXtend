package org.openxtend

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.model.AudioDecodeMode
import org.openxtend.util.AudioUtils

class AudioUtilsTest {

    @Test
    fun testStripPacketHeaders() {
        val pkt1 = byteArrayOf(0x01, 0x02, 0x10, 0x11, 0x12)
        val pkt2 = byteArrayOf(0x03, 0x04, 0x20, 0x21)
        val pktShort = byteArrayOf(0x05)

        val stripped = AudioUtils.stripPacketHeaders(listOf(pkt1, pkt2, pktShort), headerSkipBytes = 2)
        assertArrayEquals(byteArrayOf(0x10, 0x11, 0x12, 0x20, 0x21), stripped)
    }

    @Test
    fun testDecodePcm16BeSwapsBytes() {
        val be = byteArrayOf(0x12, 0x34, 0xAB.toByte(), 0xCD.toByte(), 0xFF.toByte())
        val le = AudioUtils.decodeToPcm16Le(be, AudioDecodeMode.PCM_16_BE)
        assertArrayEquals(byteArrayOf(0x34, 0x12, 0xCD.toByte(), 0xAB.toByte()), le)
    }

    @Test
    fun testDecodePcm8UnsignedCentersAtZero() {
        // 128 -> 0, 0 -> -32768, 255 -> +32512
        val u8 = byteArrayOf(128.toByte(), 0, 255.toByte())
        val le = AudioUtils.decodeToPcm16Le(u8, AudioDecodeMode.PCM_8_UNSIGNED)
        assertEquals(6, le.size)
        // Sample 0 == 0
        assertEquals(0, le[0].toInt() and 0xFF)
        assertEquals(0, le[1].toInt())
        // Sample 1 == -32768 (0x8000 LE = 0x00, 0x80)
        assertEquals(0x00, le[2].toInt() and 0xFF)
        assertEquals(0x80, le[3].toInt() and 0xFF)
        // Sample 2 == 32512 (0x7F00 LE = 0x00, 0x7F)
        assertEquals(0x00, le[4].toInt() and 0xFF)
        assertEquals(0x7F, le[5].toInt() and 0xFF)
    }

    @Test
    fun testDecodeImaAdpcmProducesExpectedSizeAndNonSilentOutput() {
        val encoded = byteArrayOf(0x07, 0x07, 0x07, 0x07)
        val decoded = AudioUtils.decodeToPcm16Le(encoded, AudioDecodeMode.IMA_ADPCM)
        // 4 bytes = 8 nibbles = 8 x 16-bit samples = 16 bytes
        assertEquals(16, decoded.size)
        assertTrue(AudioUtils.computePcm16LeRmsLevel(decoded) > 0f)
    }

    @Test
    fun testComputeRmsLevel() {
        val silent = ByteArray(100)
        assertEquals(0f, AudioUtils.computePcm16LeRmsLevel(silent), 0.0001f)

        val loud = byteArrayOf(0xFF.toByte(), 0x3F, 0xFF.toByte(), 0x3F) // ~16383
        assertTrue(AudioUtils.computePcm16LeRmsLevel(loud) > 0.5f)
    }

    @Test
    fun testDetectFormatHint() {
        assertTrue(AudioUtils.detectFormatHint(ByteArray(0)).contains("No audio"))
        assertTrue(AudioUtils.detectFormatHint("OggS\u0000\u0002".toByteArray()).contains("Ogg"))
        assertTrue(AudioUtils.detectFormatHint("RIFF\u0000\u0000".toByteArray()).contains("RIFF"))
        assertTrue(AudioUtils.detectFormatHint(byteArrayOf(0x9C.toByte(), 0x01, 0x02, 0x03)).contains("SBC"))
        assertTrue(AudioUtils.detectFormatHint(ByteArray(32)).contains("0x00"))
    }
}
