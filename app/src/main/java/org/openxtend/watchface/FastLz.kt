package org.openxtend.watchface

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin port of FastLZ level-2 and iDO/CloudDialMake's `fastlz_util_compress_buff`
 * chunked block wrapper (`CloudDialMake/fastlz.c` + `fastlz_util.c`).
 *
 * Block format verified byte-for-byte against `CloudDialMake/fastlz_util.c` and real A200
 * `.iwf.lz` wire captures (`00 00 01 8D 27 69 77 66 00 ...`):
 * - Split input into blocks of [DEFAULT_BLOCK_SIZE] bytes (`1024`, matching real `witch2.iwf.lz`
 *   captures and hardcoded `0x400` calls in `protocol_c` — `4096` overflows older ID206/A200 buffers).
 * - Compress each block with FastLZ level 2 (`ctrl | 0x20` marker on byte 0).
 * - Prefix each compressed block with its **4-byte BIG-ENDIAN compressed byte length**.
 * - If a compressed block exceeds [blockSize], split the chunk in two halves and emit
 *   each compressed half with its own 4-byte BE header (matching firmware fallback).
 */
object FastLz {
    const val DEFAULT_BLOCK_SIZE = 1024
    private const val MAX_COPY = 32
    private const val MAX_DISTANCE = 8191
    private const val MAX_FAR_DISTANCE = 65535 + MAX_DISTANCE - 1
    private const val HASH_LOG = 13
    private const val HASH_SIZE = 1 shl HASH_LOG
    private const val HASH_MASK = HASH_SIZE - 1

