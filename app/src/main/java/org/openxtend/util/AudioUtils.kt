package org.openxtend.util

import org.openxtend.model.AudioDecodeMode
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

object AudioUtils {

    private val IMA_INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    private val IMA_STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    /**
     * Stateful IMA ADPCM (4-bit) decoder so live BLE chunks can be decoded continuously.
     */
    class ImaAdpcmDecoder {
        private var predictor = 0
        private var stepIndex = 0

        fun reset() {
            predictor = 0
            stepIndex = 0
        }

        fun decode(input: ByteArray): ByteArray {
            val out = ByteArray(input.size * 4) // 1 byte = 2 nibbles = 2 x 16-bit samples
            var outPos = 0
            for (b in input) {
                val unsigned = b.toInt() and 0xFF
                val lowNibble = unsigned and 0x0F
                val highNibble = (unsigned shr 4) and 0x0F

                val s1 = decodeNibble(lowNibble)
                out[outPos++] = (s1 and 0xFF).toByte()
                out[outPos++] = ((s1 shr 8) and 0xFF).toByte()

                val s2 = decodeNibble(highNibble)
                out[outPos++] = (s2 and 0xFF).toByte()
                out[outPos++] = ((s2 shr 8) and 0xFF).toByte()
            }
            return out
        }

        private fun decodeNibble(nibble: Int): Int {
            val step = IMA_STEP_TABLE[stepIndex]
            var diff = step shr 3
            if ((nibble and 4) != 0) diff += step
            if ((nibble and 2) != 0) diff += step shr 1
            if ((nibble and 1) != 0) diff += step shr 2
            if ((nibble and 8) != 0) {
                predictor -= diff
            } else {
                predictor += diff
            }
            predictor = predictor.coerceIn(-32768, 32767)
            stepIndex = (stepIndex + IMA_INDEX_TABLE[nibble]).coerceIn(0, IMA_STEP_TABLE.lastIndex)
            return predictor
        }
    }

    /**
     * Wraps raw PCM audio bytes into a standard 44-byte RIFF/WAVE header container.
     */
    fun wrapPcmToWav(
        pcmData: ByteArray,
        sampleRate: Int = 16000,
        channels: Short = 1,
        bitsPerSample: Short = 16
    ): ByteArray {
        val totalAudioLen = pcmData.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8

        val out = ByteArrayOutputStream(totalAudioLen + 44)
        // RIFF header
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(intToBytesLE(totalDataLen))
        out.write("WAVE".toByteArray(Charsets.US_ASCII))

        // Subchunk 1: "fmt "
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        out.write(intToBytesLE(16)) // subchunk1size (16 for PCM)
        out.write(shortToBytesLE(1)) // audio format 1 = PCM
        out.write(shortToBytesLE(channels.toInt()))
        out.write(intToBytesLE(sampleRate))
        out.write(intToBytesLE(byteRate))
        out.write(shortToBytesLE((channels * bitsPerSample / 8))) // block align
        out.write(shortToBytesLE(bitsPerSample.toInt()))

        // Subchunk 2: "data"
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(intToBytesLE(totalAudioLen))
        out.write(pcmData)

        return out.toByteArray()
    }

    /**
     * Strip [headerSkipBytes] from the front of each BLE packet and concatenate the payloads.
     */
    fun stripPacketHeaders(packets: List<ByteArray>, headerSkipBytes: Int): ByteArray {
        val skip = headerSkipBytes.coerceAtLeast(0)
        val out = ByteArrayOutputStream()
        for (pkt in packets) {
            if (pkt.size > skip) {
                out.write(pkt, skip, pkt.size - skip)
            }
        }
        return out.toByteArray()
    }

