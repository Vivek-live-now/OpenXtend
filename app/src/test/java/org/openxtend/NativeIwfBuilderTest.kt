package org.openxtend.watchface

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.ble.IdoBulkTransferManager
import org.openxtend.ble.IwfFormatKind
import java.nio.charset.StandardCharsets
import java.util.Random

class NativeIwfBuilderTest {

    @Test
    fun fastLzLevel2RoundTripsShortRepetitiveAndIncompressibleData() {
        // 1. Short (< 4 bytes)
        val tiny = byteArrayOf('i'.code.toByte(), 'w'.code.toByte(), 'f'.code.toByte())
        val tinyComp = FastLz.compressLevel2(tiny)
        assertArrayEquals(tiny, FastLz.decompress(tinyComp, 64))

        // 2. Run-length + repetitive JSON/header bytes
        val repeated = ("{\"widget\":\"watch\",\"type\":\"time\",\"w\":240,\"h\":280}").repeat(20)
            .toByteArray(StandardCharsets.UTF_8)
        val repComp = FastLz.compressBlocks(repeated, blockSize = 4096)
        assertTrue(repComp.size < repeated.size / 2)
        assertArrayEquals(repeated, FastLz.decompressBlocks(repComp))

        // 3. Run-length boundaries (A*1000 + B*500 + C*13 + iwf\0) & exact 4096B zeros
        val runs = ("A".repeat(1000) + "B".repeat(500) + "C".repeat(13) + "iwf\u0000")
            .toByteArray(StandardCharsets.ISO_8859_1)
        assertArrayEquals(runs, FastLz.decompressBlocks(FastLz.compressBlocks(runs)))
        val zeros = ByteArray(4096)
        assertArrayEquals(zeros, FastLz.decompressBlocks(FastLz.compressBlocks(zeros)))

        // 4. Long match (> 255 bytes)
        val longMatch = "0123456789ABCDEF".repeat(300).toByteArray(StandardCharsets.US_ASCII)
        assertArrayEquals(longMatch, FastLz.decompressBlocks(FastLz.compressBlocks(longMatch)))

        // 5. Incompressible PRNG data (> 4096 B, exercises two-stage split fallback)
        val rng = Random(42L)
        val randomBytes = ByteArray(5000)
        rng.nextBytes(randomBytes)
        val randComp = FastLz.compressBlocks(randomBytes, blockSize = 4096)
        assertArrayEquals(randomBytes, FastLz.decompressBlocks(randComp))
    }

    @Test
    fun encodeRawImageWritesBigEndianRgb565AndCloudDialMakeAlphaNibbles() {
        // 2x1 opaque image: pure red (F800) + pure blue (001F)
        val opaque = NativeIwfBuilder.encodeRawImage(
            width = 2,
            height = 1,
            argbPixels = intArrayOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt())
        )
        assertEquals(16 + 4, opaque.size)
        assertEquals("RAW\u0000", String(opaque, 0, 4, StandardCharsets.US_ASCII))
        assertEquals(0x85, opaque[8].toInt() and 0xFF)
        assertEquals(0x00, opaque[9].toInt() and 0xFF) // opaque
        assertEquals(0xF8, opaque[16].toInt() and 0xFF) // BE red hi
        assertEquals(0x00, opaque[17].toInt() and 0xFF) // BE red lo
        assertEquals(0x00, opaque[18].toInt() and 0xFF) // BE blue hi
        assertEquals(0x1F, opaque[19].toInt() and 0xFF) // BE blue lo

