package org.openxtend.util

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin Bluetooth HFP wideband speech **mSBC** decoder.
 *
 * Verified byte-for-byte against live boAt Xtend (ID206, fw 15) `0x11 0x02` voice packets
 * (CRC-8 `MATCH=True` across all captured frames):
 * - Fixed parameters: 16 kHz, mono, 8 subbands, 15 blocks, Loudness allocation, bitpool = 26
 * - Frame format: 57 bytes (`0xAD 0x00 0x00 <crc8> <4B scale factors> <49B subband samples>`)
 * - Output: 120 signed 16-bit LE PCM samples (240 bytes, 7.5 ms) per frame
 *
 * Synthesis coefficients and algorithm derived from Apache-2.0 `google/libsbc` (`src/sbc.c`).
 */
class MsbcDecoder {

    companion object {
        const val FRAME_SIZE_BYTES = 57
        const val SAMPLES_PER_FRAME = 120
        const val PCM_BYTES_PER_FRAME = SAMPLES_PER_FRAME * 2
        const val SAMPLE_RATE_HZ = 16000
        const val SYNC_WORD: Byte = 0xAD.toByte()

        private const val SUBBANDS = 8
        private const val BLOCKS = 15
        private const val BITPOOL = 26

        private val RANGE_SCALE = longArrayOf(
            0xFFFFFFFL, 0x5555556L, 0x2492492L, 0x1111111L,
            0x0842108L, 0x0410410L, 0x0204081L, 0x0101010L,
            0x0080402L, 0x0040100L, 0x0020040L, 0x0010010L,
            0x0008004L, 0x0004001L, 0x0002000L, 0x0001000L
        )

        private val LOUDNESS_OFFSET_8_16K = intArrayOf(-2, 0, 0, 0, 0, 0, 0, 1)
        private val COS16 = longArrayOf(8192L, 8035L, 7568L, 6811L, 5793L, 4551L, 3135L, 1598L)

        private val WINDOW8 = arrayOf(
            intArrayOf(0, -132, -371, -848, -4456, -9631, 4456, -848, 371, -132),
            intArrayOf(-10, -138, -526, -580, -5438, -9528, 3486, -1004, 229, -117),
            intArrayOf(-22, -131, -685, -192, -6395, -9224, 2561, -1063, 108, -97),
            intArrayOf(-36, -106, -835, 322, -7287, -8734, 1711, -1042, 12, -75),
            intArrayOf(-54, -59, -960, 959, -8078, -8078, 959, -960, -59, -54),
            intArrayOf(-75, 12, -1042, 1711, -8734, -7287, 322, -835, -106, -36),
            intArrayOf(-97, 108, -1063, 2561, -9224, -6395, -192, -685, -131, -22),
            intArrayOf(-117, 229, -1004, 3486, -9528, -5438, -580, -526, -138, -10)
        )

        /**
         * Standard Bluetooth SBC/mSBC CRC-8 (poly 0x1D, init 0x0F) over header bytes [1..2]
         * and the 4 scale-factor bytes [4..7].
         */
        fun computeCrc8(frame: ByteArray, offset: Int = 0): Int {
            if (offset + 8 > frame.size) return -1
            var crc = 0x0F
            val indices = intArrayOf(1, 2, 4, 5, 6, 7)
            for (rel in indices) {
                crc = crc xor (frame[offset + rel].toInt() and 0xFF)
                for (bit in 0 until 8) {
                    crc = if ((crc and 0x80) != 0) {
                        ((crc shl 1) xor 0x1D) and 0xFF
                    } else {
                        (crc shl 1) and 0xFF
                    }
                }
            }
            return crc
        }

        fun isValidFrameAt(data: ByteArray, offset: Int): Boolean {
            if (offset < 0 || offset + FRAME_SIZE_BYTES > data.size) return false
            if (data[offset] != SYNC_WORD || data[offset + 1] != 0.toByte() || data[offset + 2] != 0.toByte()) {
                return false
            }
            val expected = data[offset + 3].toInt() and 0xFF
            return expected == computeCrc8(data, offset)
        }

        fun countValidFrames(data: ByteArray): Int {
            var count = 0
            var pos = 0
            while (pos + FRAME_SIZE_BYTES <= data.size) {
                if (isValidFrameAt(data, pos)) {
                    count++
                    pos += FRAME_SIZE_BYTES
                } else {
                    pos++
                }
            }
            return count
        }

        private fun sat16(value: Long): Int {
            return when {
                value < -32768L -> -32768
                value > 32767L -> 32767
                else -> value.toInt()
            }
        }

        private fun roundShiftRight(value: Long, shift: Int): Long {
            return if (shift > 0) {
                (value + (1L shl (shift - 1))) shr shift
            } else if (shift < 0) {
                value shl (-shift)
            } else {
                value
            }
        }
    }