    /**
     * Compresses [data] into iDO/CloudDialMake `.iwf.lz` block framing (4B BE length + FastLZ lvl-2).
     */
    fun compressBlocks(data: ByteArray, blockSize: Int = DEFAULT_BLOCK_SIZE): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val safeBlock = blockSize.coerceAtLeast(64)
        val out = ByteArrayOutputStream(data.size / 2 + 64)
        var offset = 0
        while (offset < data.size) {
            val len = (data.size - offset).coerceAtMost(safeBlock)
            val chunk = data.copyOfRange(offset, offset + len)
            writeCompressedBlock(chunk, safeBlock, out)
            offset += len
        }
        return out.toByteArray()
    }

    private fun writeCompressedBlock(chunk: ByteArray, blockSize: Int, out: ByteArrayOutputStream) {
        val compressed = compressLevel2(chunk)
        if (compressed.size > blockSize && chunk.size > 1) {
            // Mirror fastlz_util.c two-stage split fallback (also safe for odd sizes)
            val half = chunk.size / 2
            writeCompressedBlock(chunk.copyOfRange(0, half), blockSize, out)
            writeCompressedBlock(chunk.copyOfRange(half, chunk.size), blockSize, out)
            return
        }
        val sz = compressed.size
        out.write((sz ushr 24) and 0xFF)
        out.write((sz ushr 16) and 0xFF)
        out.write((sz ushr 8) and 0xFF)
        out.write(sz and 0xFF)
        out.write(compressed)
    }

    /**
     * Decompresses iDO/CloudDialMake `.iwf.lz` block-framed FastLZ data (used for verification/tests).
     */
    fun decompressBlocks(src: ByteArray, maxBlockOut: Int = 65536): ByteArray? {
        val out = ByteArrayOutputStream()
        var pos = 0
        while (pos < src.size) {
            if (pos + 4 > src.size) return null
            val blockLen = ((src[pos].toInt() and 0xFF) shl 24) or
                ((src[pos + 1].toInt() and 0xFF) shl 16) or
                ((src[pos + 2].toInt() and 0xFF) shl 8) or
                (src[pos + 3].toInt() and 0xFF)
            pos += 4
            if (blockLen <= 0 || pos + blockLen > src.size) return null
            val block = src.copyOfRange(pos, pos + blockLen)
            val decoded = decompress(block, maxBlockOut) ?: return null
            out.write(decoded)
            pos += blockLen
        }
        return out.toByteArray()
    }

    /**
     * FastLZ level-2 compressor matching `fastlz2_compress` in `CloudDialMake/fastlz.c`.
     */
    fun compressLevel2(input: ByteArray): ByteArray {
        val length = input.size
        if (length == 0) return ByteArray(0)
        if (length < 4) {
            val tiny = ByteArray(length + 1)
            tiny[0] = ((length - 1) or (1 shl 5)).toByte()
            System.arraycopy(input, 0, tiny, 1, length)
            return tiny
        }

        val maxOut = length + (length / 20) + 66
        val output = ByteArray(maxOut)
        val htab = IntArray(HASH_SIZE) // initialized to 0 (start of input)
        val ipBound = length - 2
        val ipLimit = length - 12

        var ip = 0
        var op = 0
        var copy = 2
        output[op++] = (MAX_COPY - 1).toByte()
        output[op++] = input[ip++]
        output[op++] = input[ip++]

        while (ip < ipLimit) {
            var len = 3
            val anchor = ip
            var ref: Int
            var distance: Int

            // Run-length check (level 2)
            if (input[ip] == input[ip - 1] &&
                readU16LE(input, ip - 1) == readU16LE(input, ip + 1)
            ) {
                distance = 1
                ref = anchor // unused for run-length (biasedDist == 0)
            } else {
                val hval = hash(input, ip)
                ref = htab[hval]
                distance = anchor - ref
                htab[hval] = anchor

                val matched3 = distance != 0 &&
                    distance < MAX_FAR_DISTANCE &&
                    input[ref] == input[ip] &&
                    input[ref + 1] == input[ip + 1] &&
                    input[ref + 2] == input[ip + 2]

                if (!matched3) {
                    output[op++] = input[anchor]
                    ip = anchor + 1
                    copy++
                    if (copy == MAX_COPY) {
                        copy = 0
                        output[op++] = (MAX_COPY - 1).toByte()
                    }
                    continue
                }

                ref += 3
                ip += 3

                // Far match needs at least 5 bytes (level 2)
                if (distance >= MAX_DISTANCE) {
                    if (input[ip] != input[ref] || input[ip + 1] != input[ref + 1]) {
                        output[op++] = input[anchor]
                        ip = anchor + 1
                        copy++
                        if (copy == MAX_COPY) {
                            copy = 0
                            output[op++] = (MAX_COPY - 1).toByte()
                        }
                        continue
                    }
                    len += 2
                    ref += 2
                }
            }

            // Extend match accurately (avoids C post-increment mismatch off-by-one)
            var matchBytes = len
            val biasedDist = distance - 1
            if (biasedDist == 0) {
                val x = input[anchor - 1]
                while (anchor + matchBytes < ipBound && input[anchor + matchBytes] == x) {
                    matchBytes++
                }
            } else {
                while (anchor + matchBytes < ipBound && input[ref] == input[anchor + matchBytes]) {
                    ref++
                    matchBytes++
                }
            }

            // Adjust preceding literal run header
            if (copy != 0) {
                output[op - copy - 1] = (copy - 1).toByte()
            } else {
                op--
            }
            copy = 0

            // FastLZ match length is biased: encoded len = actual - 2 (1 -> 3B match, 2 -> 4B match)
            var matchLen = matchBytes - 2
            ip = anchor + matchBytes - 2

            // Encode match token (level 2)
            if (biasedDist < MAX_DISTANCE) {
                if (matchLen < 7) {
                    output[op++] = ((matchLen shl 5) + (biasedDist ushr 8)).toByte()
                    output[op++] = (biasedDist and 0xFF).toByte()
                } else {
                    output[op++] = ((7 shl 5) + (biasedDist ushr 8)).toByte()
                    matchLen -= 7
                    while (matchLen >= 255) {
                        output[op++] = 255.toByte()
                        matchLen -= 255
                    }
                    output[op++] = matchLen.toByte()
                    output[op++] = (biasedDist and 0xFF).toByte()
                }
            } else {
                val farDist = biasedDist - MAX_DISTANCE
                if (matchLen < 7) {
                    output[op++] = ((matchLen shl 5) + 31).toByte()
                    output[op++] = 255.toByte()
                    output[op++] = (farDist ushr 8).toByte()
                    output[op++] = (farDist and 0xFF).toByte()
                } else {
                    output[op++] = ((7 shl 5) + 31).toByte()
                    matchLen -= 7
                    while (matchLen >= 255) {
                        output[op++] = 255.toByte()
                        matchLen -= 255
                    }
                    output[op++] = matchLen.toByte()
                    output[op++] = 255.toByte()
                    output[op++] = (farDist ushr 8).toByte()
                    output[op++] = (farDist and 0xFF).toByte()
                }
            }

            // Update hash at match boundary
            if (ip + 2 < length) {
                htab[hash(input, ip)] = ip
            }
            ip++
            if (ip + 2 < length) {
                htab[hash(input, ip)] = ip
            }
            ip++

            // Prepare literal header for following bytes
            output[op++] = (MAX_COPY - 1).toByte()
        }

        // Trailing literal bytes
        while (ip < length) {
            output[op++] = input[ip++]
            copy++
            if (copy == MAX_COPY) {
                copy = 0
                output[op++] = (MAX_COPY - 1).toByte()
            }
        }

        if (copy != 0) {
            output[op - copy - 1] = (copy - 1).toByte()
        } else {
            op--
        }

        // Mark stream as FastLZ level 2
        output[0] = (output[0].toInt() or (1 shl 5)).toByte()
        return output.copyOf(op)
    }

    /**
     * FastLZ decompressor supporting both level-1 and level-2 streams.
     */
    fun decompress(input: ByteArray, maxOut: Int): ByteArray? {
        if (input.isEmpty() || maxOut <= 0) return null
        val level = ((input[0].toInt() and 0xFF) ushr 5) + 1
        if (level != 1 && level != 2) return null

        val output = ByteArray(maxOut)
        var ip = 0
        var op = 0
        var ctrl = input[ip++].toInt() and 31
        var loop = true

        while (loop) {
            var ref = op
            var len = ctrl ushr 5
            var ofs = (ctrl and 31) shl 8

            if (ctrl >= 32) {
                len--
                ref -= ofs
                if (len == 6) {
                    if (level == 1) {
                        if (ip >= input.size) return null
                        len += input[ip++].toInt() and 0xFF
                    } else {
                        var code: Int
                        do {
                            if (ip >= input.size) return null
                            code = input[ip++].toInt() and 0xFF
                            len += code
                        } while (code == 255)
                    }
                }
                if (ip >= input.size) return null
                val distLo = input[ip++].toInt() and 0xFF
                ref -= distLo
                if (level == 2 && distLo == 255 && ofs == (31 shl 8)) {
                    if (ip + 2 > input.size) return null
                    ofs = ((input[ip].toInt() and 0xFF) shl 8) or (input[ip + 1].toInt() and 0xFF)
                    ip += 2
                    ref = op - ofs - MAX_DISTANCE
                }

                if (op + len + 3 > maxOut) return null
                if (ref - 1 < 0) return null

                if (ip < input.size) {
                    ctrl = input[ip++].toInt() and 0xFF
                } else {
                    loop = false
                }

                if (ref == op) {
                    val b = output[ref - 1]
                    repeat(len + 3) { output[op++] = b }
                } else {
                    ref--
                    repeat(len + 3) { output[op++] = output[ref++] }
                }
            } else {
                val count = ctrl + 1
                if (op + count > maxOut || ip + count > input.size) return null
                System.arraycopy(input, ip, output, op, count)
                ip += count
                op += count
                loop = ip < input.size
                if (loop) {
                    ctrl = input[ip++].toInt() and 0xFF
                }
            }
        }
        return output.copyOf(op)
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun hash(data: ByteArray, pos: Int): Int {
        var v = readU16LE(data, pos)
        v = v xor (readU16LE(data, pos + 1) xor (v ushr (16 - HASH_LOG)))
        return v and HASH_MASK
    }
}