    /**
     * Convert raw audio bytes into 16-bit signed little-endian mono PCM for AudioTrack or WAV export.
     */
    fun decodeToPcm16Le(
        rawBytes: ByteArray,
        mode: AudioDecodeMode,
        adpcmDecoder: ImaAdpcmDecoder? = null,
        msbcDecoder: MsbcDecoder? = null
    ): ByteArray {
        if (rawBytes.isEmpty()) return ByteArray(0)
        return when (mode) {
            AudioDecodeMode.MSBC -> {
                val decoder = msbcDecoder ?: MsbcDecoder()
                decoder.decodeStream(rawBytes)
            }
            AudioDecodeMode.PCM_16_LE -> {
                val evenLen = rawBytes.size and 1.inv()
                if (evenLen == rawBytes.size) rawBytes else rawBytes.copyOf(evenLen)
            }
            AudioDecodeMode.PCM_16_BE -> {
                val evenLen = rawBytes.size and 1.inv()
                val out = ByteArray(evenLen)
                var i = 0
                while (i < evenLen) {
                    out[i] = rawBytes[i + 1]
                    out[i + 1] = rawBytes[i]
                    i += 2
                }
                out
            }
            AudioDecodeMode.PCM_8_UNSIGNED -> {
                val out = ByteArray(rawBytes.size * 2)
                var outPos = 0
                for (b in rawBytes) {
                    val sample = ((b.toInt() and 0xFF) - 128) shl 8
                    out[outPos++] = (sample and 0xFF).toByte()
                    out[outPos++] = ((sample shr 8) and 0xFF).toByte()
                }
                out
            }
            AudioDecodeMode.IMA_ADPCM -> {
                val decoder = adpcmDecoder ?: ImaAdpcmDecoder()
                decoder.decode(rawBytes)
            }
        }
    }

