package org.openxtend.watchface

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IwfContainerCodecTest {

    @Test
    fun decodeRawImageRoundTripsRgb565With4bppAlphaAndMono4() {
        // 1. RGB565 BE + 4bpp MONO4 alpha
        val argb = intArrayOf(
            0xF0FF0000.toInt(), 0x8000FF00.toInt(),
            0xFF0000FF.toInt(), 0x00FFFFFF
        )
        val raw565 = NativeIwfBuilder.encodeRawImage(2, 2, argb, forceOpaque = false)
        val dec565 = IwfContainerCodec.decodeRawImage(raw565)
        assertNotNull(dec565)
        assertEquals(2, dec565!!.width)
        assertEquals(2, dec565.height)
        assertEquals(0x85, dec565.format)
        assertEquals(0x66, dec565.alphaFormat)
        // Red pixel alpha ~0xF0 (nibble 15 -> 255), green alpha ~0x80 (nibble 8 -> 136), zero alpha -> 0
        assertEquals(255, (dec565.argbPixels[0] ushr 24) and 0xFF)
        assertEquals(255, (dec565.argbPixels[0] ushr 16) and 0xFF)
        assertEquals(136, (dec565.argbPixels[1] ushr 24) and 0xFF)
        assertEquals(255, (dec565.argbPixels[1] ushr 8) and 0xFF)
        assertEquals(255, dec565.argbPixels[2] and 0xFF)
        assertEquals(0, (dec565.argbPixels[3] ushr 24) and 0xFF)

        // 2. MONO4 (format = 102) grayscale round-trip
        val gray = intArrayOf(
            0xFF000000.toInt(), 0xFFF0F0F0.toInt(),
            0xFF808080.toInt(), 0xFFFFFFFF.toInt()
        )
        val rawMono4 = NativeIwfBuilder.encodeMono4Image(2, 2, gray)
        assertEquals(16 + 2, rawMono4.size)
        val decMono4 = IwfContainerCodec.decodeRawImage(rawMono4)
        assertNotNull(decMono4)
        assertEquals(NativeIwfBuilder.FORMAT_MONO4, decMono4!!.format)
        assertEquals(0, decMono4.argbPixels[0] and 0xFF)
        assertEquals(255, decMono4.argbPixels[1] and 0xFF)
        assertEquals(136, decMono4.argbPixels[2] and 0xFF)
        assertEquals(255, decMono4.argbPixels[3] and 0xFF)
    }

    @Test
    fun inspectIwfBinaryHandlesUncompressedFastLzAndSinglePhotoZ() {
        val w = 12
        val h = 14
        val bg = IntArray(w * h) { 0xFF102030.toInt() }
        val prev = IntArray(16 * 18) { 0xFF00E5FF.toInt() }
        val hand = IntArray(4 * 8) { 0xFFFFFFFF.toInt() }
        val bundle = NativeIwfBuilder.buildAnalogBundle(
            baseName = "inspect_test",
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

        val rawInfo = IwfContainerCodec.inspectIwfBinary(bundle.rawIwf)
        assertNotNull(rawInfo)
        assertFalse(rawInfo!!.isCompressedLz)
        assertFalse(rawInfo.isSinglePhotoZ)
        assertEquals("inspect_test", rawInfo.name)
        assertEquals("ID206", rawInfo.deviceId)
        assertEquals(7, rawInfo.fileCount)
        assertEquals(1, rawInfo.widgetSummaries.size)
        assertTrue(rawInfo.widgetSummaries[0].startsWith("watch/time"))
        assertNotNull(rawInfo.previewDecoded)
        assertEquals(16, rawInfo.previewDecoded!!.width)
        assertEquals(18, rawInfo.previewDecoded!!.height)

        val lzInfo = IwfContainerCodec.inspectIwfBinary(bundle.compressedIwfLz)
        assertNotNull(lzInfo)
        assertTrue(lzInfo!!.isCompressedLz)
        assertEquals(rawInfo.rawSize, lzInfo.rawSize)
        assertEquals("inspect_test", lzInfo.name)

        // Single-RAW wallpaper.z
        val photoRaw = NativeIwfBuilder.encodeRawImage(24, 28, IntArray(24 * 28) { 0xFF112233.toInt() }, forceOpaque = true)
        val photoZ = FastLz.compressBlocks(photoRaw, 1024)
        val photoInfo = IwfContainerCodec.inspectIwfBinary(photoZ)
        assertNotNull(photoInfo)
        assertTrue(photoInfo!!.isSinglePhotoZ)
        assertTrue(photoInfo.isCompressedLz)
        assertEquals("wallpaper.z", photoInfo.name)
        assertEquals(24, photoInfo.previewDecoded!!.width)
    }

    @Test
    fun parseProjectZipAndRewriteForId206NormalizesNestedFoldersAndScaling() {
        val fakePng1x1 = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0xF0.toByte(), 0x00, 0x00, 0x00, 0xF0.toByte()
        )
        val iwfJson = """
            {
              "version": 1,
              "clouddialversion": 3,
              "preview": "preview_24bit.png",
              "name": "Blue_Gradient",
              "author": "vortexwatch",
              "description": "IDW18",
              "deviceId": "IDW18",
              "compress": "LZ4",
              "bkground": "bg_24bit.png",
              "item": [
                {"widget": "custom", "type": "time", "x": 24, "y": 30, "w": 180, "h": 48, "font": "num", "fontnum": 11},
                {"widget": "watch", "type": "time", "x": 0, "y": 0, "w": 240, "h": 240, "hour": "h_24bit.png", "hourcenterx": 10, "hourcentery": 100, "houranchorx": 120, "houranchory": 120}
              ]
            }
        """.trimIndent()
        val fontJson = """{"item":[{"name":"num","bpp":4,"format":"png"}]}"""

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, data: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(data)
                    zos.closeEntry()
                }
                put("Blue_Gradient/iwf.json", iwfJson.toByteArray(StandardCharsets.UTF_8))
                put("Blue_Gradient/font.json", fontJson.toByteArray(StandardCharsets.UTF_8))
                put("Blue_Gradient/bg_24bit.png", fakePng1x1)
                put("Blue_Gradient/h_24bit.png", fakePng1x1)
                put("Blue_Gradient/num/0.png", fakePng1x1)
                put("Blue_Gradient/num/1.png", fakePng1x1)
            }
            baos.toByteArray()
        }

        val parsed = IwfContainerCodec.parseProjectZip(zipBytes)
        assertEquals("Blue_Gradient", parsed.projectName)
        assertEquals("IDW18", parsed.sourceDeviceId)
        assertEquals(240, parsed.sourceWidth)
        assertEquals(240, parsed.sourceHeight)
        assertEquals(4, parsed.fontBppByName["num"])
        assertEquals(2, parsed.subFolderImages["num"]?.size)
        assertEquals(2, parsed.widgetSummaries.size)
        assertTrue(parsed.warnings.any { it.contains("240×240") })
        assertTrue(parsed.warnings.any { it.contains("LZ4") })
        assertTrue(parsed.warnings.any { it.contains("_24bit") })

        val rewritten = IwfContainerCodec.rewriteIwfJsonForTarget(
            iwfJsonRaw = parsed.iwfJsonRaw,
            sourceW = parsed.sourceWidth,
            sourceH = parsed.sourceHeight,
            targetW = 240,
            targetH = 280,
            previewFileName = "preview.png",
            adaptCoords = true
        )
        @Suppress("UNCHECKED_CAST")
        val root = IwfContainerCodec.parseJson(rewritten) as Map<String, Any?>
        assertEquals("ID206", root["deviceId"])
        assertEquals("preview.png", root["preview"])
        assertEquals("bg.png", root["bkground"])
        assertNull(root["compress"])

        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as List<Map<String, Any?>>
        val timeItem = items[0]
        assertEquals(35L, (timeItem["y"] as Number).toLong()) // 30 * 280 / 240 = 35
        val watchItem = items[1]
        assertEquals("h.png", watchItem["hour"])
        assertEquals(280L, (watchItem["h"] as Number).toLong())
        assertEquals(140L, (watchItem["houranchory"] as Number).toLong())
        assertEquals(100L, (watchItem["hourcentery"] as Number).toLong()) // handScale = min(1.0, 1.167) = 1.0
    }

    @Test
    fun encodeRawImageSupportsCloudDialPixelFormatsAndProjectValidator() {
        val pixels = intArrayOf(
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
            0xFF0000FF.toInt(), 0x80FFFFFF.toInt()
        )
        // 1. Opaque RGB565 (0x05) — no alpha plane
        val rgb565 = NativeIwfBuilder.encodeRawImage(2, 2, pixels, formatByte = NativeIwfBuilder.FORMAT_RGB565)
        assertEquals(16 + 8, rgb565.size)
        assertEquals(0x05, rgb565[8].toInt() and 0xFF)
        assertEquals(0x00, rgb565[9].toInt() and 0xFF)

        // 2. BGR565 (0x45) — pure red swaps to 0x001F
        val bgr565 = NativeIwfBuilder.encodeRawImage(2, 2, pixels, formatByte = NativeIwfBuilder.FORMAT_BGR565)
        assertEquals(0x45, bgr565[8].toInt() and 0xFF)
        assertEquals(0x00, bgr565[16].toInt() and 0xFF)
        assertEquals(0x1F, bgr565[17].toInt() and 0xFF)

        // 3. RGB222 (0x02) — opaque 1 byte per pixel
        val rgb222 = NativeIwfBuilder.encodeRawImage(2, 2, pixels, formatByte = NativeIwfBuilder.FORMAT_RGB222)
        assertEquals(0x02, rgb222[8].toInt() and 0xFF)
        assertEquals(0x00, rgb222[9].toInt() and 0xFF)
        assertEquals(16 + 4, rgb222.size)

        // 4. ARGB888 (0x88) — 4 bytes per pixel
        val argb888 = NativeIwfBuilder.encodeRawImage(2, 2, pixels, formatByte = NativeIwfBuilder.FORMAT_ARGB888)
        assertEquals(0x88, argb888[8].toInt() and 0xFF)
        assertEquals(16 + 16, argb888.size)

        // 5. Full Cloud-Dial-Studio 29-widget catalog
        assertEquals(29, IwfContainerCodec.CLOUD_DIAL_WIDGETS.size)
        assertTrue(IwfContainerCodec.CLOUD_DIAL_WIDGETS.any { it.key == "meter" })
        assertTrue(IwfContainerCodec.CLOUD_DIAL_WIDGETS.any { it.key == "shortcut" })

        // 6. iwfVersion=2 rewrite (matching witch2.iwf.lz)
        val rawJson = """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"t","bkground":"bg.png","item":[{"widget":"custom","type":"hour","x":250,"y":10,"w":40,"h":20,"font":"missing_font","fontnum":10}]}"""
        val rewrittenV2 = IwfContainerCodec.rewriteIwfJsonForTarget(
            iwfJsonRaw = rawJson,
            sourceW = 240,
            sourceH = 280,
            targetW = 240,
            targetH = 280,
            previewFileName = "preview_2.bmp",
            adaptCoords = true,
            iwfVersion = 2
        )
        @Suppress("UNCHECKED_CAST")
        val v2Obj = IwfContainerCodec.parseJson(rewrittenV2) as Map<String, Any?>
        assertEquals(2L, (v2Obj["version"] as Number).toLong())
        assertEquals("preview_2.bmp", v2Obj["preview"])

        // 7. validateProject catches missing bg (ERROR), out-of-bounds widget (WARN), and missing font folder (WARN)
        val proj = ImportedWatchProject(
            projectName = "val_test",
            sourceDeviceId = "ID206",
            sourceWidth = 240,
            sourceHeight = 280,
            iwfJsonRaw = rawJson,
            iwf1JsonRaw = null,
            fontJsonRaw = """{"item":[]}""",
            rootImages = emptyMap(),
            subFolderImages = emptyMap(),
            fontBppByName = emptyMap(),
            widgetSummaries = listOf("custom/hour"),
            warnings = emptyList()
        )
        val issues = IwfContainerCodec.validateProject(proj, adaptToId206 = false)
        assertTrue(issues.any { it.level == ProjectIssueLevel.ERROR && it.message.contains("bg.png") })
        assertTrue(issues.any { it.level == ProjectIssueLevel.WARN && it.message.contains("canvas", ignoreCase = true) })
        assertTrue(issues.any { it.level == ProjectIssueLevel.WARN && it.message.contains("missing font", ignoreCase = true) })
    }

    @Test
    fun exportProjectToZipRoundTripsFontsAndHitTestAndStudioCatalogsWork() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0xF0.toByte(), 0x00, 0x00, 0x01, 0x18
        )
        val iwfJson = """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"neko_edit","deviceId":"ID206","bkground":"bg.png","item":[""" +
            """{"widget":"watch","type":"time","x":0,"y":0,"w":240,"h":280,"hour":"h.png"},""" +
            """{"widget":"custom","type":"hour","x":40,"y":50,"w":80,"h":40,"font":"num_h","fontnum":10},""" +
            """{"widget":"custom","type":"min","x":90,"y":60,"w":80,"h":40,"font":"num_m","fontnum":10}]}"""
        val fontJson = WatchFaceAssetStudio.upsertFontJsonEntry(null, "num_h", 16)
        val proj = ImportedWatchProject(
            projectName = "neko_edit",
            sourceDeviceId = "ID206",
            sourceWidth = 240,
            sourceHeight = 280,
            iwfJsonRaw = iwfJson,
            iwf1JsonRaw = null,
            fontJsonRaw = fontJson,
            rootImages = mapOf("bg.png" to fakePng),
            subFolderImages = mapOf(
                "num_h" to mapOf("0" to fakePng, "1" to fakePng),
                "num_m" to mapOf("0" to fakePng)
            ),
            fontBppByName = mapOf("num_h" to 16),
            widgetSummaries = emptyList(),
            warnings = emptyList()
        )

        // Round-trip ZIP export -> parseProjectZip preserves subfolder PNG glyphs
        val zipBytes = IwfContainerCodec.exportProjectToZip(proj)
        val reimported = IwfContainerCodec.parseProjectZip(zipBytes)
        assertEquals("neko_edit", reimported.projectName)
        assertEquals(2, reimported.subFolderImages["num_h"]?.size)
        assertEquals(1, reimported.subFolderImages["num_m"]?.size)
        assertEquals(1, reimported.rootImages.size)

        // hitTestWidgetIndex skips full-screen watch layer and selects topmost overlapping digit
        assertEquals(2, IwfContainerCodec.hitTestWidgetIndex(reimported, true, 100f, 70f))
        assertEquals(1, IwfContainerCodec.hitTestWidgetIndex(reimported, true, 50f, 60f))
        assertEquals(-1, IwfContainerCodec.hitTestWidgetIndex(reimported, true, 230f, 270f))

        // Verify Studio catalogs (v3.4.0 Clean Studio)
        assertEquals(18, StudioFontStyle.entries.size)
        assertEquals(12, AnalogDialStyle.entries.size)
        assertEquals(12, AnalogHandStyle.entries.size)
        assertEquals(6, BgPatternStyle.entries.size)
        assertEquals(14, StickerShape.entries.size)

        // Verify orphaned font folder & unused root image pruning (fixes 238KB bloat!)
        val bloated = reimported.copy(
            rootImages = reimported.rootImages + ("unused_old.png" to fakePng),
            subFolderImages = reimported.subFolderImages + ("orphan_font_1" to mapOf("0" to fakePng)),
            fontBppByName = reimported.fontBppByName + ("orphan_font_1" to 16)
        )
        assertEquals(1 to 1, WatchFaceAssetStudio.countUnusedAssets(bloated))
        val pruned = WatchFaceAssetStudio.pruneUnusedAssets(bloated)
        assertEquals(0 to 0, WatchFaceAssetStudio.countUnusedAssets(pruned))
        assertFalse(pruned.subFolderImages.containsKey("orphan_font_1"))
        assertFalse(pruned.rootImages.containsKey("unused_old.png"))
        assertTrue(IwfContainerCodec.estimateCompiledLzBytes(pruned, true) > 0)
        assertEquals(11, StudioTemplates.TEMPLATES.size)
        assertEquals(8, org.openxtend.data.HealthHistoryRepository.DEFAULT_SHORTCUTS.size)

        // Verify active kcal calculation excludes resting BMR (0 steps = 0 kcal, not 603!)
        assertEquals(0, org.openxtend.data.estimateActiveCalories(0, 68))
        assertEquals(0, org.openxtend.data.estimateActiveCalories(-5, 68))
        assertTrue(org.openxtend.data.estimateActiveCalories(5000, 70) in 190..210)
    }
}