        // 2x1 translucent image: even alpha=0xF0, odd alpha=0x30 -> packed 0xF3 (high nibble = even!)
        val alphaImg = NativeIwfBuilder.encodeRawImage(
            width = 2,
            height = 1,
            argbPixels = intArrayOf(0xF000FF00.toInt(), 0x30FFFFFF)
        )
        assertEquals(16 + 4 + 1, alphaImg.size)
        assertEquals(0x66, alphaImg[9].toInt() and 0xFF) // MONO4
        assertEquals(4, alphaImg[12].toInt() and 0xFF)   // alpha offset = 2*1*2 = 4
        assertEquals(0xF3, alphaImg[20].toInt() and 0xFF) // CloudDialMake bitmap_tool.c:420
    }

    @Test
    fun buildAnalogBundleProducesValidNativeIwfAndFastLzContainer() {
        val w = 24
        val h = 28
        val bg = IntArray(w * h) { 0xFF05080D.toInt() }
        val prev = IntArray(16 * 18) { 0xFF00E5FF.toInt() }
        val hand = IntArray(4 * 8) { idx -> if (idx % 2 == 0) 0xFFFFFFFF.toInt() else 0x00000000 }

        val bundle = NativeIwfBuilder.buildAnalogBundle(
            baseName = "test206",
            width = w,
            height = h,
            bgArgb = bg,
            previewWidth = 16,
            previewHeight = 18,
            previewArgb = prev,
            hourW = 4, hourH = 8, hourPivotX = 2, hourPivotY = 6, hourArgb = hand,
            minW = 4, minH = 8, minPivotX = 2, minPivotY = 6, minArgb = hand,
            secW = 4, secH = 8, secPivotX = 2, secPivotY = 6, secArgb = hand
        )

        // Uncompressed .iwf validation
        val rawVal = IdoBulkTransferManager.validateIwfContainer(bundle.rawIwf)
        assertEquals(IwfFormatKind.NATIVE_IWF, rawVal.kind)
        assertTrue(rawVal.kind.isHardwareSafe)
        assertEquals(1, rawVal.headerVersion)
        assertEquals(7, rawVal.fileCount)

        // First TOC entry offset must equal 8 + 7*40 = 288 exactly (no gap)
        val tocEnd = 8 + 7 * 40
        val firstOff = readU32LE(bundle.rawIwf, 8 + 32)
        assertEquals(tocEnd, firstOff)

        // Compressed .iwf.lz validation & exact round-trip decompression
        val lzVal = IdoBulkTransferManager.validateIwfContainer(bundle.compressedIwfLz)
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, lzVal.kind)
        assertTrue(lzVal.kind.isHardwareSafe)
        assertArrayEquals(bundle.rawIwf, FastLz.decompressBlocks(bundle.compressedIwfLz))

        // Verify default FastLZ block size is 1024 B (ID206 / A200 compatible)
        assertEquals(1024, FastLz.DEFAULT_BLOCK_SIZE)
        assertTrue(bundle.rawIwf.size > 1024)
        var pos = 0
        var blockCount = 0
        while (pos < bundle.compressedIwfLz.size) {
            val blen = ((bundle.compressedIwfLz[pos].toInt() and 0xFF) shl 24) or
                ((bundle.compressedIwfLz[pos + 1].toInt() and 0xFF) shl 16) or
                ((bundle.compressedIwfLz[pos + 2].toInt() and 0xFF) shl 8) or
                (bundle.compressedIwfLz[pos + 3].toInt() and 0xFF)
            pos += 4
            val decoded = FastLz.decompress(bundle.compressedIwfLz.copyOfRange(pos, pos + blen), 1024)
            assertNotNull(decoded)
            assertTrue(decoded!!.size <= 1024)
            pos += blen
            blockCount++
        }
        assertTrue(blockCount >= 2)
    }

    @Test
    fun buildDigitalBundleProducesValidNativeIwfWithFontAndWeekEntries() {
        val w = 24
        val h = 28
        val bg = IntArray(w * h) { 0xFF000000.toInt() }
        val prev = IntArray(16 * 18) { 0xFF00E5FF.toInt() }
        val glyph = NativeIwfBuilder.encodeRawImage(
            width = 4,
            height = 6,
            argbPixels = IntArray(24) { idx -> if (idx % 2 == 0) 0xFFFFFFFF.toInt() else 0x00FFFFFF }
        )
        val iwfJson = """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"digtest","bkground":"bg.png","item":[{"widget":"custom","type":"hour","x":0,"y":0,"w":8,"h":6,"fgcolor":"0xFF00E5FF","font":"num_big","fontnum":10}]}"""
        val fontJson = """{"item":[{"name":"num_big","bpp":16,"format":"png"}]}"""

        val bundle = NativeIwfBuilder.buildDigitalBundle(
            baseName = "digtest",
            iwfJson = iwfJson,
            fontJson = fontJson,
            width = w,
            height = h,
            bgArgb = bg,
            previewWidth = 16,
            previewHeight = 18,
            previewArgb = prev,
            extraRawEntries = (0..9).map { "num_big_$it" to glyph }
        )

        assertEquals(14, bundle.fileCount) // iwf.json, font.json, bg, preview + 10 digits
        assertEquals(IwfFormatKind.NATIVE_IWF, IdoBulkTransferManager.validateIwfContainer(bundle.rawIwf).kind)
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, IdoBulkTransferManager.validateIwfContainer(bundle.compressedIwfLz).kind)
        assertArrayEquals(bundle.rawIwf, FastLz.decompressBlocks(bundle.compressedIwfLz))
    }

    @Test
    fun suggestUniqueDialNameAvoidsInstalledCollisionsAndHandlesExtensions() {
        val installed = listOf(
            "local_1", "local_2", "local_3", "local_4",
            "custom1.iwf", "neko_peek_1.iwf", "NEKO_PEEK_2.IWF.LZ"
        )
        assertEquals(
            "neko_peek_3.iwf.lz",
            NativeIwfBuilder.suggestUniqueDialName("Neko Peek", installed, ".iwf.lz")
        )
        assertEquals(
            "solar_amber_1.iwf",
            NativeIwfBuilder.suggestUniqueDialName("Solar Amber", installed, ".iwf")
        )
        assertEquals(
            "minimal_1.iwf.lz",
            NativeIwfBuilder.suggestUniqueDialName("Minimal Analog", installed, ".iwf.lz")
        )
        // Truncates single long word cleanly (<= 8 chars stem + _1 + ext)
        assertEquals(
            "superlon_1.iwf.lz",
            NativeIwfBuilder.suggestUniqueDialName("SuperLongDesignerWatchFace", emptyList(), ".iwf.lz")
        )
    }

    @Test
    fun buildDigitalBundleSupportsFullWidgetSetWithFgRenderOff() {
        val bg = IntArray(24 * 28) { 0xFF1E1028.toInt() }
        val prev = IntArray(16 * 18) { 0xFFFFD54F.toInt() }
        val coloredGlyph = NativeIwfBuilder.encodeRawImage(
            width = 4,
            height = 6,
            argbPixels = IntArray(24) { idx ->
                if (idx % 2 == 0) 0xFFFFD54F.toInt() else 0x00000000
            }
        )
        val iwfJson = """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"neko_1","bkground":"bg.png","item":[""" +
            listOf("hour", "min", "second", "apm", "date", "week", "step", "heartrate", "battery", "weather")
                .joinToString(",") { type ->
                    """{"widget":"custom","type":"$type","x":0,"y":0,"w":20,"h":12,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","font":"f_$type","fontnum":2}"""
                } + "]}"
        val fontJson = """{"item":[{"name":"f_hour","bpp":16,"format":"png"}]}"""
        val extras = listOf(
            "num_h_0" to coloredGlyph,
            "num_sec_0" to coloredGlyph,
            "apm_am" to coloredGlyph,
            "apm_pm" to coloredGlyph,
            "num_date_10" to coloredGlyph,
            "week_en_thur" to coloredGlyph,
            "num_hr_0" to coloredGlyph,
            "num_bat_10" to coloredGlyph,
            "num_wx_10" to coloredGlyph
        )
        val bundle = NativeIwfBuilder.buildDigitalBundle(
            baseName = "neko_1",
            iwfJson = iwfJson,
            fontJson = fontJson,
            width = 24,
            height = 28,
            bgArgb = bg,
            previewWidth = 16,
            previewHeight = 18,
            previewArgb = prev,
            extraRawEntries = extras,
            blockSize = 1024
        )
        assertEquals(4 + extras.size, bundle.fileCount)
        assertTrue(iwfJson.contains("\"fgrender\":\"0x0\""))
        assertTrue(iwfJson.contains("\"type\":\"heartrate\""))
        assertTrue(iwfJson.contains("\"type\":\"battery\""))
        assertTrue(iwfJson.contains("\"type\":\"weather\""))
        assertTrue(iwfJson.contains("\"type\":\"second\""))
        assertTrue(iwfJson.contains("\"type\":\"apm\""))
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, IdoBulkTransferManager.validateIwfContainer(bundle.compressedIwfLz).kind)
        assertArrayEquals(bundle.rawIwf, FastLz.decompressBlocks(bundle.compressedIwfLz))
    }

    @Test
    fun describeD1ErrorReportsStorageFullAndChunkBlockHints() {
        val e0e = IdoBulkTransferManager.describeD1Error(0x01, 0x0E)
        assertTrue(e0e.contains("0x0E") && e0e.contains("FULL", ignoreCase = true))
        val e10 = IdoBulkTransferManager.describeD1Error(0x02, 0x10)
        assertTrue(e10.contains("0x10") && e10.contains("1024"))
    }

    @Test
    fun probeD1AnnounceSendsOnlyD101AndNeverDataFrames() = runBlocking {
        val manager = IdoBulkTransferManager()
        val seenD1 = mutableListOf<Int>()
        val (ok, msg) = manager.probeD1Announce(
            payloadSize = 18432,
            fileName = "custom1.iwf.lz",
            compression = 0x02,
            fileType = 0xFF,
            ackTimeoutMs = 1000L,
            writeNormalSuspended = { frame ->
                if (frame[0] == 0xD1.toByte()) {
                    val sub = frame[1].toInt() and 0xFF
                    seenD1.add(sub)
                    if (sub == 0x01) {
                        assertEquals(0xFF, frame[2].toInt() and 0xFF)
                        assertEquals(0x02, frame[7].toInt() and 0xFF)
                        launch { manager.onIncomingD1Ack(byteArrayOf(0xD1.toByte(), 0x01, 0x00)) }
                    }
                }
                true
            }
        )
        assertTrue(ok)
        assertEquals(listOf(0x01), seenD1)
        assertTrue(msg.contains("ACCEPTED"))
        assertFalse(msg.contains("D1 02"))
    }

    private fun readU32LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
    }
}
