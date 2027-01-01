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
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, resPref.kind)
        assertTrue(resPref.kind.isHardwareSafe)
        assertEquals(5, resPref.magicOffset)
    }

    @Test
    fun flashFileVerifiesD1AcksAndSucceedsOnlyOnD10300() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(134 * 10) { (it % 251).toByte() }
        val expectedSum = IdoBulkTransferManager.computeAdditiveChecksum(payload)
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
                                val off = payload.size
                                val ack = byteArrayOf(
                                    0xD1.toByte(), 0x02, 0x00,
                                    (expectedSum and 0xFFL).toByte(),
                                    ((expectedSum shr 8) and 0xFFL).toByte(),
                                    ((expectedSum shr 16) and 0xFFL).toByte(),
                                    ((expectedSum shr 24) and 0xFFL).toByte(),
                                    (off and 0xFF).toByte(),
                                    ((off shr 8) and 0xFF).toByte(),
                                    ((off shr 16) and 0xFF).toByte(),
                                    ((off shr 24) and 0xFF).toByte()
                                )
                                launch { manager.onIncomingD1Ack(ack) }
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

    @Test
    fun parseV3HealthSyncHrAndStressRealCapturesWithoutCrc() {
        // Real HR (type=0x03) capture from VeryFit btsnoop healthdata_toggles.json pkt#1362 (63 B, len=0x3E, NO CRC)
        val hrWire = hex(
            "33 DA AD DA AD 01 3E 00 04 00 66 00 " +
                "00 03 01 01 01 04 00 1D 00 08 00 00 00 00 " +
                "EA 07 03 07 4B 1F 01 00 01 40 " +
                "64 00 00 78 00 00 8C 00 00 A0 00 00 B4 00 00 " +
                "08 00 00 00 " +
                "FF 00 E9 55 FF 00 3C 4E"
        )
        val hrFrame = IdoV3Protocol.parseFrame(hrWire)
        assertNotNull(hrFrame)
        assertEquals(IdoV3Protocol.CMD_HEALTH_SYNC, hrFrame!!.cmd)
        assertTrue(hrFrame.crcValid)
        val hrParsed = IdoV3Protocol.parseHealthSyncPayload(hrFrame.payload)
        assertNotNull(hrParsed)
        assertEquals(IdoV3Protocol.HEALTH_TYPE_HR, hrParsed!!.dataType)
        assertEquals(2026, hrParsed.year)
        assertEquals(3, hrParsed.month)
        assertEquals(7, hrParsed.day)
        assertEquals(2, hrParsed.sampleCount) // skips bpm=0 overflow spacers
        assertEquals(78, hrParsed.latestValue) // 0x4E = 78

        // Real Stress (type=0x02) capture from sync_pressure_d7_2026-06-22.txt (41 B, len=0x28, NO CRC)
        val stressWire = hex(
            "33 DA AD DA AD 01 28 00 04 00 D7 00 " +
                "00 02 01 04 00 01 00 0D 00 02 00 00 00 00 " +
                "EA 07 06 16 A9 03 00 00 00 02 00 00 00 " +
                "0A 10"
        )
        val stressFrame = IdoV3Protocol.parseFrame(stressWire)
        assertNotNull(stressFrame)
        val stressParsed = IdoV3Protocol.parseHealthSyncPayload(stressFrame!!.payload)
        assertNotNull(stressParsed)
        assertEquals(IdoV3Protocol.HEALTH_TYPE_STRESS, stressParsed!!.dataType)
        assertEquals(16, stressParsed.latestValue) // 0x10 = 16 (Relax)

        // Verify TX START frame CRC16 matches verified sync_example.txt SpO2 START
        val spo2Start = IdoV3Protocol.buildHealthSyncRequest(0x0030, IdoV3Protocol.HEALTH_OPERATE_START, IdoV3Protocol.HEALTH_TYPE_SPO2)
        assertEquals(
            hex("33 DA AD DA AD 01 10 00 04 00 30 00 00 01 01 00 00 D5 E1").toList(),
            spo2Start.toList()
        )

        // Real boAt Xtend (ID206, fw 15) live SpO2 capture (2026-12-30, 11:16 AM, 97% SpO2!)
        val realSpo2Wire = hex(
            "33 DA AD DA AD 01 28 00 04 00 26 00 " +
                "00 01 01 00 00 01 00 0D 00 02 00 00 00 00 " +
                "EA 07 0C 1E A4 02 00 00 01 02 00 00 00 " +
                "00 61"
        )
        val realSpo2Frame = IdoV3Protocol.parseFrame(realSpo2Wire)
        assertNotNull(realSpo2Frame)
        val realSpo2Parsed = IdoV3Protocol.parseHealthSyncPayload(realSpo2Frame!!.payload)
        assertNotNull(realSpo2Parsed)
        assertEquals(IdoV3Protocol.HEALTH_TYPE_SPO2, realSpo2Parsed!!.dataType)
        assertEquals(2026, realSpo2Parsed.year)
        assertEquals(12, realSpo2Parsed.month)
        assertEquals(30, realSpo2Parsed.day)
        assertEquals(97, realSpo2Parsed.latestValue) // 0x61 = 97%
        assertEquals(1, realSpo2Parsed.sampleCount)
    }

    @Test
    fun validateFastLzPrefixedIwfContainer() {
        // Real A200 wire prefix: 00 00 01 8D (397 B BE) + FastLZ lvl-2 byte 0x27 + "iwf\0" v1, 26 files
        val lz = hex("00 00 01 8D 27 69 77 66 00 01 00 1A 00 00 00 00")
        val res = IdoBulkTransferManager.validateIwfContainer(lz)
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, res.kind)
        assertTrue(res.kind.isHardwareSafe)
        assertEquals(1, res.headerVersion)
        assertEquals(26, res.fileCount)
    }

    @Test
    fun flashFileFailsOnBatchChecksumMismatch() = runBlocking {
        val manager = IdoBulkTransferManager()
        val payload = ByteArray(1340) { 0x05 }
        var dataSent = 0
        val ok = manager.flashFile(
            data = payload,
            fileName = "badsum.iwf",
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
                                // Send wrong running sum (0xDEADBEEF) & matching offset 1340
                                launch {
                                    manager.onIncomingD1Ack(
                                        hex("D1 02 00 EF BE AD DE 3C 05 00 00")
                                    )
                                }
                            }
                        }
                    }
                }
                true
            }
        )
        assertFalse(ok)
        assertEquals(TransferState.ERROR, manager.transferState.value.state)
        assertTrue(manager.transferState.value.statusMessage.contains("mismatch"))
    }

    @Test
    fun buildVoiceReplyTxtMatchesProtocolCWireFormat() {
        val frame = IdoV3Protocol.buildVoiceReplyTxt(
            seq = 0x0025,
            title = "Gemini",
            text = "It is 3:30 PM.",
            version = 2,
            flagIsContinue = false
        )
        val parsed = IdoV3Protocol.parseFrame(frame)
        assertNotNull(parsed)
        assertTrue(parsed!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_VOICE_REPLY_TXT, parsed.cmd)
        assertEquals(0x0025, parsed.seq)
        // len field must be frame.size - 3
        val lenField = (frame[6].toInt() and 0xFF) or ((frame[7].toInt() and 0xFF) shl 8)
        assertEquals(frame.size - 3, lenField)

        val p = parsed.payload
        assertEquals(2, p[0].toInt() and 0xFF) // version
        assertEquals(0, p[1].toInt() and 0xFF) // flag_is_continue = 0 (stop)
        assertEquals(6, p[2].toInt() and 0xFF) // "Gemini"
        val textLen = (p[3].toInt() and 0xFF) or ((p[4].toInt() and 0xFF) shl 8)
        assertEquals(14, textLen) // "It is 3:30 PM."
        assertEquals("Gemini", String(p, 5, 6, Charsets.UTF_8))
        assertEquals("It is 3:30 PM.", String(p, 11, 14, Charsets.UTF_8))
        assertEquals(25, p.size)

        // Verify reply parser (confirmed live on boAt Xtend fw 15: 0x01 == is_success)
        val okAck = IdoV3Protocol.parseVoiceReplyTxtPayload(byteArrayOf(0x01))
        assertNotNull(okAck)
        assertTrue(okAck!!.isSuccess)
        assertEquals(1, okAck.statusCode)
        val errAck = IdoV3Protocol.parseVoiceReplyTxtPayload(byteArrayOf(0x00))
        assertNotNull(errAck)
        assertFalse(errAck!!.isSuccess)
        assertEquals(0, errAck.statusCode)
    }

    @Test
    fun buildVoiceReplyTxtCapsUtf8SafelyAndChunksForBoatXtendMtu() {
        // 300-char UTF-8 text forces multi-chunk TX on boAt Xtend (mtu=140, f0TxMax=132 -> 132B pkt max)
        val longText = "President of India is Droupadi Murmu. ".repeat(10)
        val multibyteTitle = "AI " + "😀".repeat(12) // > 31 bytes; must cut cleanly on codepoint boundary
        val frame = IdoV3Protocol.buildVoiceReplyTxt(
            seq = 0x0042,
            title = multibyteTitle,
            text = longText,
            flagIsContinue = true
        )
        val parsedDirect = IdoV3Protocol.parseFrame(frame)
        assertNotNull(parsedDirect)
        assertTrue(parsedDirect!!.crcValid)
        assertEquals(1, parsedDirect.payload[1].toInt() and 0xFF)
        val titleLen = parsedDirect.payload[2].toInt() and 0xFF
        assertTrue(titleLen <= IdoV3Protocol.MAX_VOICE_REPLY_TITLE_BYTES)
        // "AI " (3 B) + 7 * 4-byte emoji = 31 B exact
        assertEquals(31, titleLen)

        val chunks = IdoV3Protocol.splitFrameForTx(frame, mtu = 140, f0TxMax = 132)
        assertTrue(chunks.size >= 3)
        chunks.forEach { pkt ->
            assertEquals(0x33.toByte(), pkt[0])
            assertTrue(pkt.size <= 132)
        }

        // Round-trip reassembly must match original logical frame & CRC
        val reassembler = IdoV3Protocol.FrameReassembler()
        var reassembled: V3Frame? = null
        for (pkt in chunks) {
            reassembled = reassembler.accept(pkt) ?: reassembled
        }
        assertNotNull(reassembled)
        assertTrue(reassembled!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_VOICE_REPLY_TXT, reassembled.cmd)
        assertEquals(0x0042, reassembled.seq)
        assertArrayEquals(parsedDirect.payload, reassembled.payload)
    }

    @Test
    fun v3DeleteDialEncodesOperate2AndParsesSuccess() {
        val frame = IdoV3Protocol.buildSetDial(
            seq = 0x0077,
            fileName = "custom1.iwf",
            operate = IdoV3Protocol.DIAL_OPERATE_DELETE
        )
        val parsedReq = IdoV3Protocol.parseFrame(frame)
        assertNotNull(parsedReq)
        assertTrue(parsedReq!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_SET_DIAL, parsedReq.cmd)
        assertEquals(2, parsedReq.payload[0].toInt() and 0xFF)
        assertEquals("custom1.iwf", String(parsedReq.payload, 1, 11, Charsets.US_ASCII))

        val replyPayload = ByteArray(32)
        replyPayload[0] = 0x00 // err_code = 0 (success)
        replyPayload[1] = 0x02 // operate echo = delete
        "custom1.iwf".toByteArray(Charsets.US_ASCII).copyInto(replyPayload, 2)
        val reply = IdoV3Protocol.parseSetDialPayload(replyPayload)
        assertNotNull(reply)
        assertTrue(reply!!.isSuccess)
        assertEquals(IdoV3Protocol.DIAL_OPERATE_DELETE, reply.operate)
        assertEquals("custom1.iwf", reply.fileName)
    }

    @Test
    fun splitFrameForTxMatchesRealBoatXtend135ByteFrameSplit() {
        // 135-byte logical frame splits into 132B (0x33 + 131B) + 4B (0x33 + 3B), matching live 0x0006 RX
        val synthetic = ByteArray(135) { if (it == 0) 0x33 else (it and 0xFF).toByte() }
        val chunks = IdoV3Protocol.splitFrameForTx(synthetic, mtu = 140, f0TxMax = 132)
        assertEquals(2, chunks.size)
        assertEquals(132, chunks[0].size)
        assertEquals(4, chunks[1].size)
        assertEquals(0x33.toByte(), chunks[1][0])
    }

    @Test
    fun v3WallpaperDialStyle0x0032AndScreenInfo0x0007RoundTrip() {
        val frame = IdoV3Protocol.buildSetWallpaperDialStyle(
            seq = 0x0055,
            operate = 1,
            location = 2,
            hideType = 0,
            timeColor = 0x00E5FF,
            widgetType = 1,
            widgetIconColor = 0xFFD54F,
            widgetNumColor = 0xFFFFFF
        )
        val parsed = IdoV3Protocol.parseFrame(frame)
        assertNotNull(parsed)
        assertTrue(parsed!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_SET_WALLPAPER_DIAL, parsed.cmd)
        assertEquals(26, parsed.payload.size)
        assertEquals(1, parsed.payload[0].toInt() and 0xFF) // operate
        assertEquals(2, parsed.payload[1].toInt() and 0xFF) // location
        assertEquals(0xFF, parsed.payload[3].toInt() and 0xFF)
        assertEquals(0xE5, parsed.payload[4].toInt() and 0xFF)
        assertEquals(0x00, parsed.payload[5].toInt() and 0xFF)
        assertEquals(1, parsed.payload[7].toInt() and 0xFF) // widgetType

        val replyBytes = ByteArray(17)
        replyBytes[0] = 0x00 // err_code = 0
        replyBytes[1] = 0x01
        replyBytes[2] = 0x02
        replyBytes[4] = 0xFF.toByte()
        replyBytes[5] = 0xE5.toByte()
        replyBytes[8] = 0x01
        val reply = IdoV3Protocol.parseSetWallpaperDialPayload(replyBytes)
        assertNotNull(reply)
        assertTrue(reply!!.isSuccess)
        assertEquals(2, reply.location)
        assertEquals(0x00E5FF, reply.timeColor)

        // 20-byte v10 Screen Info (0x0007)
        val v10 = ByteArray(20)
        v10[0] = 0x01
        "id206".toByteArray(Charsets.US_ASCII).copyInto(v10, 1)
        v10[11] = 240.toByte(); v10[12] = 0x00
        v10[13] = 0x18; v10[14] = 0x01 // 280
        v10[15] = 0x85.toByte()
        v10[16] = 0x64; v10[17] = 0x00 // 100
        v10[18] = 0x00; v10[19] = 0x04 // 1024
        val parsedV10 = IdoV3Protocol.parseScreenInfoPayload(v10)
        assertNotNull(parsedV10)
        assertTrue(parsedV10!!.isV10)
        assertEquals("id206", parsedV10.familyName)
        assertEquals(240, parsedV10.width)
        assertEquals(280, parsedV10.height)
        assertEquals(0x85, parsedV10.format)
        assertEquals(1024, parsedV10.blockSize)
    }

    @Test
    fun buildAndParseV3AlarmsMatchOfficialCaptures() {
        // Exact TX capture from d3nd3/toobur-veryfit-research/packetdumps/logcat/get_alarm.txt
        val getWire = IdoV3Protocol.buildGetAlarms(seq = 0x0124, flag = 0)
        assertArrayEquals(hex("33 DA AD DA AD 01 0C 00 0F 00 24 01 00 28 18"), getWire)

        // Exact TX capture from set_alarms_and_sports.txt (seq=0x005E, 356 B incl. leading 0x33, CRC=7D C2)
        val setWire = IdoV3Protocol.buildSetAlarms(
            seq = 0x005E,
            alarms = listOf(
                WatchAlarmItem(id = 1, active = true, enabled = true, hour = 3, minute = 5, repeatDaysMask = 0x40), // 0x81 = ON + Sun
                WatchAlarmItem(id = 2, active = true, enabled = true, hour = 3, minute = 5, repeatDaysMask = 0x01), // 0x03 = ON + Mon
                WatchAlarmItem(id = 3, active = true, enabled = true, hour = 3, minute = 5, repeatDaysMask = 0x41)  // 0x83 = ON + Mon+Sun
            )
        )
        assertEquals(356, setWire.size)
        assertEquals(0x7D, setWire[setWire.size - 2].toInt() and 0xFF)
        assertEquals(0xC2, setWire[setWire.size - 1].toInt() and 0xFF)

        val chunks = IdoV3Protocol.splitFrameForTx(setWire, mtu = 140, f0TxMax = 132)
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it[0] == IdoV3Protocol.START_BYTE })

        val frame = IdoV3Protocol.parseFrame(setWire)
        assertNotNull(frame)
        assertTrue(frame!!.crcValid)
        assertEquals(IdoV3Protocol.CMD_SET_ALARMS, frame.cmd)

        val parsed = IdoV3Protocol.parseGetAlarmsPayload(frame.payload)
        assertNotNull(parsed)
        assertEquals(10, parsed!!.count)
        assertTrue(parsed.items[0].active)
        assertTrue(parsed.items[0].enabled)
        assertEquals(3, parsed.items[0].hour)
        assertEquals(5, parsed.items[0].minute)
        assertEquals(0x40, parsed.items[0].repeatDaysMask)
        assertFalse(parsed.items[3].active)

        // Round-trip name UTF-8 encoding
        val named = IdoV3Protocol.buildSetAlarms(
            seq = 0x0060,
            alarms = listOf(WatchAlarmItem(id = 1, active = true, enabled = true, hour = 16, minute = 44, name = "Wake up"))
        )
        val parsedNamed = IdoV3Protocol.parseGetAlarmsPayload(IdoV3Protocol.parseFrame(named)!!.payload)!!
        assertEquals("Wake up", parsedNamed.items[0].name)
        assertEquals(16, parsedNamed.items[0].hour)
        assertEquals(44, parsedNamed.items[0].minute)
        assertTrue(parsedNamed.items[0].enabled)
        assertEquals(0x00, parsedNamed.items[0].repeatDaysMask)

        assertTrue(IdoV3Protocol.parseSetAlarmsPayload(byteArrayOf(0x00))!!.isSuccess)
        assertFalse(IdoV3Protocol.parseSetAlarmsPayload(byteArrayOf(0x01))!!.isSuccess)
    }
}
