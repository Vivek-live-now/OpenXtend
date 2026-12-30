package org.openxtend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.model.AudioDecodeMode
import org.openxtend.util.AudioUtils
import org.openxtend.util.MsbcDecoder

class MsbcDecoderTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Real boAt Xtend (ID206, fw 15) mSBC frames captured live on 0x0AF7 (`11 02`)
    private val realFrames = listOf(
        "AD 00 00 60 92 01 00 01 CD 5D 9C 36 C8 AA EE 91 84 3B C9 8E 6F F5 21 75 3C E9 99 0F 09 29 43 B1 9A 4E E7 58 A4 B8 17 DC CD 51 DA DF 23 88 F0 BC E9 83 AC 88 CC FA 78 5A C4",
        "AD 00 00 E8 82 12 21 01 BC C2 8E 2A A0 33 69 E6 4E D6 50 9B 11 89 A3 6C 1F D9 32 57 19 70 D5 8A 6B 35 52 69 51 50 A5 3A 53 26 4E D4 95 92 35 1B 5A D1 45 A1 BC 50 F5 95 14",
        "AD 00 00 C6 A2 31 12 11 C2 46 A9 6E 56 33 4B 1D 8A A6 A2 D2 B5 9F 32 4D 25 75 0B 99 04 54 D6 2C D4 B1 84 D8 8D 9F 4E 83 97 7B 68 55 CE 91 35 6F 48 AD 5A CE 2B 56 63 42 D4",
        "AD 00 00 0A A8 67 67 56 1D DB 6D 46 76 DB 51 5D B6 D4 47 6D B5 11 DB 6D 43 76 DB 50 9D B6 D4 27 6D B5 05 DB 6D 41 76 DB 50 9D B6 D4 27 6D B5 16 1B 6D 47 4C CB 97 F8 87 60",
        "AD 00 00 C9 B8 77 77 66 84 E5 C6 5A DE B1 93 76 D5 39 0A A4 DC 43 0D B6 D0 BB 6D B4 0E DB 6D 03 B6 DB 40 ED B6 D0 3B 6D B4 0E DB 6D 03 B6 DB 40 ED B6 CF BB 6D B4 0E DB 6C",
        "AD 00 00 4E 72 22 10 11 3A AE D1 4D 35 3C 52 68 6E D0 79 A4 45 1A D8 D1 46 AC 3C 41 88 EF 54 5A 32 B1 16 F0 E5 44 3B CB 50 B0 B2 E4 46 61 20 21 22 89 8F 34 3A 54 F6 F2 04",
        "AD 00 00 6D 71 32 11 01 56 DA 52 17 B9 76 95 CA 54 B5 62 C8 4D 50 69 8A 54 4A 76 D5 4A 59 35 4B 6A 89 48 9E 11 4F 95 68 83 C2 11 B4 F2 96 4D 3C DE 53 0E 35 C8 D3 51 E6 B4"
    )

    @Test
    fun realBoatXtendFramesMatchStandardMsbcCrc8() {
        for (frameHex in realFrames) {
            val frame = hex(frameHex)
            assertEquals(MsbcDecoder.FRAME_SIZE_BYTES, frame.size)
            assertTrue("CRC-8 mismatch for ${frameHex.take(12)}", MsbcDecoder.isValidFrameAt(frame, 0))
        }
    }

    @Test
    fun decodeRealMsbcStreamProducesExpectedPcmAndFormatHint() {
        val stream = realFrames.flatMap { hex(it).toList() }.toByteArray()
        assertEquals(realFrames.size, MsbcDecoder.countValidFrames(stream))

        val hint = AudioUtils.detectFormatHint(stream)
        assertTrue("Expected mSBC hint, got: $hint", hint.contains("mSBC"))

        val pcm = AudioUtils.decodeToPcm16Le(stream, AudioDecodeMode.MSBC)
        assertEquals(realFrames.size * MsbcDecoder.PCM_BYTES_PER_FRAME, pcm.size)
        val rms = AudioUtils.computePcm16LeRmsLevel(pcm)
        assertTrue("Expected non-silent decoded mSBC PCM, rms=$rms", rms > 0.01f)
    }

    @Test
    fun decoderResynchronizesAfterGarbageBytes() {
        val garbage = byteArrayOf(0x01, 0x02, 0xAD.toByte(), 0xFF.toByte(), 0x00)
        val frame = hex(realFrames.first())
        val combined = garbage + frame
        val pcm = MsbcDecoder().decodeStream(combined)
        assertEquals(MsbcDecoder.PCM_BYTES_PER_FRAME, pcm.size)
    }
}
