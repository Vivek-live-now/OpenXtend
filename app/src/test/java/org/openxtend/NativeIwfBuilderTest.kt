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

    @Test
    fun previewDimensionsAndExtendedWidgetsCompileCleanly() {
        assertEquals(168, NativeIwfBuilder.PREVIEW_WIDTH)
        assertEquals(196, NativeIwfBuilder.PREVIEW_HEIGHT)

        val photoPreset = presetConfig(WatchFacePreset.PHOTO_STUDIO)
        assertEquals(WatchFaceStyle.PHOTO_WALLPAPER, photoPreset.style)
        assertEquals(2, photoPreset.photoPosition)
        assertTrue(WatchFaceWidget.STEPS in photoPreset.enabledWidgets)

        val nekoPreset = presetConfig(WatchFacePreset.NEKO_PEEK)
        assertTrue(WatchFaceWidget.CALORIES in nekoPreset.enabledWidgets)
        assertFalse(nekoPreset.animateArtwork)

        val saiyanPreset = presetConfig(WatchFacePreset.SAIYAN_POWER)
        assertEquals(WatchFaceStyle.SAIYAN_AURA, saiyanPreset.style)
        assertFalse(saiyanPreset.animateArtwork)
        assertEquals(7, saiyanPreset.enabledWidgets.size)

        val mochiPreset = presetConfig(WatchFacePreset.BEAM_PLUSHIE)
        assertEquals(WatchFaceStyle.KAWAII_BEAM, mochiPreset.style)
        assertTrue(WatchFaceWidget.HEART_RATE in mochiPreset.enabledWidgets)

        val bg = IntArray(24 * 28) { 0xFF0A0A14.toInt() }
        val prev = IntArray(NativeIwfBuilder.PREVIEW_WIDTH * NativeIwfBuilder.PREVIEW_HEIGHT) { 0xFFFFD54F.toInt() }
        val glyph = NativeIwfBuilder.encodeRawImage(
            width = 4,
            height = 6,
            argbPixels = IntArray(24) { 0xFFFFFFFF.toInt() }
        )
        val catFrame = NativeIwfBuilder.encodeRawImage(
            width = 8,
            height = 4,
            argbPixels = IntArray(32) { 0xFFFF8A80.toInt() }
        )
        val iwfJson = """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"wallpaper.z","bkground":"bg.png","item":[""" +
            """{"widget":"custom","type":"calorie","x":0,"y":0,"w":20,"h":12,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","font":"f_cal","fontnum":10},""" +
            """{"widget":"custom","type":"distance","x":0,"y":12,"w":20,"h":12,"metricinch":1,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","font":"f_dist","fontnum":11},""" +
            """{"widget":"custom","type":"progressbar","typebar":"step","x":0,"y":24,"w":20,"h":6,"fgcolor":"0xFFFFD54F","bgcolor":"0xFF333333"},""" +
            """{"widget":"custom","type":"anima","x":4,"y":4,"w":8,"h":4,"time":550,"count":4,"anima":["cat_0","cat_1","cat_2","cat_3"]}""" +
            """]}"""
        val bundle = NativeIwfBuilder.buildDigitalBundle(
            baseName = "wallpaper.z",
            iwfJson = iwfJson,
            fontJson = """{"item":[{"name":"f_cal","bpp":16,"format":"png"}]}""",
            width = 24,
            height = 28,
            bgArgb = bg,
            previewWidth = NativeIwfBuilder.PREVIEW_WIDTH,
            previewHeight = NativeIwfBuilder.PREVIEW_HEIGHT,
            previewArgb = prev,
            extraRawEntries = listOf(
                "cat_0" to catFrame,
                "cat_1" to catFrame,
                "cat_2" to catFrame,
                "cat_3" to catFrame,
                "num_cal_0" to glyph
            ),
            blockSize = 1024
        )
        assertEquals(9, bundle.fileCount)
        assertTrue(iwfJson.contains("\"type\":\"calorie\""))
        assertTrue(iwfJson.contains("\"type\":\"distance\""))
        assertTrue(iwfJson.contains("\"type\":\"progressbar\""))
        assertTrue(iwfJson.contains("\"type\":\"anima\""))

        // Verify preview.png entry in TOC has exact 168x196 RAW header (ID206 70% switcher preview)
        val count = (bundle.rawIwf[6].toInt() and 0xFF) or ((bundle.rawIwf[7].toInt() and 0xFF) shl 8)
        var previewOffset = -1
        for (i in 0 until count) {
            val entryOff = 8 + i * 40
            val nameBytes = bundle.rawIwf.copyOfRange(entryOff, entryOff + 30)
            val zeroIdx = nameBytes.indexOf(0)
            val entryName = String(nameBytes, 0, if (zeroIdx >= 0) zeroIdx else 30, StandardCharsets.US_ASCII)
            if (entryName == "preview.png") {
                previewOffset = readU32LE(bundle.rawIwf, entryOff + 32)
            }
        }
        assertTrue("preview.png entry missing from TOC", previewOffset > 0)
        assertEquals('R'.code.toByte(), bundle.rawIwf[previewOffset])
        assertEquals('A'.code.toByte(), bundle.rawIwf[previewOffset + 1])
        assertEquals('W'.code.toByte(), bundle.rawIwf[previewOffset + 2])
        val pw = (bundle.rawIwf[previewOffset + 4].toInt() and 0xFF) or ((bundle.rawIwf[previewOffset + 5].toInt() and 0xFF) shl 8)
        val ph = (bundle.rawIwf[previewOffset + 6].toInt() and 0xFF) or ((bundle.rawIwf[previewOffset + 7].toInt() and 0xFF) shl 8)
        assertEquals(168, pw)
        assertEquals(196, ph)
        assertEquals(IwfFormatKind.NATIVE_IWF_FASTLZ, IdoBulkTransferManager.validateIwfContainer(bundle.compressedIwfLz).kind)
    }

    @Test
    fun singleRawPhotoWallpaperZFormatAndPreviewBmpAndSaiyanPresetDefaults() {
        assertEquals(168, NativeIwfBuilder.PREVIEW_WIDTH)
        assertEquals(196, NativeIwfBuilder.PREVIEW_HEIGHT)
        val saiyan = presetConfigs().first { it.preset == WatchFacePreset.SAIYAN_POWER }
        assertFalse(saiyan.animateArtwork)

        // Single RAW\0 240x280 opaque image compressed with 1024 B FastLZ matches makePhoto::makeFile (wallpaper.z)
        val pixels = IntArray(240 * 280) { i -> 0xFF000000.toInt() or ((i * 13) and 0xFFFFFF) }
        val raw = NativeIwfBuilder.encodeRawImage(240, 280, pixels, forceOpaque = true)
        assertEquals(16 + 240 * 280 * 2, raw.size)
        val lz = FastLz.compressBlocks(raw, 1024)
        assertArrayEquals(raw, FastLz.decompressBlocks(lz))
        val wpBundle = NativeIwfBundle(
            baseName = "wallpaper",
            rawIwf = raw,
            compressedIwfLz = lz,
            width = 240,
            height = 280,
            fileCount = 1
        )
        assertEquals("wallpaper.z", wpBundle.lzFileName)
        assertEquals("wallpaper.raw", wpBundle.iwfFileName)

        // Custom preview.bmp filename + 156x182 size in digital TOC
        val bmpBundle = NativeIwfBuilder.buildDigitalBundle(
            baseName = "bmpprev",
            iwfJson = """{"version":1,"clouddialversion":3,"preview":"preview.bmp","name":"bmpprev","bkground":"bg.png","item":[]}""",
            fontJson = """{"item":[]}""",
            width = 24,
            height = 28,
            bgArgb = IntArray(24 * 28) { 0xFF000000.toInt() },
            previewWidth = 156,
            previewHeight = 182,
            previewFileName = "preview.bmp",
            previewArgb = IntArray(156 * 182) { 0xFF123456.toInt() },
            extraRawEntries = emptyList()
        )
        val count = (bmpBundle.rawIwf[6].toInt() and 0xFF) or ((bmpBundle.rawIwf[7].toInt() and 0xFF) shl 8)
        var foundPreviewBmp = false
        for (i in 0 until count) {
            val entryOff = 8 + i * 40
            val nameBytes = bmpBundle.rawIwf.copyOfRange(entryOff, entryOff + 30)
            val zeroIdx = nameBytes.indexOf(0)
            val entryName = String(nameBytes, 0, if (zeroIdx >= 0) zeroIdx else 30, StandardCharsets.US_ASCII)
            if (entryName == "preview.bmp") {
                foundPreviewBmp = true
                val off = readU32LE(bmpBundle.rawIwf, entryOff + 32)
                assertEquals(156, (bmpBundle.rawIwf[off + 4].toInt() and 0xFF) or ((bmpBundle.rawIwf[off + 5].toInt() and 0xFF) shl 8))
                assertEquals(182, (bmpBundle.rawIwf[off + 6].toInt() and 0xFF) or ((bmpBundle.rawIwf[off + 7].toInt() and 0xFF) shl 8))
            }
        }
        assertTrue(foundPreviewBmp)
    }

    private fun readU32LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
    }
}
