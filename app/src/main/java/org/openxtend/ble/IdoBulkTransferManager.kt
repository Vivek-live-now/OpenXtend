package org.openxtend.ble

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

enum class TransferState {
    IDLE,
    PREPARING,
    TRANSFERRING,
    VERIFYING,
    COMPLETE,
    ERROR
}

enum class IwfFormatKind(val label: String, val isHardwareSafe: Boolean) {
    NATIVE_IWF("Native iwf\\0 container", true),
    NATIVE_IWF_FASTLZ("FastLZ .iwf.lz container (4B BE + level-2)", true),
    NATIVE_IWF_PREFIXED("Prefixed iwf\\0 container (+5B hdr)", true),
    SYNTHETIC_IWF1("Experimental IWF1 preview (NOT firmware-native)", false),
    UNKNOWN("Unknown binary (missing iwf\\0 magic)", false)
}

data class IwfValidationResult(
    val kind: IwfFormatKind,
    val headerVersion: Int = 0,
    val fileCount: Int = 0,
    val magicOffset: Int = -1,
    val summary: String
)

data class BulkTransferState(
    val state: TransferState = TransferState.IDLE,
    val progress: Float = 0f,
    val bytesSent: Int = 0,
    val totalBytes: Int = 0,
    val statusMessage: String = "",
    val fileName: String = "",
    val targetSlot: String = "",
    val verifiedByWatch: Boolean = false,
    val lastAckHex: String = ""
)

/**
 * Watch-face / file transfer manager implementing the verified ACK-driven iDO `0xD1` protocol.
 *
 * Per live VeryFit/iDO captures (`d3nd3/toobur-veryfit-research/DIAL.md`), `0xD1` transfers run
 * on the NORMAL pipe (`0x0AF6` write / `0x0AF7` notify), NOT the bulk characteristic (`0x0AF1`):
 *  - Conn-param prelude: `03 35 00...`, `03 35 01...`, `02 F0`
 *  - Announce: `D1 01 FF <size:u32 LE> <compression:u8> <name>`  -> ACK `D1 01 <status>` (`00` = OK)
 *  - Start:    `D1 05 0A` (`batch_size = 10` frames per ACK)     -> ACK `D1 05 <status>` (`00` = OK)
 *  - Data:     `D1 02 00 <payload <= 134 B>`                     -> ACK `D1 02 <status> <sum:u32 LE> <offset:u32 LE>`
 *  - Finish:   `D1 03 <additive_byte_sum:u32 LE>`                -> ACK `D1 03 <status>` (`00` = OK, `0B` = bad sum)
 */
class IdoBulkTransferManager {