    /**
     * Compute peak absolute amplitude [0..32768] of 16-bit signed LE mono PCM.
     */
    fun computePeakPcm16Le(pcm16Le: ByteArray): Int {
        val evenLen = pcm16Le.size and 1.inv()
        var peak = 0
        var i = 0
        while (i < evenLen) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val absSample = if (sample < 0) -sample else sample
            if (absSample > peak) peak = absSample
            i += 2
        }
        return peak
    }

    /**
     * Trim leading and trailing silence below [threshold] while preserving [padMs] of context
     * on both sides so soft consonants are not clipped (reduces audio tokens sent to Gemini).
     */
    fun trimSilencePcm16Le(
        pcm16Le: ByteArray,
        sampleRate: Int,
        threshold: Int = 100,
        padMs: Int = 250
    ): ByteArray {
        val sampleCount = pcm16Le.size / 2
        if (sampleCount == 0 || sampleRate <= 0) return ByteArray(0)

        var firstActive = -1
        var lastActive = -1
        for (idx in 0 until sampleCount) {
            val i = idx * 2
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val absSample = if (sample < 0) -sample else sample
            if (absSample >= threshold) {
                if (firstActive == -1) firstActive = idx
                lastActive = idx
            }
        }
        if (firstActive == -1 || lastActive == -1) return ByteArray(0)

        val padSamples = (sampleRate.toLong() * padMs.toLong() / 1000L).toInt().coerceAtLeast(0)
        val startSample = (firstActive - padSamples).coerceAtLeast(0)
        val endSampleExclusive = (lastActive + 1 + padSamples).coerceAtMost(sampleCount)
        return pcm16Le.copyOfRange(startSample * 2, endSampleExclusive * 2)
    }

    /**
     * Apply fixed linear gain to 16-bit signed LE mono PCM with hard clamping to avoid wrap/overflow.
     */
    fun applyGainPcm16Le(pcm16Le: ByteArray, gain: Float): ByteArray {
        val evenLen = pcm16Le.size and 1.inv()
        if (evenLen == 0 || gain == 1.0f) return if (evenLen == pcm16Le.size) pcm16Le else pcm16Le.copyOf(evenLen)
        val out = ByteArray(evenLen)
        var i = 0
        while (i < evenLen) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * gain).toInt().coerceIn(-32768, 32767)
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    /**
     * Peak-normalize quiet watch microphone PCM16 LE up to [targetPeak] with a [maxGain] ceiling.
     * Leaves near-silence (< 64) untouched so background noise floor isn't boosted into hiss.
     */
    fun normalizePcm16Le(
        pcm16Le: ByteArray,
        targetPeak: Int = 24000,
        maxGain: Float = 6.0f
    ): ByteArray {
        val evenLen = pcm16Le.size and 1.inv()
        if (evenLen == 0) return ByteArray(0)
        var peak = 0
        var i = 0
        while (i < evenLen) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val absSample = if (sample < 0) -sample else sample
            if (absSample > peak) peak = absSample
            i += 2
        }
        if (peak < 64 || peak >= targetPeak) {
            return if (evenLen == pcm16Le.size) pcm16Le else pcm16Le.copyOf(evenLen)
        }
        val gain = (targetPeak.toFloat() / peak.toFloat()).coerceIn(1.0f, maxGain)
        return applyGainPcm16Le(pcm16Le, gain)
    }

    /**
     * Compute normalized RMS level [0f..1f] from 16-bit LE PCM bytes for live level meter.
     */
    fun computePcm16LeRmsLevel(pcm16Le: ByteArray): Float {
        val sampleCount = pcm16Le.size / 2
        if (sampleCount == 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm16Le.size) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val normalized = sample / 32768.0
            sumSq += normalized * normalized
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        // Boost slightly so quiet watch mics are visibly responsive
        return (rms * 3.0f).coerceIn(0f, 1f)
    }

    /**
     * Format byte array preview as uppercase hex string.
     */
    fun toHexPreview(data: ByteArray, maxBytes: Int = 24): String {
        if (data.isEmpty()) return ""
        val limit = data.size.coerceAtMost(maxBytes)
        val sb = StringBuilder(limit * 3)
        for (i in 0 until limit) {
            if (i > 0) sb.append(' ')
            sb.append("%02X".format(data[i].toInt() and 0xFF))
        }
        if (data.size > maxBytes) {
            sb.append(" …")
        }
        return sb.toString()
    }

    /**
     * Inspect captured bytes to provide a quick debug hint about possible encoding/codec.
     */
    fun detectFormatHint(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return "No audio captured yet"
        if (rawBytes.size >= MsbcDecoder.FRAME_SIZE_BYTES) {
            val msbcFrames = MsbcDecoder.countValidFrames(rawBytes)
            if (msbcFrames > 0) {
                return "mSBC 16kHz mono (${msbcFrames} frames, ${msbcFrames * 75 / 10}ms, CRC-8 OK)"
            }
        }
        if (rawBytes.size >= 4) {
            val b0 = rawBytes[0].toInt() and 0xFF
            val b1 = rawBytes[1].toInt() and 0xFF
            val b2 = rawBytes[2].toInt() and 0xFF
            val b3 = rawBytes[3].toInt() and 0xFF
            if (b0 == 'O'.code && b1 == 'g'.code && b2 == 'g'.code && b3 == 'S'.code) {
                return "Detected Ogg container (likely Opus/Speex)"
            }
            if (b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code) {
                return "Detected RIFF/WAV header"
            }
            if (b0 == 0x9C) {
                return "Starts with 0x9C (possible SBC audio syncword)"
            }
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                return "Possible MP3/AAC frame sync"
            }
        }
        // Check if repeating packet bytes look like silence / zeros
        val zeroCount = rawBytes.count { it == 0.toByte() }
        val zeroRatio = zeroCount.toFloat() / rawBytes.size
        if (zeroRatio > 0.85f) {
            return "Mostly 0x00 bytes (${(zeroRatio * 100).toInt()}%) — mic silent or muted"
        }
        val asciiHeader = rawBytes.take(8).map {
            val c = it.toInt() and 0xFF
            if (c in 32..126) c.toChar() else '.'
        }.joinToString("")
        return "Raw stream (${rawBytes.size} B) | hdr: ${toHexPreview(rawBytes, 6)} ($asciiHeader)"
    }

    private fun intToBytesLE(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte()
    )

    private fun shortToBytesLE(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte()
    )
}