    private val v = Array(2) { Array(SUBBANDS) { IntArray(10) } }
    private var idx = 0

    fun reset() {
        for (bank in 0 until 2) {
            for (sb in 0 until SUBBANDS) {
                v[bank][sb].fill(0)
            }
        }
        idx = 0
    }

    /**
     * Decode a stream containing one or more 57-byte mSBC frames into 16 kHz mono 16-bit LE PCM.
     * Automatically resynchronizes on `0xAD 0x00 0x00` + valid CRC-8 if junk/padding bytes appear.
     */
    fun decodeStream(data: ByteArray): ByteArray {
        if (data.size < FRAME_SIZE_BYTES) return ByteArray(0)
        val out = ByteArrayOutputStream((data.size / FRAME_SIZE_BYTES) * PCM_BYTES_PER_FRAME)
        var pos = 0
        while (pos + FRAME_SIZE_BYTES <= data.size) {
            if (isValidFrameAt(data, pos)) {
                val pcm = decodeSingleFrame(data, pos)
                out.write(pcm)
                pos += FRAME_SIZE_BYTES
            } else {
                pos++
            }
        }
        return out.toByteArray()
    }

    /**
     * Decode exactly one validated 57-byte mSBC frame starting at [offset] into 240 bytes of PCM16 LE.
     */
    fun decodeSingleFrame(frame: ByteArray, offset: Int): ByteArray {
        var bitPos = 32 // skip sync (0), reserved (1,2), crc8 (3)

        fun getBits(count: Int): Int {
            var value = 0
            for (i in 0 until count) {
                val byteVal = frame[offset + (bitPos ushr 3)].toInt() and 0xFF
                val bit = (byteVal ushr (7 - (bitPos and 7))) and 1
                value = (value shl 1) or bit
                bitPos++
            }
            return value
        }

        val scf = IntArray(SUBBANDS) { getBits(4) }
        val bitNeeds = IntArray(SUBBANDS)
        var maxBitNeed = 0
        var maxScf = 0

        for (isb in 0 until SUBBANDS) {
            val s = scf[isb]
            if (s > maxScf) maxScf = s
            var bn = if (s != 0) s - LOUDNESS_OFFSET_8_16K[isb] else -5
            if (bn > 0) bn = bn shr 1
            if (bn > maxBitNeed) maxBitNeed = bn
            bitNeeds[isb] = bn
        }

        var bitCount = 0
        var bitSlice = maxBitNeed + 1
        var bc = 0
        while (bc < BITPOOL) {
            val bs = bitSlice
            bitSlice--
            bitCount = bc
            if (bitCount == BITPOOL) break
            for (isb in 0 until SUBBANDS) {
                val bn = bitNeeds[isb]
                if (bn >= bs && bn < bs + 15) bc++
                if (bn == bs) bc++
            }
        }

        val nbits = IntArray(SUBBANDS) { isb ->
            val n = bitNeeds[isb] - bitSlice
            when {
                n < 2 -> 0
                n > 16 -> 16
                else -> n
            }
        }

        for (isb in 0 until SUBBANDS) {
            if (bitCount >= BITPOOL) break
            if (nbits[isb] in 1..15) {
                nbits[isb]++
                bitCount++
            } else if (bitNeeds[isb] == bitSlice + 1 && BITPOOL > bitCount + 1) {
                nbits[isb] += 2
                bitCount += 2
            }
        }

        for (isb in 0 until SUBBANDS) {
            if (bitCount >= BITPOOL) break
            if (nbits[isb] < 16) {
                nbits[isb]++
                bitCount++
            }
        }

        val sbScale = (15 - maxScf) - 1
        val pcmOut = ByteArray(PCM_BYTES_PER_FRAME)
        var outPos = 0
        val sb = LongArray(SUBBANDS)

        for (block in 0 until BLOCKS) {
            for (isb in 0 until SUBBANDS) {
                val nb = nbits[isb]
                if (nb == 0) {
                    sb[isb] = 0L
                } else {
                    val raw = getBits(nb).toLong()
                    val scaled = ((raw shl 1) or 1L) * RANGE_SCALE[nb - 1]
                    val shift = 28 - ((scf[isb] + 1) + sbScale)
                    sb[isb] = if (shift >= 0) {
                        (scaled - (1L shl 28)) shr shift
                    } else {
                        (scaled - (1L shl 28)) shl (-shift)
                    }
                }
            }

            val dctIdx = if (idx != 0) 10 - idx else 0
            val odd = dctIdx and 1
            val out0 = v[odd]
            val out1 = v[1 - odd]

            val s07 = (sb[0] + sb[7]) shr 1
            val d07 = (sb[0] - sb[7]) shr 1
            val s16 = (sb[1] + sb[6]) shr 1
            val d16 = (sb[1] - sb[6]) shr 1
            val s25 = (sb[2] + sb[5]) shr 1
            val d25 = (sb[2] - sb[5]) shr 1
            val s34 = (sb[3] + sb[4]) shr 1
            val d34 = (sb[3] - sb[4]) shr 1

            val shr = 12 + sbScale
            val a0 = roundShiftRight(((s07 + s34) - (s25 + s16)) * COS16[4], shr)
            val b3 = roundShiftRight((-(s07 + s34) - (s25 + s16)) shl 13, shr)
            val a2 = roundShiftRight((s07 - s34) * COS16[6] + (s25 - s16) * COS16[2], shr)
            val b1 = roundShiftRight((s34 - s07) * COS16[2] + (s25 - s16) * COS16[6], shr)
            val a1 = roundShiftRight(d07 * COS16[5] - d16 * COS16[1] + d25 * COS16[7] + d34 * COS16[3], shr)
            val b2 = roundShiftRight(-d07 * COS16[1] - d16 * COS16[3] - d25 * COS16[5] - d34 * COS16[7], shr)
            val a3 = roundShiftRight(d07 * COS16[7] - d16 * COS16[5] + d25 * COS16[3] - d34 * COS16[1], shr)
            val b0 = roundShiftRight(-d07 * COS16[3] + d16 * COS16[7] + d25 * COS16[1] + d34 * COS16[5], shr)

            out0[0][dctIdx] = sat16(a0);  out0[7][dctIdx] = sat16(-a1)
            out0[1][dctIdx] = sat16(a1);  out0[6][dctIdx] = sat16(-a2)
            out0[2][dctIdx] = sat16(a2);  out0[5][dctIdx] = sat16(-a3)
            out0[3][dctIdx] = sat16(a3);  out0[4][dctIdx] = 0

            out1[0][dctIdx] = sat16(-a0); out1[7][dctIdx] = sat16(b0)
            out1[1][dctIdx] = sat16(b0);  out1[6][dctIdx] = sat16(b1)
            out1[2][dctIdx] = sat16(b1);  out1[5][dctIdx] = sat16(b2)
            out1[3][dctIdx] = sat16(b2);  out1[4][dctIdx] = sat16(b3)

            for (i in 0 until SUBBANDS) {
                val w = WINDOW8[i]
                val u = v[odd][i]
                var acc = 0L
                for (k in 0 until 10) {
                    acc += u[k].toLong() * w[(idx + k) % 10].toLong()
                }
                val sample = sat16((acc + (1L shl 12)) shr 13)
                pcmOut[outPos++] = (sample and 0xFF).toByte()
                pcmOut[outPos++] = ((sample shr 8) and 0xFF).toByte()
            }

            idx = if (idx < 9) idx + 1 else 0
        }

        return pcmOut
    }
}