    companion object {
        const val DEFAULT_CHUNK_SIZE = 134
        const val DEFAULT_BATCH_SIZE = 10
        const val CMD_D1 = 0xD1.toByte()
        const val SUB_ANNOUNCE = 0x01.toByte()
        const val SUB_DATA = 0x02.toByte()
        const val SUB_FINISH = 0x03.toByte()
        const val SUB_START = 0x05.toByte()
        const val SUB_SET_FILE_INFO = 0x08.toByte()

        private val NATIVE_MAGIC = byteArrayOf('i'.code.toByte(), 'w'.code.toByte(), 'f'.code.toByte(), 0x00)
        private val SYNTHETIC_MAGIC = byteArrayOf('I'.code.toByte(), 'W'.code.toByte(), 'F'.code.toByte(), '1'.code.toByte())

        /**
         * Validate whether [data] looks like a native firmware `iwf\0` dial container.
         * Real captures either start directly with `iwf\0` (offset 0) or carry a 5-byte prefix
         * before `iwf\0` (offset 5, as observed on A200 wire captures).
         */
        fun validateIwfContainer(data: ByteArray): IwfValidationResult {
            if (data.size < 8) {
                return IwfValidationResult(
                    kind = IwfFormatKind.UNKNOWN,
                    summary = "File too small (${data.size} B) — missing iwf\\0 header"
                )
            }
            if (matchesAt(data, 0, SYNTHETIC_MAGIC)) {
                return IwfValidationResult(
                    kind = IwfFormatKind.SYNTHETIC_IWF1,
                    magicOffset = 0,
                    summary = "Experimental IWF1 preview container (${data.size} B) — firmware requires native iwf\\0"
                )
            }
            if (matchesAt(data, 0, NATIVE_MAGIC)) {
                val ver = readU16LE(data, 4)
                val count = readU16LE(data, 6)
                val tocEnd = 8L + count.toLong() * 40L
                val tocNote = if (tocEnd > data.size) " (TRUNCATED TOC!)" else ""
                return IwfValidationResult(
                    kind = IwfFormatKind.NATIVE_IWF,
                    headerVersion = ver,
                    fileCount = count,
                    magicOffset = 0,
                    summary = "Native iwf\\0 v$ver • $count assets • ${data.size} B$tocNote"
                )
            }
            if (data.size >= 13 && matchesAt(data, 5, NATIVE_MAGIC)) {
                val ver = readU16LE(data, 9)
                val count = readU16LE(data, 11)
                val b4 = data[4].toInt() and 0xFF
                val beChunkLen = ((data[0].toLong() and 0xFFL) shl 24) or
                    ((data[1].toLong() and 0xFFL) shl 16) or
                    ((data[2].toLong() and 0xFFL) shl 8) or
                    (data[3].toLong() and 0xFFL)
                // FastLZ level-2 block: 4B BE chunk length + control byte (0x20..0x3F) + literal "iwf\0"
                val isFastLz = beChunkLen in 12L..65536L && (b4 in 0x20..0x3F)
                return if (isFastLz) {
                    IwfValidationResult(
                        kind = IwfFormatKind.NATIVE_IWF_FASTLZ,
                        headerVersion = ver,
                        fileCount = count,
                        magicOffset = 5,
                        summary = "FastLZ .iwf.lz (blk=${beChunkLen}B) v$ver • $count assets • ${data.size} B"
                    )
                } else {
                    IwfValidationResult(
                        kind = IwfFormatKind.NATIVE_IWF_PREFIXED,
                        headerVersion = ver,
                        fileCount = count,
                        magicOffset = 5,
                        summary = "Prefixed native iwf\\0 v$ver • $count assets • ${data.size} B"
                    )
                }
            }
            val headHex = data.take(8).joinToString(" ") { "%02X".format(it) }
            return IwfValidationResult(
                kind = IwfFormatKind.UNKNOWN,
                summary = "Unknown format (head: $headHex) — expected iwf\\0 magic at offset 0 or 5"
            )
        }

        /**
         * Plain additive byte sum (unsigned 32-bit) used by iDO `D1 03` finish verification.
         */
        fun computeAdditiveChecksum(data: ByteArray): Long {
            var sum = 0L
            for (b in data) {
                sum = (sum + (b.toInt() and 0xFF)) and 0xFFFFFFFFL
            }
            return sum
        }

        /**
         * Computes a safe `D1 02 00` payload chunk size from negotiated ATT MTU and optional
         * `02 F0` reported watch TX buffer size.
         *
         * Verified on live hardware:
         * - Toobur A200: `02 F0` tx=`137` -> `137 - 3 = 134` B max `D1 02 00` payload
         * - boAt Xtend (ID206): `02 F0` tx=`132` (`0x84`) -> `132 - 3 = 129` B max payload
         */
        fun safeChunkSizeForMtu(mtu: Int, f0TxMax: Int = 0): Int {
            val fromMtu = if (mtu <= 23) 16 else (mtu - 6).coerceIn(16, DEFAULT_CHUNK_SIZE)
            return if (f0TxMax > 3) {
                minOf(fromMtu, (f0TxMax - 3).coerceIn(16, DEFAULT_CHUNK_SIZE))
            } else {
                fromMtu
            }
        }

        fun buildConnParamPrelude(): List<ByteArray> = listOf(
            byteArrayOf(0x03, 0x35, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
            byteArrayOf(0x03, 0x35, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
            byteArrayOf(0x02, 0xF0.toByte())
        )

        /**
         * Optional `D1 08` (`SET_FILE_INFO` / `support_send_original_size_D1_08`) frame used by
         * some iDO firmwares before `D1 01` to declare the uncompressed file size.
         */
        fun buildSetFileInfoFrame(
            originalSize: Int,
            fileName: String,
            compression: Int = 0x02
        ): ByteArray {
            val safeName = fileName.take(24).toByteArray(StandardCharsets.UTF_8)
            val out = ByteArrayOutputStream(8 + safeName.size)
            out.write(CMD_D1.toInt())
            out.write(SUB_SET_FILE_INFO.toInt())
            out.write(0xFF)
            writeInt32LE(out, originalSize)
            out.write(compression and 0xFF)
            out.write(safeName)
            return out.toByteArray()
        }

        fun buildAnnounceFrame(
            totalSize: Int,
            fileName: String,
            compression: Int = 0x02,
            fileType: Int = 0xFF
        ): ByteArray {
            val safeName = fileName.take(24).toByteArray(StandardCharsets.UTF_8)
            val out = ByteArrayOutputStream(8 + safeName.size)
            out.write(CMD_D1.toInt())
            out.write(SUB_ANNOUNCE.toInt())
            out.write(fileType and 0xFF)
            writeInt32LE(out, totalSize)
            out.write(compression and 0xFF)
            out.write(safeName)
            return out.toByteArray()
        }

        fun buildStartFrame(batchSize: Int = DEFAULT_BATCH_SIZE): ByteArray =
            byteArrayOf(CMD_D1, SUB_START, (batchSize and 0xFF).toByte())

        fun buildFinishFrame(checksum: Long): ByteArray {
            val out = ByteArrayOutputStream(6)
            out.write(CMD_D1.toInt())
            out.write(SUB_FINISH.toInt())
            writeInt32LE(out, (checksum and 0xFFFFFFFFL).toInt())
            return out.toByteArray()
        }

        /**
         * Pure-Kotlin helper that builds the full verified D1 transfer frame sequence.
         * Returns: [announceFrame, startFrame, dataFrame0, ..., dataFrameN-1, finishFrame].
         */
        fun buildTransferFrames(
            payload: ByteArray,
            chunkSize: Int = DEFAULT_CHUNK_SIZE,
            fileName: String = "watchface.iwf",
            compression: Int = 0x02,
            fileType: Int = 0xFF
        ): List<ByteArray> {
            val safeChunk = chunkSize.coerceIn(16, 240)
            val checksum = computeAdditiveChecksum(payload)
            val frames = mutableListOf<ByteArray>()

            frames.add(buildAnnounceFrame(payload.size, fileName, compression, fileType))
            frames.add(buildStartFrame(DEFAULT_BATCH_SIZE))

            var offset = 0
            while (offset < payload.size) {
                val len = (payload.size - offset).coerceAtMost(safeChunk)
                val frame = ByteArray(3 + len)
                frame[0] = CMD_D1
                frame[1] = SUB_DATA
                frame[2] = 0x00
                System.arraycopy(payload, offset, frame, 3, len)
                frames.add(frame)
                offset += len
            }

            frames.add(buildFinishFrame(checksum))
            return frames
        }

        fun describeD1Error(subCmd: Int, status: Int): String = when {
            status == 0x00 -> "OK"
            subCmd == 0x01 && status == 0x0E -> "Rejected (0x0E = ERROR_CODE_NULL — watch-face storage may be FULL; delete a face on the watch or check name/type)"
            subCmd == 0x02 && status == 0x09 -> "Rejected (0x09: ERROR_CODE_INVALID_LENGTH / invalid container or slot)"
            subCmd == 0x02 && status == 0x10 -> "Rejected (0x10: chunk/block rejected — ensure 1024 B FastLZ blocks, valid iwf\\0, & free slot)"
            subCmd == 0x03 && status == 0x0B -> "Rejected (0x0B: ERROR_CODE_INVALID_DATA / checksum mismatch)"
            else -> "Error status 0x${"%02X".format(status)}"
        }

        private fun matchesAt(data: ByteArray, offset: Int, pattern: ByteArray): Boolean {
            if (offset < 0 || offset + pattern.size > data.size) return false
            for (i in pattern.indices) {
                if (data[offset + i] != pattern[i]) return false
            }
            return true
        }

        private fun readU16LE(data: ByteArray, offset: Int): Int {
            return (data[offset].toInt() and 0xFF) or
                ((data[offset + 1].toInt() and 0xFF) shl 8)
        }

        private fun readU32LE(data: ByteArray, offset: Int): Long {
            return (data[offset].toLong() and 0xFFL) or
                ((data[offset + 1].toLong() and 0xFFL) shl 8) or
                ((data[offset + 2].toLong() and 0xFFL) shl 16) or
                ((data[offset + 3].toLong() and 0xFFL) shl 24)
        }

        private fun writeInt32LE(out: ByteArrayOutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }
    }

    private val _transferState = MutableStateFlow(BulkTransferState())
    val transferState: StateFlow<BulkTransferState> = _transferState.asStateFlow()

    private var ackChannel: Channel<ByteArray>? = null

    @Volatile
    private var cancelled = false

    @Volatile
    private var lastAckHex: String = ""

    fun cancel() {
        cancelled = true
    }

    fun reset() {
        cancelled = true
        ackChannel?.close()
        ackChannel = null
        lastAckHex = ""
        _transferState.value = BulkTransferState()
    }

    /**
     * Feed incoming `0xD1` notifications received on `0x0AF7` during an active transfer.
     */
    fun onIncomingD1Ack(frame: ByteArray) {
        if (frame.size < 2 || frame[0] != CMD_D1) return
        lastAckHex = frame.take(20).joinToString(" ") { "%02X".format(it) }
        ackChannel?.trySend(frame.copyOf())
    }

    /**
     * Safe `D1 01` handshake-only probe: sends ONLY the `03 35` conn-param prelude, `02 F0`,
     * and `D1 01 <fileType> <size:u32 LE> <compression> <fileName>`, then STOPS immediately.
     *
     * NEVER sends `D1 05`, `D1 02`, or `D1 03` — safe for diagnosing `D1 01 0E` on hardware
     * without risking an interrupted flash / boot-loop.
     */
    suspend fun probeD1Announce(
        payloadSize: Int,
        fileName: String,
        compression: Int = 0x02,
        fileType: Int = 0xFF,
        writeNormalSuspended: suspend (ByteArray) -> Boolean,
        ackTimeoutMs: Long = 3500L
    ): Pair<Boolean, String> {
        if (ackChannel != null) {
            return false to "Another D1 session is already active"
        }
        cancelled = false
        lastAckHex = ""
        val channel = Channel<ByteArray>(capacity = Channel.BUFFERED)
        ackChannel = channel
        val announce = buildAnnounceFrame(payloadSize, fileName, compression, fileType)
        val txHex = announce.joinToString(" ") { "%02X".format(it) }
        return try {
            for (prelude in buildConnParamPrelude()) {
                checkCancelled()
                writeNormalSuspended(prelude)
                delay(40)
            }
            while (channel.tryReceive().isSuccess) { /* discard */ }

            if (!writeNormalSuspended(announce)) {
                return false to "TX failed on 0x0AF6: $txHex"
            }
            val ack = awaitAck(channel, expectedSubCmd = 0x01, timeoutMs = ackTimeoutMs)
            if (ack == null) {
                return false to "No D1 01 ACK (timeout) | TX: $txHex"
            }
            val status = ack.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
            val ok = (status == 0x00)
            val msg = if (ok) {
                "D1 01 ACCEPTED (00)! type=0x${"%02X".format(fileType)} comp=0x${"%02X".format(compression)} name=$fileName | TX: $txHex | RX: $lastAckHex"
            } else {
                "D1 01 rejected: ${describeD1Error(0x01, status)} | TX: $txHex | RX: $lastAckHex"
            }
            _transferState.value = BulkTransferState(
                state = if (ok) TransferState.IDLE else TransferState.ERROR,
                statusMessage = msg,
                fileName = fileName,
                lastAckHex = lastAckHex
            )
            ok to msg
        } catch (_: CancellationException) {
            false to "Probe cancelled"
        } finally {
            if (ackChannel === channel) ackChannel = null
            channel.close()
        }
    }

    /**
     * Transfers a watch-face payload via serialized writes on `0x0AF6` and STRICTLY verifies
     * every `0xD1` ACK on `0x0AF7` before advancing or reporting [TransferState.COMPLETE].
     *
     * Returns `true` ONLY when the watch explicitly returned `D1 03 00`.
     */
    suspend fun flashFile(
        data: ByteArray,
        writeNormalSuspended: suspend (ByteArray) -> Boolean,
        fileName: String = "watchface.iwf",
        targetSlot: String = "",
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        paceDelayMs: Long = 10L,
        ackTimeoutMs: Long = 4000L,
        sendSetFileInfo: Boolean = false,
        compression: Int = 0x02,
        fileType: Int = 0xFF
    ): Boolean {
        if (ackChannel != null) {
            fail("Another D1 transfer is already in progress", fileName, targetSlot, 0, data.size)
            return false
        }
        cancelled = false
        lastAckHex = ""

        if (data.isEmpty()) {
            fail("Selected file is empty", fileName, targetSlot, 0, 0)
            return false
        }

        val safeBatch = batchSize.coerceIn(1, 32)
        val frames = buildTransferFrames(
            payload = data,
            chunkSize = chunkSize,
            fileName = fileName,
            compression = compression,
            fileType = fileType
        )
        val dataFrameCount = (frames.size - 3).coerceAtLeast(0)
        val checksum = computeAdditiveChecksum(data)
        val channel = Channel<ByteArray>(capacity = Channel.BUFFERED)
        ackChannel = channel

        val slotNote = if (targetSlot.isNotBlank()) " → $targetSlot" else ""
        _transferState.value = BulkTransferState(
            state = TransferState.PREPARING,
            progress = 0f,
            bytesSent = 0,
            totalBytes = data.size,
            statusMessage = "Sending 03 35 prelude & D1 01 announce$slotNote...",
            fileName = fileName,
            targetSlot = targetSlot
        )

        try {
            // 1. Send connection parameter prelude + MTU query
            for (prelude in buildConnParamPrelude()) {
                checkCancelled()
                writeNormalSuspended(prelude)
                delay(40)
            }

            // Drain any stale D1 frames before announce
            while (channel.tryReceive().isSuccess) { /* discard */ }

            // 1b. Optional D1 08 SET_FILE_INFO (when watch advertises support_send_original_size_D1_08)
            if (sendSetFileInfo) {
                checkCancelled()
                val infoFrame = buildSetFileInfoFrame(data.size, fileName, compression = compression)
                if (!writeNormalSuspended(infoFrame)) {
                    fail("Failed writing D1 08 file info on 0x0AF6", fileName, targetSlot, 0, data.size)
                    return false
                }
                val infoAck = awaitAck(channel, expectedSubCmd = 0x08, timeoutMs = ackTimeoutMs)
                if (infoAck == null) {
                    fail("No D1 08 ACK from watch on 0x0AF7 (timeout)", fileName, targetSlot, 0, data.size)
                    return false
                }
                val infoStatus = infoAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
                if (infoStatus != 0x00) {
                    fail("D1 08 rejected: ${describeD1Error(0x08, infoStatus)} [$lastAckHex]", fileName, targetSlot, 0, data.size)
                    return false
                }
            }

            // 2. D1 Announce frame + wait for D1 01 00
            checkCancelled()
            if (!writeNormalSuspended(frames[0])) {
                fail("Failed writing D1 01 announce on 0x0AF6", fileName, targetSlot, 0, data.size)
                return false
            }
            val announceAck = awaitAck(channel, expectedSubCmd = 0x01, timeoutMs = ackTimeoutMs)
            if (announceAck == null) {
                fail("No D1 01 ACK from watch on 0x0AF7 (timeout)", fileName, targetSlot, 0, data.size)
                return false
            }
            val announceStatus = announceAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
            if (announceStatus != 0x00) {
                fail("D1 01 rejected: ${describeD1Error(0x01, announceStatus)} [$lastAckHex]", fileName, targetSlot, 0, data.size)
                return false
            }

            // 3. D1 Start frame (batch_size) + wait for D1 05 00
            checkCancelled()
            if (!writeNormalSuspended(buildStartFrame(safeBatch))) {
                fail("Failed writing D1 05 start on 0x0AF6", fileName, targetSlot, 0, data.size)
                return false
            }
            val startAck = awaitAck(channel, expectedSubCmd = 0x05, timeoutMs = ackTimeoutMs)
            if (startAck == null) {
                fail("No D1 05 ACK from watch on 0x0AF7 (timeout)", fileName, targetSlot, 0, data.size)
                return false
            }
            val startStatus = startAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
            if (startStatus != 0x00) {
                fail("D1 05 rejected: ${describeD1Error(0x05, startStatus)} [$lastAckHex]", fileName, targetSlot, 0, data.size)
                return false
            }

            // 4. Sequenced D1 Data frames with batch ACK verification
            var bytesSent = 0
            var runningSum = 0L
            var framesInBatch = 0
            var ackedBatches = 0

            for (i in 0 until dataFrameCount) {
                checkCancelled()
                val frame = frames[2 + i]
                if (!writeNormalSuspended(frame)) {
                    fail("Failed writing chunk ${i + 1}/$dataFrameCount on 0x0AF6", fileName, targetSlot, bytesSent, data.size)
                    return false
                }
                for (b in 3 until frame.size) {
                    runningSum = (runningSum + (frame[b].toInt() and 0xFF)) and 0xFFFFFFFFL
                }
                bytesSent += (frame.size - 3)
                framesInBatch++

                val progress = (bytesSent.toFloat() / data.size.toFloat()).coerceIn(0f, 1f)
                _transferState.value = BulkTransferState(
                    state = TransferState.TRANSFERRING,
                    progress = progress,
                    bytesSent = bytesSent,
                    totalBytes = data.size,
                    statusMessage = "Chunk ${i + 1}/$dataFrameCount ($ackedBatches ACKs OK)$slotNote",
                    fileName = fileName,
                    targetSlot = targetSlot,
                    lastAckHex = lastAckHex
                )

                val isFullBatch = (framesInBatch >= safeBatch)
                val isFinalFrame = (i == dataFrameCount - 1)
                if (isFullBatch) {
                    val dataAck = awaitAck(channel, expectedSubCmd = 0x02, timeoutMs = ackTimeoutMs)
                    if (dataAck == null) {
                        fail("No D1 02 ACK after chunk ${i + 1}/$dataFrameCount (timeout)", fileName, targetSlot, bytesSent, data.size)
                        return false
                    }
                    val status = dataAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
                    if (status != 0x00) {
                        fail("Watch rejected chunk ${i + 1}: ${describeD1Error(0x02, status)} [$lastAckHex]", fileName, targetSlot, bytesSent, data.size)
                        return false
                    }
                    // Verify running sum & cumulative bytes when present in 11-byte format
                    if (dataAck.size >= 11) {
                        val ackSum = readU32LE(dataAck, 3)
                        val ackOffset = readU32LE(dataAck, 7)
                        if (ackSum != runningSum || ackOffset != bytesSent.toLong()) {
                            fail(
                                "Batch checksum/offset mismatch at chunk ${i + 1}: " +
                                    "watch(sum=0x${ackSum.toString(16)}, off=$ackOffset) != " +
                                    "local(sum=0x${runningSum.toString(16)}, off=$bytesSent) [$lastAckHex]",
                                fileName,
                                targetSlot,
                                bytesSent,
                                data.size
                            )
                            return false
                        }
                    }
                    ackedBatches++
                    framesInBatch = 0
                } else if (isFinalFrame) {
                    // Drain any final partial-batch ACK if firmware sends one quickly
                    val trailingAck = awaitAck(channel, expectedSubCmd = 0x02, timeoutMs = 400L)
                    if (trailingAck != null) {
                        val status = trailingAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0x00
                        if (status != 0x00) {
                            fail("Watch rejected final chunk: ${describeD1Error(0x02, status)} [$lastAckHex]", fileName, targetSlot, bytesSent, data.size)
                            return false
                        }
                        ackedBatches++
                    }
                } else if (paceDelayMs > 0L) {
                    delay(paceDelayMs)
                }
            }

            // 5. D1 Finish frame with additive byte sum + MANDATORY D1 03 00 verification
            checkCancelled()
            _transferState.value = _transferState.value.copy(
                state = TransferState.VERIFYING,
                progress = 1f,
                statusMessage = "Waiting for D1 03 ACK (sum=0x${checksum.toString(16).uppercase()})...",
                lastAckHex = lastAckHex
            )
            if (!writeNormalSuspended(frames.last())) {
                fail("Failed writing D1 03 finish frame on 0x0AF6", fileName, targetSlot, bytesSent, data.size)
                return false
            }

            val finishAck = awaitAck(channel, expectedSubCmd = 0x03, timeoutMs = ackTimeoutMs)
            if (finishAck == null) {
                fail("Unconfirmed: no D1 03 ACK from watch (timeout). Face may NOT be installed.", fileName, targetSlot, bytesSent, data.size)
                return false
            }
            val finishStatus = finishAck.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
            if (finishStatus != 0x00) {
                fail("Install FAILED: D1 03 ${describeD1Error(0x03, finishStatus)} [$lastAckHex]", fileName, targetSlot, bytesSent, data.size)
                return false
            }

            _transferState.value = BulkTransferState(
                state = TransferState.COMPLETE,
                progress = 1f,
                bytesSent = data.size,
                totalBytes = data.size,
                statusMessage = "VERIFIED (D1 03 00) • $ackedBatches batch ACKs • sum=0x${checksum.toString(16).uppercase()}$slotNote",
                fileName = fileName,
                targetSlot = targetSlot,
                verifiedByWatch = true,
                lastAckHex = lastAckHex
            )
            return true
        } catch (_: CancellationException) {
            fail("Transfer cancelled by user", fileName, targetSlot, _transferState.value.bytesSent, data.size)
            return false
        } catch (e: Exception) {
            fail("Transfer error: ${e.message ?: "unknown"}", fileName, targetSlot, _transferState.value.bytesSent, data.size)
            return false
        } finally {
            if (ackChannel === channel) {
                ackChannel = null
            }
            channel.close()
        }
    }

    private suspend fun awaitAck(
        channel: Channel<ByteArray>,
        expectedSubCmd: Int,
        timeoutMs: Long
    ): ByteArray? {
        return withTimeoutOrNull(timeoutMs) {
            while (true) {
                val frame = channel.receive()
                if (frame.size >= 2 && (frame[1].toInt() and 0xFF) == expectedSubCmd) {
                    return@withTimeoutOrNull frame
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    }

    private fun checkCancelled() {
        if (cancelled) throw CancellationException("Cancelled")
    }

    private fun fail(message: String, fileName: String, targetSlot: String, sent: Int, total: Int) {
        _transferState.value = BulkTransferState(
            state = TransferState.ERROR,
            progress = if (total > 0) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f,
            bytesSent = sent,
            totalBytes = total,
            statusMessage = message,
            fileName = fileName,
            targetSlot = targetSlot,
            verifiedByWatch = false,
            lastAckHex = lastAckHex
        )
    }
}
