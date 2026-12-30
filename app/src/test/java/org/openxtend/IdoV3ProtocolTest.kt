package org.openxtend.ble

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdoV3ProtocolTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun v3FuncTableMatchesLiveCaptureByteForByte() {
        val frame = IdoV3Protocol.buildGetFuncTableV3(seq = 0x0002)
        val expected = hex("33 DA AD DA AD 01 0B 00 1A 00 02 00 5F F9")
        assertArrayEquals(expected, frame)
    }

    @Test
    fun v3DialListRequestMatchesLiveCaptureByteForByte() {
        val frame = IdoV3Protocol.buildGetDialList(seq = 0x0200)
        val expected = hex("33 DA AD DA AD 01 0B 00 06 00 00 02 EA EB")
        assertArrayEquals(expected, frame)
    }

    @Test
    fun v3SetDialMatchesLiveCaptureByteForByte() {
        val frame = IdoV3Protocol.buildSetDial(seq = 0x0300, fileName = "local_3", operate = IdoV3Protocol.DIAL_OPERATE_SET)
        val expectedHex = "33 DA AD DA AD 01 2A 00 08 00 00 03 01 " +
            "6C6F63616C5F33" +
            "00".repeat(23) +
            "87 5B"
        assertArrayEquals(hex(expectedHex), frame)
    }

    @Test
    fun parseDialListReplyMatchesLiveCapture() {
        val rx = hex(
            "33 DA AD DA AD 01 36 00 06 00 00 02 " +
                "01 03 00 01 00 1C 01 " +
                "01 07 00 00 00 6C6F63616C5F31 " +
                "01 07 00 00 00 6C6F63616C5F32 " +
                "01 07 00 00 00 6C6F63616C5F33 " +
                "18 0E"
        )
        val parsed = IdoV3Protocol.parseFrame(rx)
        assertNotNull(parsed)
        assertTrue(parsed!!.crcValid)
        val list = IdoV3Protocol.parseDialListPayload(parsed.payload)
        assertNotNull(list)
        assertEquals(1, list!!.version)
        assertEquals(3, list.availableCount)
        assertEquals(256L, list.fileMaxSize)
        assertEquals(listOf("local_1", "local_2", "local_3"), list.dials.map { it.name })
        assertTrue(list.dials[0].isActiveReported)
        assertFalse(list.dials[1].isActiveReported)
    }

    @Test
    fun parseSetDialReplyReadsErrCodeAtByteZero() {
        val rx = hex(
            "33 DA AD DA AD 01 2B 00 08 00 00 03 00 01 " +
                "6C6F63616C5F33" +
                "00".repeat(23) +
                "CD 15"
        )
        val frame = IdoV3Protocol.parseFrame(rx)
        assertNotNull(frame)
        assertTrue(frame!!.crcValid)
        val result = IdoV3Protocol.parseSetDialPayload(frame.payload)
        assertNotNull(result)
        assertTrue(result!!.isSuccess)
        assertEquals(0, result.errCode)
        assertEquals(1, result.operate)
        assertEquals("local_3", result.fileName)
    }

    @Test
    fun reassemblerHandlesMultiChunkV3Notification() {
        val full = IdoV3Protocol.buildSetDial(seq = 0x0300, fileName = "local_3", operate = 1)
        val chunk1 = full.copyOfRange(0, 20)
        val chunk2Body = full.copyOfRange(20, full.size)
        val chunk2 = byteArrayOf(0x33) + chunk2Body

        val reassembler = IdoV3Protocol.FrameReassembler()
        assertEquals(null, reassembler.accept(chunk1))
        val done = reassembler.accept(chunk2)
        assertNotNull(done)
        assertTrue(done!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_SET_DIAL, done.cmd)
        assertEquals(0x0300, done.seq)
    }

    @Test
    fun iwfValidatorDistinguishesNativeFromSynthetic() {
        val synthetic = byteArrayOf('I'.code.toByte(), 'W'.code.toByte(), 'F'.code.toByte(), '1'.code.toByte(), 0, 0, 0, 0)
        assertEquals(IwfFormatKind.SYNTHETIC_IWF1, IdoBulkTransferManager.validateIwfContainer(synthetic).kind)

        val native = byteArrayOf('i'.code.toByte(), 'w'.code.toByte(), 'f'.code.toByte(), 0, 1, 0, 26, 0)
        val res = IdoBulkTransferManager.validateIwfContainer(native)
        assertEquals(IwfFormatKind.NATIVE_IWF, res.kind)
        assertTrue(res.kind.isHardwareSafe)
        assertEquals(1, res.headerVersion)
        assertEquals(26, res.fileCount)

        val prefixed = byteArrayOf(0x00, 0x00, 0x01, 0x8D.toByte(), 0x27) + native
        val resPref = IdoBulkTransferManager.validateIwfContainer(prefixed)
        assertEquals(IwfFormatKind.NATIVE_IWF_PREFIXED, resPref.kind)
        assertTrue(resPref.kind.isHardwareSafe)
        assertEquals(5, resPref.magicOffset)
    }

    @Test
    fun flashFileVerifiesD1AcksAndSucceedsOnlyOnD10300() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(134 * 10) { (it % 251).toByte() }
        var dataSent = 0

        val ok = manager.flashFile(
            data = payload,
            fileName = "test.iwf",
            targetSlot = "local_2",
            chunkSize = 134,
            batchSize = 10,
            paceDelayMs = 0L,
            ackTimeoutMs = 1000L,
            writeNormalSuspended = { frame ->
                if (frame[0] == 0xD1.toByte()) {
                    when (frame[1].toInt() and 0xFF) {
                        0x01 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x01, 0x00)) }
                        0x05 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x05, 0x00)) }
                        0x02 -> {
                            dataSent++
                            if (dataSent == 10) {
                                launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x02, 0x00, 0, 0, 0, 0, 0, 0, 0, 0)) }
                            }
                        }
                        0x03 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x03, 0x00)) }
                    }
                }
                true
            }
        )

        assertTrue(ok)
        assertEquals(TransferState.COMPLETE, manager.transferState.value.state)
        assertTrue(manager.transferState.value.verifiedByWatch)
        assertEquals("local_2", manager.transferState.value.targetSlot)
    }

    @Test
    fun flashFileFailsWhenWatchRejectsD102With09() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(134 * 10) { 0x11 }
        var dataSent = 0

        val ok = manager.flashFile(
            data = payload,
            fileName = "bad.iwf",
            targetSlot = "local_1",
            chunkSize = 134,
            batchSize = 10,
            paceDelayMs = 0L,
            ackTimeoutMs = 1000L,
            writeNormalSuspended = { frame ->
                if (frame[0] == 0xD1.toByte()) {
                    when (frame[1].toInt() and 0xFF) {
                        0x01 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x01, 0x00)) }
                        0x05 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x05, 0x00)) }
                        0x02 -> {
                            dataSent++
                            if (dataSent == 10) {
                                launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x02, 0x09, 0, 0, 0, 0)) }
                            }
                        }
                    }
                }
                true
            }
        )

        assertFalse(ok)
        assertEquals(TransferState.ERROR, manager.transferState.value.state)
        assertFalse(manager.transferState.value.verifiedByWatch)
        assertTrue(manager.transferState.value.statusMessage.contains("0x09"))
    }

    @Test
    fun flashFileFailsWhenWatchReturnsBadChecksumD1030B() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(134 * 10) { 0x22 }
        var dataSent = 0

        val ok = manager.flashFile(
            data = payload,
            fileName = "sum.iwf",
            targetSlot = "local_3",
            chunkSize = 134,
            batchSize = 10,
            paceDelayMs = 0L,
            ackTimeoutMs = 1000L,
            writeNormalSuspended = { frame ->
                if (frame[0] == 0xD1.toByte()) {
                    when (frame[1].toInt() and 0xFF) {
                        0x01 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x01, 0x00)) }
                        0x05 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x05, 0x00)) }
                        0x02 -> {
                            dataSent++
                            if (dataSent == 10) {
                                launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x02, 0x00)) }
                            }
                        }
                        0x03 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x03, 0x0B)) }
                    }
                }
                true
            }
        )

        assertFalse(ok)
        assertEquals(TransferState.ERROR, manager.transferState.value.state)
        assertFalse(manager.transferState.value.verifiedByWatch)
        assertTrue(manager.transferState.value.statusMessage.contains("0x0B"))
    }

    @Test
    fun safeChunkSizeRespectsF0TxLimit() {
        assertEquals(134, IdoBulkTransferManager.safeChunkSizeForMtu(140))
        assertEquals(129, IdoBulkTransferManager.safeChunkSizeForMtu(140, f0TxMax = 132))
        assertEquals(134, IdoBulkTransferManager.safeChunkSizeForMtu(247, f0TxMax = 180))
    }

    @Test
    fun flashFileSupportsOptionalD108AndReports0ERejection() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(64) { 0x01 }
        val seenSubCmds = mutableListOf<Int>()

        val ok = manager.flashFile(
            data = payload,
            fileName = "face.iwf",
            targetSlot = "7264watch51.iwf",
            chunkSize = 129,
            sendSetFileInfo = true,
            paceDelayMs = 0L,
            ackTimeoutMs = 1000L,
            writeNormalSuspended = { frame ->
                if (frame[0] == 0xD1.toByte()) {
                    val sub = frame[1].toInt() and 0xFF
                    seenSubCmds.add(sub)
                    when (sub) {
                        0x08 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x08, 0x00)) }
                        0x01 -> launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x01, 0x0E)) }
                    }
                }
                true
            }
        )

        assertFalse(ok)
        assertEquals(listOf(0x08, 0x01), seenSubCmds)
        assertEquals(TransferState.ERROR, manager.transferState.value.state)
        assertTrue(manager.transferState.value.statusMessage.contains("0x0E"))
    }

    @Test
    fun parseBoatXtendRealDialListCaptureWith7Faces() {
        val payload = hex(
            "01 07 00 00 00 58 02 " +
                "01 07 00 00 00 6C 6F 63 61 6C 5F 31 " +
                "01 07 00 00 00 6C 6F 63 61 6C 5F 32 " +
                "01 07 00 00 00 6C 6F 63 61 6C 5F 33 " +
                "01 07 00 00 00 6C 6F 63 61 6C 5F 34 " +
                "01 19 00 00 00 4D 65 63 68 61 6E 69 63 61 6C 20 72 65 76 6F 6C 75 74 69 6F 6E 2E 69 77 66 " +
                "01 0F 00 00 00 37 32 36 34 77 61 74 63 68 35 31 2E 69 77 66 " +
                "01 0B 00 00 00 77 61 6C 6C 70 61 70 65 72 2E 7A"
        )
        val list = IdoV3Protocol.parseDialListPayload(payload)
        assertNotNull(list)
        assertEquals(1, list!!.version)
        assertEquals(7, list.availableCount)
        assertEquals(600L, list.fileMaxSize)
        assertEquals(
            listOf(
                "local_1", "local_2", "local_3", "local_4",
                "Mechanical revolution.iwf", "7264watch51.iwf", "wallpaper.z"
            ),
            list.dials.map { it.name }
        )
    }
}
