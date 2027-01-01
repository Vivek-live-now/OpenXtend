package org.openxtend.watchface

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

data class IwfTocEntry(
    val name: String,
    val offset: Int,
    val length: Int,
    val data: ByteArray
)

data class DecodedRawImage(
    val width: Int,
    val height: Int,
    val format: Int,
    val alphaFormat: Int,
    val argbPixels: IntArray
) {
    fun toBitmap(): Bitmap =
        Bitmap.createBitmap(argbPixels, width, height, Bitmap.Config.ARGB_8888)
}

data class UnpackedIwf(
    val rawBytes: ByteArray,
    val isCompressedLz: Boolean,
    val isSinglePhotoZ: Boolean,
    val version: Int,
    val entries: List<IwfTocEntry>
)

data class InspectedIwfBinary(
    val isCompressedLz: Boolean,
    val isSinglePhotoZ: Boolean,
    val rawSize: Int,
    val compressedSize: Int,
    val version: Int,
    val fileCount: Int,
    val name: String,
    val deviceId: String,
    val author: String,
    val previewFileName: String,
    val bkgroundFileName: String,
    val widgetSummaries: List<String>,
    val entries: List<IwfTocEntry>,
    val iwfJson: String?,
    val fontJson: String?,
    val warnings: List<String>,
    val previewDecoded: DecodedRawImage?,
    val bgDecoded: DecodedRawImage?
) {
    fun previewBitmap(): Bitmap? =
        previewDecoded?.toBitmap()
            ?: entries.firstOrNull { it.name.equals(previewFileName, ignoreCase = true) }
                ?.let { IwfContainerCodec.decodeEntryToBitmap(it.data) }

    fun bgBitmap(): Bitmap? =
        bgDecoded?.toBitmap()
            ?: entries.firstOrNull { it.name.equals(bkgroundFileName, ignoreCase = true) }
                ?.let { IwfContainerCodec.decodeEntryToBitmap(it.data) }
}

data class ImportedWatchProject(
    val projectName: String,
    val sourceDeviceId: String,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val iwfJsonRaw: String,
    val iwf1JsonRaw: String?,
    val fontJsonRaw: String?,
    val rootImages: Map<String, ByteArray>,
    val subFolderImages: Map<String, Map<String, ByteArray>>,
    val fontBppByName: Map<String, Int>,
    val widgetSummaries: List<String>,
    val warnings: List<String>
)

enum class ProjectIssueLevel { OK, WARN, ERROR }

data class ProjectIssue(val level: ProjectIssueLevel, val message: String)

data class CloudDialWidgetTemplate(
    val category: String,
    val key: String,
    val label: String,
    val needsFont: Boolean,
    val defaultItem: (font: String, fontNum: Int) -> LinkedHashMap<String, Any?>
)

/**
 * Pure-Kotlin + Android codec implementing the `CloudDialMake` `.iwf` / `.iwf.lz` unpacker,
 * `RAW\0` image decoder, and `VeryWatchTool` / `CloudDialMake` `.zip` project importer,
 * preview renderer, compiler, and exporter.
 */
object IwfContainerCodec {

    private val NATIVE_MAGIC = byteArrayOf('i'.code.toByte(), 'w'.code.toByte(), 'f'.code.toByte(), 0x00)
    private val RAW_MAGIC = byteArrayOf('R'.code.toByte(), 'A'.code.toByte(), 'W'.code.toByte(), 0x00)
    private val JPG_MAGIC = byteArrayOf('J'.code.toByte(), 'P'.code.toByte(), 'G'.code.toByte(), 0x00)

    /** Device canvas presets from `VeryWatchTool/mainwindow.cpp` + boAt Xtend `ID206`. */
    val KNOWN_DEVICE_DIMS: Map<String, Pair<Int, Int>> = mapOf(
        "ID206" to (240 to 280),
        "ID208BT" to (240 to 280),
        "IDW13" to (240 to 284),
        "IDW17" to (240 to 296),
        "IDW18" to (240 to 240),
        "IDW20" to (320 to 385),
        "GTX03" to (466 to 466),
        "GTX10" to (390 to 450)
    )

    // -------------------------------------------------------------------------
    // 1. .iwf / .iwf.lz / wallpaper.z Unpacker & RAW\0 Decoder (Pure JVM safe)
    // -------------------------------------------------------------------------

    fun unpackIwfContainer(bytes: ByteArray): UnpackedIwf? {
        if (bytes.size < 8) return null

        val rawBytes: ByteArray
        val isLz: Boolean
        if (matchesAt(bytes, 0, NATIVE_MAGIC)) {
            rawBytes = bytes
            isLz = false
        } else if (bytes.size >= 13 && matchesAt(bytes, 5, NATIVE_MAGIC)) {
            val b4 = bytes[4].toInt() and 0xFF
            val beLen = readU32BE(bytes, 0)
            if (beLen in 12..65536 && b4 in 0x20..0x3F) {
                rawBytes = FastLz.decompressBlocks(bytes) ?: return null
                isLz = true
            } else {
                rawBytes = bytes.copyOfRange(5, bytes.size)
                isLz = false
            }
        } else if (bytes.size >= 13 && matchesAt(bytes, 5, RAW_MAGIC)) {
            // Single-RAW wallpaper.z (makePhoto::makeFile)
            val decoded = FastLz.decompressBlocks(bytes) ?: return null
            if (!matchesAt(decoded, 0, RAW_MAGIC)) return null
            return UnpackedIwf(
                rawBytes = decoded,
                isCompressedLz = true,
                isSinglePhotoZ = true,
                version = 1,
                entries = listOf(IwfTocEntry("wallpaper.raw", 0, decoded.size, decoded))
            )
        } else {
            return null
        }

        if (rawBytes.size < 8 || !matchesAt(rawBytes, 0, NATIVE_MAGIC)) return null
        val version = readU16LE(rawBytes, 4)
        val count = readU16LE(rawBytes, 6)
        val tocEnd = 8 + count * NativeIwfBuilder.TOC_ENTRY_SIZE
        if (count < 0 || tocEnd > rawBytes.size) return null

        val entries = ArrayList<IwfTocEntry>(count)
        for (i in 0 until count) {
            val tocOff = 8 + i * NativeIwfBuilder.TOC_ENTRY_SIZE
            val name = readNullTerminatedAscii(rawBytes, tocOff, NativeIwfBuilder.TOC_NAME_MAX)
            val offset = readU32LE(rawBytes, tocOff + 32)
            val length = readU32LE(rawBytes, tocOff + 36)
            if (offset < 0 || length < 0 || offset.toLong() + length.toLong() > rawBytes.size) {
                return null
            }
            entries.add(IwfTocEntry(name, offset, length, rawBytes.copyOfRange(offset, offset + length)))
        }

        return UnpackedIwf(
            rawBytes = rawBytes,
            isCompressedLz = isLz,
            isSinglePhotoZ = false,
            version = version,
            entries = entries
        )
    }

    fun inspectIwfBinary(bytes: ByteArray): InspectedIwfBinary? {
        val unpacked = unpackIwfContainer(bytes) ?: return null
        if (unpacked.isSinglePhotoZ) {
            val photoRaw = unpacked.entries.firstOrNull()?.data
            val decoded = photoRaw?.let { decodeRawImage(it) }
            val warnings = buildList {
                if (decoded != null && (decoded.width != NativeIwfBuilder.ID206_WIDTH || decoded.height != NativeIwfBuilder.ID206_HEIGHT)) {
                    add("Photo size ${decoded.width}×${decoded.height} differs from boAt Xtend 240×280")
                }
            }
            return InspectedIwfBinary(
                isCompressedLz = unpacked.isCompressedLz,
                isSinglePhotoZ = true,
                rawSize = unpacked.rawBytes.size,
                compressedSize = bytes.size,
                version = unpacked.version,
                fileCount = 1,
                name = "wallpaper.z",
                deviceId = "ID206",
                author = "Photo",
                previewFileName = "wallpaper.raw",
                bkgroundFileName = "wallpaper.raw",
                widgetSummaries = listOf("Single RAW\\0 Photo Wallpaper"),
                entries = unpacked.entries,
                iwfJson = null,
                fontJson = null,
                warnings = warnings,
                previewDecoded = decoded,
                bgDecoded = decoded
            )
        }

        val iwfJson = unpacked.entries.firstOrNull { it.name.equals("iwf.json", ignoreCase = true) }
            ?.data?.toString(StandardCharsets.UTF_8)
        val fontJson = unpacked.entries.firstOrNull { it.name.equals("font.json", ignoreCase = true) }
            ?.data?.toString(StandardCharsets.UTF_8)

        val root = iwfJson?.let { runCatching { parseJson(it) as? Map<*, *> }.getOrNull() }
        val name = (root?.get("name") as? String).orEmpty().ifBlank { "unknown" }
        val deviceId = ((root?.get("deviceId") as? String) ?: (root?.get("description") as? String)).orEmpty()
        val author = (root?.get("author") as? String).orEmpty()
        val previewName = (root?.get("preview") as? String).orEmpty().ifBlank { "preview.png" }
        val bgName = (root?.get("bkground") as? String).orEmpty().ifBlank { "bg.png" }

        val items = (root?.get("item") as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        val widgetSummaries = items.map { item ->
            val w = item["widget"]?.toString().orEmpty()
            val t = item["type"]?.toString().orEmpty()
            val x = (item["x"] as? Number)?.toInt() ?: 0
            val y = (item["y"] as? Number)?.toInt() ?: 0
            "$w/$t @ ($x,$y)"
        }

        val previewEntry = unpacked.entries.firstOrNull { it.name.equals(previewName, ignoreCase = true) }
        val bgEntry = unpacked.entries.firstOrNull { it.name.equals(bgName, ignoreCase = true) }
        val previewDecoded = previewEntry?.let { decodeRawImage(it.data) }
        val bgDecoded = bgEntry?.let { decodeRawImage(it.data) }

        val warnings = mutableListOf<String>()
        if (iwfJson == null) warnings.add("Missing iwf.json inside container")
        if (deviceId.isNotBlank() && !deviceId.equals("ID206", ignoreCase = true) && !deviceId.equals("ID208BT", ignoreCase = true)) {
            warnings.add("Built for '$deviceId' (boAt Xtend is ID206 240×280)")
        }
        if (bgDecoded != null && (bgDecoded.width != NativeIwfBuilder.ID206_WIDTH || bgDecoded.height != NativeIwfBuilder.ID206_HEIGHT)) {
            warnings.add("Background is ${bgDecoded.width}×${bgDecoded.height} (ID206 expects 240×280)")
        }
        val has24Bit = unpacked.entries.any { it.name.contains("_24bit", ignoreCase = true) }
        if (has24Bit) {
            warnings.add("Contains _24bit LVGL assets (may fail on ID206 fw 15; re-export via ZIP compiler)")
        }

        return InspectedIwfBinary(
            isCompressedLz = unpacked.isCompressedLz,
            isSinglePhotoZ = false,
            rawSize = unpacked.rawBytes.size,
            compressedSize = bytes.size,
            version = unpacked.version,
            fileCount = unpacked.entries.size,
            name = name,
            deviceId = deviceId.ifBlank { "unknown" },
            author = author,
            previewFileName = previewName,
            bkgroundFileName = bgName,
            widgetSummaries = widgetSummaries,
            entries = unpacked.entries,
            iwfJson = iwfJson,
            fontJson = fontJson,
            warnings = warnings,
            previewDecoded = previewDecoded,
            bgDecoded = bgDecoded
        )
    }

    /**
     * Decodes a `CloudDialMake` `RAW\0` binary entry back into ARGB8888 pixels.
     * Supports `0x85`/`0x05` RGB565 BE (+ optional 4bpp `0x66` alpha), `0x45`/`0xC5` BGR565 BE,
     * `102` `MONO4` grayscale, `0x88`/`0x08` ARGB8888, and `0x02`/`0x42` RGB222/BGR222.
     */
    fun decodeRawImage(bytes: ByteArray): DecodedRawImage? {
        if (bytes.size < NativeIwfBuilder.RAW_HEADER_SIZE || !matchesAt(bytes, 0, RAW_MAGIC)) return null
        val w = readU16LE(bytes, 4)
        val h = readU16LE(bytes, 6)
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return null
        val format = bytes[8].toInt() and 0xFF
        val alphaFormat = bytes[9].toInt() and 0xFF
        val alphaOffset = readU32LE(bytes, 12)
        val payload = bytes.size - NativeIwfBuilder.RAW_HEADER_SIZE
        val pixels = IntArray(w * h)

        when (format) {
            0x05, 0x85, 0x45, 0xC5 -> {
                val rgbBytes = w * h * 2
                if (payload < rgbBytes) return null
                val swapRb = format == 0x45 || format == 0xC5
                val has4bppAlpha = alphaFormat == NativeIwfBuilder.ALPHA_MONO4 &&
                    alphaOffset >= rgbBytes &&
                    payload >= rgbBytes + ((w + 1) / 2) * h
                // Detect LVGL _24bit interleaved LE565+A8 (3 bytes/px)
                val isLvgl24Bit = alphaFormat == NativeIwfBuilder.ALPHA_MONO4 &&
                    alphaOffset == 0 && payload == w * h * 3

                if (isLvgl24Bit) {
                    var p = NativeIwfBuilder.RAW_HEADER_SIZE
                    for (i in pixels.indices) {
                        val lo = bytes[p++].toInt() and 0xFF
                        val hi = bytes[p++].toInt() and 0xFF
                        val a = bytes[p++].toInt() and 0xFF
                        val v = (hi shl 8) or lo
                        val r = ((v ushr 11) and 0x1F) * 255 / 31
                        val g = ((v ushr 5) and 0x3F) * 255 / 63
                        val b = (v and 0x1F) * 255 / 31
                        pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                } else {
                    var p = NativeIwfBuilder.RAW_HEADER_SIZE
                    val aBase = NativeIwfBuilder.RAW_HEADER_SIZE + alphaOffset
                    val aRowBytes = (w + 1) / 2
                    for (y in 0 until h) {
                        val row = y * w
                        for (x in 0 until w) {
                            val hi = bytes[p++].toInt() and 0xFF
                            val lo = bytes[p++].toInt() and 0xFF
                            val v = (hi shl 8) or lo
                            val c0 = ((v ushr 11) and 0x1F) * 255 / 31
                            val g = ((v ushr 5) and 0x3F) * 255 / 63
                            val c2 = (v and 0x1F) * 255 / 31
                            val r = if (swapRb) c2 else c0
                            val b = if (swapRb) c0 else c2
                            val a = if (has4bppAlpha) {
                                val ab = bytes[aBase + y * aRowBytes + (x ushr 1)].toInt() and 0xFF
                                val nib = if ((x and 1) == 0) (ab ushr 4) and 0x0F else ab and 0x0F
                                nib * 17
                            } else 255
                            pixels[row + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }

            NativeIwfBuilder.FORMAT_MONO4 -> {
                val stride = if (payload >= ((w + 1) / 2) * h) (w + 1) / 2 else w / 2
                if (stride <= 0 || payload < stride * h) return null
                val base = NativeIwfBuilder.RAW_HEADER_SIZE
                for (y in 0 until h) {
                    val row = y * w
                    for (x in 0 until w) {
                        val byteIdx = x ushr 1
                        val lum = if (byteIdx < stride) {
                            val b = bytes[base + y * stride + byteIdx].toInt() and 0xFF
                            val nib = if ((x and 1) == 0) (b ushr 4) and 0x0F else b and 0x0F
                            nib * 17
                        } else 0
                        pixels[row + x] = (0xFF shl 24) or (lum shl 16) or (lum shl 8) or lum
                    }
                }
            }

            0x08, 0x88, 0x48, 0xC8 -> {
                if (payload < w * h * 4) return null
                val swapRb = format == 0x48 || format == 0xC8
                val hasAlpha = alphaFormat != 0
                var p = NativeIwfBuilder.RAW_HEADER_SIZE
                for (i in pixels.indices) {
                    val b0 = bytes[p++].toInt() and 0xFF
                    val b1 = bytes[p++].toInt() and 0xFF
                    val b2 = bytes[p++].toInt() and 0xFF
                    val b3 = bytes[p++].toInt() and 0xFF
                    val (a, r, g, b) = if (!swapRb) {
                        listOf(if (hasAlpha) b0 else 255, b1, b2, b3)
                    } else {
                        listOf(if (hasAlpha) b3 else 255, b2, b1, b0)
                    }
                    pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            0x02, 0x82, 0x42, 0xC2 -> {
                if (payload < w * h) return null
                val swapRb = format == 0x42 || format == 0xC2
                val aBase = NativeIwfBuilder.RAW_HEADER_SIZE + alphaOffset
                val aRow = (w + 7) / 8
                val has1bppAlpha = alphaFormat == NativeIwfBuilder.ALPHA_MONO4 &&
                    alphaOffset >= w * h && payload >= alphaOffset + aRow * h
                var p = NativeIwfBuilder.RAW_HEADER_SIZE
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val v = bytes[p++].toInt() and 0xFF
                        val c0 = ((v ushr 4) and 0x03) * 85
                        val g = ((v ushr 2) and 0x03) * 85
                        val c2 = (v and 0x03) * 85
                        val r = if (swapRb) c2 else c0
                        val b = if (swapRb) c0 else c2
                        val a = if (has1bppAlpha) {
                            val ab = bytes[aBase + y * aRow + (x ushr 3)].toInt() and 0xFF
                            if (((ab ushr (7 - (x and 7))) and 1) == 1) 255 else 0
                        } else 255
                        pixels[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            else -> return null
        }

        return DecodedRawImage(w, h, format, alphaFormat, pixels)
    }

    fun decodeEntryToBitmap(bytes: ByteArray): Bitmap? {
        decodeRawImage(bytes)?.let { return it.toBitmap() }
        if (bytes.size > 16 && matchesAt(bytes, 0, JPG_MAGIC)) {
            return BitmapFactory.decodeByteArray(bytes, 16, bytes.size - 16)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    // -------------------------------------------------------------------------
    // 2. VeryWatchTool / CloudDialMake Project ZIP Importer & JSON Adapter
    // -------------------------------------------------------------------------

    fun parseProjectZip(zipBytes: ByteArray): ImportedWatchProject {
        val rawFiles = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry: ZipEntry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                    if (cleanName.isNotBlank() && !cleanName.contains("..")) {
                        rawFiles[cleanName] = zis.readBytes()
                    }
                }
                zis.closeEntry()
            }
        }
        require(rawFiles.isNotEmpty()) { "ZIP archive is empty" }

        // Strip single shared top-level wrapper folder if present (e.g., MyDial/iwf.json)
        val iwfKey = rawFiles.keys.firstOrNull { it.equals("iwf.json", ignoreCase = true) }
            ?: rawFiles.keys.firstOrNull { it.endsWith("/iwf.json", ignoreCase = true) }
            ?: throw IllegalArgumentException("Missing mandatory 'iwf.json' in project ZIP")

        val prefix = if ('/' in iwfKey) iwfKey.substringBeforeLast('/') + "/" else ""
        val normalizedFiles = linkedMapOf<String, ByteArray>()
        for ((k, v) in rawFiles) {
            if (prefix.isEmpty() || k.startsWith(prefix)) {
                val rel = k.removePrefix(prefix)
                if (rel.isNotBlank()) normalizedFiles[rel] = v
            }
        }

        val iwfJsonRaw = normalizedFiles.entries
            .first { it.key.equals("iwf.json", ignoreCase = true) }
            .value.toString(StandardCharsets.UTF_8)
        val iwf1JsonRaw = normalizedFiles.entries
            .firstOrNull { it.key.equals("iwf1.json", ignoreCase = true) }
            ?.value?.toString(StandardCharsets.UTF_8)
        val fontJsonRaw = normalizedFiles.entries
            .firstOrNull { it.key.equals("font.json", ignoreCase = true) }
            ?.value?.toString(StandardCharsets.UTF_8)

        val rootObj = parseJson(iwfJsonRaw) as? Map<*, *>
            ?: throw IllegalArgumentException("Invalid iwf.json object")
        val projectName = (rootObj["name"] as? String).orEmpty().ifBlank { "imported" }
        val rawDeviceId = ((rootObj["deviceId"] as? String) ?: (rootObj["description"] as? String)).orEmpty().trim()
        val fontRoot = fontJsonRaw?.let { runCatching { parseJson(it) as? Map<*, *> }.getOrNull() }
        val fontBppByName = linkedMapOf<String, Int>()
        (fontRoot?.get("item") as? List<*>)?.forEach { item ->
            val map = item as? Map<*, *> ?: return@forEach
            val fname = map["name"]?.toString().orEmpty()
            val bpp = (map["bpp"] as? Number)?.toInt() ?: 16
            if (fname.isNotBlank()) fontBppByName[fname] = bpp
        }

        val rootImages = linkedMapOf<String, ByteArray>()
        val subFolderImages = linkedMapOf<String, MutableMap<String, ByteArray>>()
        val supportedExts = setOf("png", "bmp", "jpg", "jpeg")

        for ((path, data) in normalizedFiles) {
            val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext !in supportedExts) continue
            val slashIdx = path.indexOf('/')
            if (slashIdx < 0) {
                rootImages[path] = data
            } else {
                val folder = path.substring(0, slashIdx)
                val fileName = path.substring(slashIdx + 1)
                if ('/' in fileName) continue
                val stem = fileName.substringBeforeLast('.')
                val map = subFolderImages.getOrPut(folder) { linkedMapOf() }
                map[stem] = data
            }
        }

        val items = (rootObj["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        val (srcW, srcH) = inferSourceDimensions(rawDeviceId, items, rootImages, rootObj["bkground"] as? String)

        val warnings = mutableListOf<String>()
        if (srcW != NativeIwfBuilder.ID206_WIDTH || srcH != NativeIwfBuilder.ID206_HEIGHT) {
            warnings.add("Source project is ${srcW}×${srcH} (${rawDeviceId.ifBlank { "custom" }}) — Adapt to 240×280 recommended")
        }
        val compressFlag = (rootObj["compress"] as? String).orEmpty()
        if (compressFlag.equals("LZ4", ignoreCase = true)) {
            warnings.add("iwf.json compress=\"LZ4\" will be compiled as ID206-safe RAW\\0 FastLZ")
        }
        if (rootImages.keys.any { it.contains("_24bit", ignoreCase = true) }) {
            warnings.add("_24bit LVGL asset suffixes will be normalized to RGB565 BE")
        }
        val summaries = items.map { item ->
            val w = item["widget"]?.toString().orEmpty()
            val t = item["type"]?.toString().orEmpty()
            val x = (item["x"] as? Number)?.toInt() ?: 0
            val y = (item["y"] as? Number)?.toInt() ?: 0
            "$w/$t @ ($x,$y)"
        }

        return ImportedWatchProject(
            projectName = projectName,
            sourceDeviceId = rawDeviceId.ifBlank { "ID206" },
            sourceWidth = srcW,
            sourceHeight = srcH,
            iwfJsonRaw = iwfJsonRaw,
            iwf1JsonRaw = iwf1JsonRaw,
            fontJsonRaw = fontJsonRaw,
            rootImages = rootImages,
            subFolderImages = subFolderImages,
            fontBppByName = fontBppByName,
            widgetSummaries = summaries,
            warnings = warnings
        )
    }

    /**
     * Rewrites `iwf.json` for `ID206` (`240×280`), normalizing `_24bit`/`_lz` asset suffixes,
     * removing `"compress":"LZ4"`, updating `"preview"`, and optionally scaling widget bounds.
     */
    fun rewriteIwfJsonForTarget(
        iwfJsonRaw: String,
        sourceW: Int,
        sourceH: Int,
        targetW: Int,
        targetH: Int,
        previewFileName: String,
        adaptCoords: Boolean,
        iwfVersion: Int? = null
    ): String {
        val parsed = parseJson(iwfJsonRaw)
        @Suppress("UNCHECKED_CAST")
        val root = (parsed as? MutableMap<String, Any?>) ?: return iwfJsonRaw
        if (iwfVersion != null) root["version"] = iwfVersion
        root["deviceId"] = "ID206"
        root["description"] = "ID206"
        root["preview"] = previewFileName
        root.remove("compress")

        (root["bkground"] as? String)?.let { root["bkground"] = stripCloudDialSuffix(it) }

        val sx = if (adaptCoords && sourceW > 0) targetW.toDouble() / sourceW else 1.0
        val sy = if (adaptCoords && sourceH > 0) targetH.toDouble() / sourceH else 1.0
        val handScale = min(sx, sy)

        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as? MutableList<Any?>
        items?.forEach { rawItem ->
            @Suppress("UNCHECKED_CAST")
            val item = rawItem as? MutableMap<String, Any?> ?: return@forEach
            val widgetKind = item["widget"]?.toString().orEmpty()

            if (adaptCoords && (sourceW != targetW || sourceH != targetH)) {
                scaleIntField(item, "x", sx)
                scaleIntField(item, "y", sy)
                scaleIntField(item, "w", sx)
                scaleIntField(item, "h", sy)
                if (widgetKind == "watch") {
                    scaleIntField(item, "houranchorx", sx)
                    scaleIntField(item, "houranchory", sy)
                    scaleIntField(item, "minanchorx", sx)
                    scaleIntField(item, "minanchory", sy)
                    scaleIntField(item, "secanchorx", sx)
                    scaleIntField(item, "secanchory", sy)
                    scaleIntField(item, "hourcenterx", handScale)
                    scaleIntField(item, "hourcentery", handScale)
                    scaleIntField(item, "mincenterx", handScale)
                    scaleIntField(item, "mincentery", handScale)
                    scaleIntField(item, "seccenterx", handScale)
                    scaleIntField(item, "seccentery", handScale)
                }
            }

            listOf("bg", "hour", "minute", "second").forEach { key ->
                (item[key] as? String)?.let { item[key] = stripCloudDialSuffix(it) }
            }
        }
        return stringifyJson(root)
    }

    // -------------------------------------------------------------------------
    // 2B. Complete Cloud-Dial-Studio Widget Catalog & Project Validator
    // -------------------------------------------------------------------------

    private fun baseItem(widget: String, type: String, x: Int = 20, y: Int = 20, w: Int = 60, h: Int = 20) =
        linkedMapOf<String, Any?>("widget" to widget, "type" to type, "x" to x, "y" to y, "w" to w, "h" to h)

    val CLOUD_DIAL_WIDGETS: List<CloudDialWidgetTemplate> = listOf(
        CloudDialWidgetTemplate("Watch", "watch", "Analog Hands", false) { _, _ ->
            baseItem("watch", "time", 0, 0, 240, 280).apply { put("fgcolor", "0xFFFFFFFF") }
        },
        CloudDialWidgetTemplate("Custom", "time", "Time (HH:MM)", true) { f, n ->
            baseItem("custom", "time", 40, 80, 160, 48).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "center")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "hour", "Hour", true) { f, n ->
            baseItem("custom", "hour", 40, 50, 76, 58).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "min", "Minute", true) { f, n ->
            baseItem("custom", "min", 124, 50, 76, 58).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "second", "Second", true) { f, n ->
            baseItem("custom", "second", 184, 120, 32, 22).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "center")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "apm", "AM/PM", true) { f, n ->
            baseItem("custom", "apm", 184, 80, 28, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "center")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "date", "Date", true) { f, n ->
            baseItem("custom", "date", 20, 16, 52, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left"); put("style", 1)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "day", "Day", true) { f, n ->
            baseItem("custom", "day", 20, 16, 26, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "week", "Weekday", true) { f, n ->
            baseItem("custom", "week", 84, 16, 40, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left"); put("style", 0)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "month", "Month", true) { f, n ->
            baseItem("custom", "month", 20, 36, 44, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left"); put("style", 0)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "year", "Year", true) { f, n ->
            baseItem("custom", "year", 20, 56, 48, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "step", "Steps", true) { f, n ->
            baseItem("custom", "step", 36, 232, 54, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "heartrate", "Heart Rate", true) { f, n ->
            baseItem("custom", "heartrate", 112, 232, 40, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "calorie", "Calories", true) { f, n ->
            baseItem("custom", "calorie", 180, 232, 44, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "distance", "Distance", true) { f, n ->
            baseItem("custom", "distance", 180, 232, 44, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left"); put("metricinch", 1)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "battery", "Battery %", true) { f, n ->
            baseItem("custom", "battery", 174, 16, 48, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "right")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "weather", "Weather Temp", true) { f, n ->
            baseItem("custom", "weather", 174, 210, 48, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("fgrender", "0x0"); put("align", "left"); put("style", 2)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "content", "Static Text", false) { _, _ ->
            baseItem("custom", "content", 70, 250, 100, 18).apply {
                put("fgcolor", "0xFF22D3EE"); put("align", "center"); put("content", "OPENXTEND")
            }
        },
        CloudDialWidgetTemplate("Custom", "units", "Unit Label", true) { f, n ->
            baseItem("custom", "units", 92, 232, 40, 16).apply {
                put("fgcolor", "0xFFFFFFFF"); put("align", "left"); put("follow", 0); put("style", 2); put("target", 1)
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "gradient", "Gradient Progress", true) { f, n ->
            baseItem("custom", "gradient", 100, 180, 44, 18).apply {
                put("content", "battery"); put("fgcolor", "0xFF22D3EE"); put("align", "center")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n) }
            }
        },
        CloudDialWidgetTemplate("Custom", "shortcut", "App Shortcut", false) { _, _ ->
            baseItem("custom", "shortcut", 180, 190, 38, 38).apply {
                put("bgcolor", "0xFFFFFFFF"); put("bgrender", "0xFFFFFFFF"); put("app", "music")
            }
        },
        CloudDialWidgetTemplate("Custom", "multimeter", "Data Pointer", false) { _, _ ->
            baseItem("custom", "multimeter", 90, 110, 60, 60).apply {
                put("panchorx", 30); put("panchory", 30); put("pcenterx", 30); put("pcentery", 30)
                put("startangle", 0); put("endangle", 270); put("direction", 0); put("content", "")
            }
        },
        CloudDialWidgetTemplate("Custom", "redpoint", "Unread Dot", true) { f, n ->
            baseItem("custom", "redpoint", 210, 12, 12, 12).apply {
                put("bgcolor", "0xFFFF4D6D"); put("bgrender", "0x0")
                if (f.isNotBlank()) { put("font", f); put("fontnum", n.coerceAtLeast(1)) }
            }
        },
        CloudDialWidgetTemplate("Custom", "bluetooth", "BT Status", true) { f, n ->
            baseItem("custom", "bluetooth", 12, 12, 18, 18).apply {
                put("bgcolor", "0xFF22D3EE"); put("bgrender", "0x0")
                put("animaicon", f.ifBlank { "ble" }); put("turn", 0); put("frame", n.coerceAtLeast(2))
            }
        },
        CloudDialWidgetTemplate("Custom", "sleep", "DND Icon", false) { _, _ ->
            baseItem("custom", "sleep", 34, 12, 18, 18).apply {
                put("bgcolor", "0xFFFBBF24"); put("bgrender", "0x0")
            }
        },
        CloudDialWidgetTemplate("Custom", "anima", "Animation (static on fw15)", true) { f, n ->
            baseItem("custom", "anima", 88, 110, 64, 64).apply {
                put("time", 1200); put("turn", 0); put("animatype", "normal")
                put("animaicon", f.ifBlank { "anim" }); put("frame", n.coerceAtLeast(1))
                put("animabpp", 16); put("animaformat", "bmp")
            }
        },
        CloudDialWidgetTemplate("Bar", "progressbar", "Progress Bar", false) { _, _ ->
            baseItem("progressbar", "step", 24, 260, 192, 6).apply {
                put("fgcolor", "0xFF22D3EE"); put("bgcolor", "0xFF1F2937")
                put("ring_width", 6); put("ring_round", 1); put("style", 0)
            }
        },
        CloudDialWidgetTemplate("Bar", "ring", "Progress Ring", false) { _, _ ->
            baseItem("ring", "heartrate", 88, 108, 64, 64).apply {
                put("fgcolor", "0xFF10B981"); put("bgcolor", "0xFF1F2937")
                put("ring_width", 6); put("ring_round", 1)
                put("startangle", 0); put("endangle", 360); put("direction", 0)
            }
        },
        CloudDialWidgetTemplate("Bar", "meter", "Arc Meter Gauge", false) { _, _ ->
            baseItem("meter", "step", 76, 96, 88, 88).apply {
                put("arc_width", 6); put("arc_length", 270); put("cnt", 10); put("arc_round", true)
                put("fgcolor", "0xFFF59E0B"); put("bgcolor", "0xFF1F2937")
                put("startangle", 135); put("endangle", 405)
            }
        }
    )

    fun validateProject(
        project: ImportedWatchProject,
        adaptToId206: Boolean = true
    ): List<ProjectIssue> {
        val issues = mutableListOf<ProjectIssue>()
        val root = runCatching { parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull()
        if (root == null) {
            return listOf(ProjectIssue(ProjectIssueLevel.ERROR, "iwf.json failed to parse as JSON object"))
        }
        val bg = root["bkground"] as? String
        if (!bg.isNullOrBlank() && findRootImage(project.rootImages, bg) == null) {
            issues.add(ProjectIssue(ProjectIssueLevel.ERROR, "Missing background image: $bg"))
        }
        val targetW = if (adaptToId206) NativeIwfBuilder.ID206_WIDTH else project.sourceWidth
        val targetH = if (adaptToId206) NativeIwfBuilder.ID206_HEIGHT else project.sourceHeight
        if (!adaptToId206 && (project.sourceWidth != 240 || project.sourceHeight != 280)) {
            issues.add(ProjectIssue(ProjectIssueLevel.WARN, "Canvas ${project.sourceWidth}×${project.sourceHeight} differs from ID206 240×280"))
        }
        val items = (root["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        var missingFonts = 0
        var outOfBounds = 0
        items.forEachIndexed { idx, it ->
            val kind = it["widget"]?.toString().orEmpty()
            val type = it["type"]?.toString().orEmpty()
            val x = (it["x"] as? Number)?.toInt() ?: 0
            val y = (it["y"] as? Number)?.toInt() ?: 0
            val w = (it["w"] as? Number)?.toInt() ?: 0
            val h = (it["h"] as? Number)?.toInt() ?: 0
            if (!adaptToId206 && (x < 0 || y < 0 || x + w > targetW + 4 || y + h > targetH + 4)) {
                outOfBounds++
            }
            val font = it["font"] as? String
            if (!font.isNullOrBlank() && findSubFolder(project.subFolderImages, font) == null) {
                missingFonts++
            }
            if (kind == "watch") {
                listOf("hour", "minute", "second").forEach { hk ->
                    val hf = it[hk] as? String
                    if (!hf.isNullOrBlank() && findRootImage(project.rootImages, hf) == null) {
                        issues.add(ProjectIssue(ProjectIssueLevel.WARN, "Missing hand image '$hf' ($hk)"))
                    }
                }
            }
            if (type == "anima") {
                issues.add(ProjectIssue(ProjectIssueLevel.WARN, "Item #$idx (anima) stays static on frame 0 on boAt Xtend fw 15"))
            }
        }
        if (missingFonts > 0) {
            issues.add(ProjectIssue(ProjectIssueLevel.WARN, "$missingFonts widget(s) reference missing font folders (rendered as placeholders)"))
        }
        if (outOfBounds > 0) {
            issues.add(ProjectIssue(ProjectIssueLevel.WARN, "$outOfBounds widget(s) extend past ${targetW}×${targetH} canvas"))
        }
        if ((root["compress"] as? String)?.equals("LZ4", ignoreCase = true) == true) {
            issues.add(ProjectIssue(ProjectIssueLevel.WARN, "compress=\"LZ4\" will be rewritten to ID206-safe FastLZ"))
        }
        val (unusedFolders, unusedRoots) = WatchFaceAssetStudio.countUnusedAssets(project)
        if (unusedFolders > 0 || unusedRoots > 0) {
            issues.add(ProjectIssue(ProjectIssueLevel.WARN, "$unusedFolders unused font folder(s) & $unusedRoots unused root image(s) — optimize to shrink .iwf.lz"))
        }
        if (issues.none { it.level == ProjectIssueLevel.ERROR }) {
            issues.add(0, ProjectIssue(ProjectIssueLevel.OK, "${items.size} widget(s) valid • ${project.subFolderImages.size} font folder(s) • ${project.rootImages.size} root image(s)"))
        }
        return issues
    }

    fun projectFromStudioConfig(
        config: WatchFaceConfig,
        customPhoto: Bitmap? = null
    ): ImportedWatchProject {
        val zipBytes = exportStudioConfigAsProjectZip(config, customPhoto = customPhoto)
        return parseProjectZip(zipBytes)
    }

    // -------------------------------------------------------------------------
    // 3. Android WYSIWYG Preview Renderer & CloudDialMake Compiler
    // -------------------------------------------------------------------------

    fun renderProjectPreviewBitmap(
        project: ImportedWatchProject,
        adaptToId206: Boolean = true,
        steps: Int = 6842,
        heartRate: Int = 74,
        batteryPercent: Int = 86,
        tempC: Int = 27,
        selectedWidgetIndex: Int = -1,
        previewHour: Int? = null,
        previewMin: Int? = null,
        previewSec: Int? = null,
        showGrid: Boolean = false
    ): Bitmap {
        val outW = if (adaptToId206) NativeIwfBuilder.ID206_WIDTH else project.sourceWidth
        val outH = if (adaptToId206) NativeIwfBuilder.ID206_HEIGHT else project.sourceHeight
        val sx = if (adaptToId206) outW.toFloat() / project.sourceWidth else 1f
        val sy = if (adaptToId206) outH.toFloat() / project.sourceHeight else 1f
        val handScale = min(sx, sy)

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)

        val root = runCatching { parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull() ?: return out
        val bgName = root["bkground"] as? String
        if (!bgName.isNullOrBlank()) {
            findRootImage(project.rootImages, bgName)?.let { decodePngOrBmp(it) }?.let { bg ->
                val scaled = if (bg.width != outW || bg.height != outH) {
                    Bitmap.createScaledBitmap(bg, outW, outH, true)
                } else bg
                canvas.drawBitmap(scaled, 0f, 0f, null)
                if (scaled !== bg) scaled.recycle()
                bg.recycle()
            }
        }

        val cal = Calendar.getInstance()
        val hour24 = previewHour ?: cal.get(Calendar.HOUR_OF_DAY)
        val min = previewMin ?: cal.get(Calendar.MINUTE)
        val sec = previewSec ?: cal.get(Calendar.SECOND)
        val items = (root["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()

        for ((idx, item) in items.withIndex()) {
            val widget = item["widget"]?.toString().orEmpty()
            val type = item["type"]?.toString().orEmpty()
            val x = (((item["x"] as? Number)?.toFloat() ?: 0f) * sx).roundToInt()
            val y = (((item["y"] as? Number)?.toFloat() ?: 0f) * sy).roundToInt()
            val w = (((item["w"] as? Number)?.toFloat() ?: 40f) * sx).roundToInt().coerceAtLeast(1)
            val h = (((item["h"] as? Number)?.toFloat() ?: 20f) * sy).roundToInt().coerceAtLeast(1)

            when (widget) {
                "custom" -> drawCustomWidgetPreview(
                    canvas = canvas,
                    project = project,
                    item = item,
                    type = type,
                    x = x,
                    y = y,
                    w = w,
                    h = h,
                    sx = sx,
                    sy = sy,
                    hour24 = hour24,
                    min = min,
                    sec = sec,
                    steps = steps,
                    hr = heartRate,
                    battery = batteryPercent,
                    tempC = tempC
                )

                "progressbar" -> {
                    val fg = parseColorHex(item["fgcolor"]?.toString(), Color.CYAN)
                    val bg = parseColorHex(item["bgcolor"]?.toString(), Color.DKGRAY)
                    val rect = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
                    val r = h / 2f
                    canvas.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
                    val frac = when (type) {
                        "battery" -> batteryPercent.coerceIn(0, 100) / 100f
                        "heartrate" -> ((heartRate - 40).coerceIn(0, 140)) / 140f
                        else -> steps.coerceIn(0, 10000) / 10000f
                    }
                    val fillW = (w * frac).coerceAtLeast(h.toFloat()).coerceAtMost(w.toFloat())
                    canvas.drawRoundRect(
                        RectF(x.toFloat(), y.toFloat(), x + fillW, (y + h).toFloat()),
                        r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg }
                    )
                }

                "ring" -> {
                    val fg = parseColorHex(item["fgcolor"]?.toString(), Color.CYAN)
                    val bg = parseColorHex(item["bgcolor"]?.toString(), Color.DKGRAY)
                    val sw = (((item["ring_width"] as? Number)?.toFloat() ?: 6f) * handScale).coerceIn(2f, 16f)
                    val startAngle = ((item["startangle"] as? Number)?.toFloat() ?: 0f) - 90f
                    val endAngle = ((item["endangle"] as? Number)?.toFloat() ?: 360f) - 90f
                    val sweepTotal = (endAngle - startAngle).let { if (it <= 0f) 360f else it }
                    val frac = when (type) {
                        "battery" -> batteryPercent.coerceIn(0, 100) / 100f
                        "heartrate" -> ((heartRate - 40).coerceIn(0, 140)) / 140f
                        else -> steps.coerceIn(0, 10000) / 10000f
                    }
                    val rect = RectF(x + sw, y + sw, x + w - sw, y + h - sw)
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = sw
                        strokeCap = if (((item["ring_round"] as? Number)?.toInt() ?: 0) != 0) Paint.Cap.ROUND else Paint.Cap.BUTT
                    }
                    canvas.drawArc(rect, startAngle, sweepTotal, false, p.apply { color = bg })
                    canvas.drawArc(rect, startAngle, sweepTotal * frac, false, p.apply { color = fg })
                }

                "meter" -> {
                    val fg = parseColorHex(item["fgcolor"]?.toString(), Color.YELLOW)
                    val bg = parseColorHex(item["bgcolor"]?.toString(), Color.DKGRAY)
                    val sw = (((item["arc_width"] as? Number)?.toFloat() ?: 6f) * handScale).coerceIn(2f, 14f)
                    val cnt = ((item["cnt"] as? Number)?.toInt() ?: 10).coerceIn(3, 24)
                    val startAngle = ((item["startangle"] as? Number)?.toFloat() ?: 135f) - 90f
                    val arcLen = ((item["arc_length"] as? Number)?.toFloat() ?: 270f).coerceIn(30f, 360f)
                    val segSweep = arcLen / cnt
                    val active = (cnt * (steps.coerceIn(0, 10000) / 10000f)).roundToInt()
                    val rect = RectF(x + sw, y + sw, x + w - sw, y + h - sw)
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = sw
                        strokeCap = Paint.Cap.ROUND
                    }
                    for (seg in 0 until cnt) {
                        p.color = if (seg < active) fg else bg
                        canvas.drawArc(rect, startAngle + seg * segSweep + 1.5f, (segSweep - 3f).coerceAtLeast(1f), false, p)
                    }
                }

                "watch" -> {
                    val hAngle = ((hour24 % 12) + min / 60f) * 30f
                    val mAngle = (min + sec / 60f) * 6f
                    val sAngle = sec * 6f
                    drawProjectHand(
                        canvas, project, item["hour"]?.toString(),
                        ((item["hourcenterx"] as? Number)?.toFloat() ?: 0f) * handScale,
                        ((item["hourcentery"] as? Number)?.toFloat() ?: 0f) * handScale,
                        x + ((item["houranchorx"] as? Number)?.toFloat() ?: 0f) * sx,
                        y + ((item["houranchory"] as? Number)?.toFloat() ?: 0f) * sy,
                        handScale, hAngle
                    )
                    drawProjectHand(
                        canvas, project, item["minute"]?.toString(),
                        ((item["mincenterx"] as? Number)?.toFloat() ?: 0f) * handScale,
                        ((item["mincentery"] as? Number)?.toFloat() ?: 0f) * handScale,
                        x + ((item["minanchorx"] as? Number)?.toFloat() ?: 0f) * sx,
                        y + ((item["minanchory"] as? Number)?.toFloat() ?: 0f) * sy,
                        handScale, mAngle
                    )
                    drawProjectHand(
                        canvas, project, item["second"]?.toString(),
                        ((item["seccenterx"] as? Number)?.toFloat() ?: 0f) * handScale,
                        ((item["seccentery"] as? Number)?.toFloat() ?: 0f) * handScale,
                        x + ((item["secanchorx"] as? Number)?.toFloat() ?: 0f) * sx,
                        y + ((item["secanchory"] as? Number)?.toFloat() ?: 0f) * sy,
                        handScale, sAngle
                    )
                }
            }

            if (idx == selectedWidgetIndex) {
                val selBox = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
                canvas.drawRect(
                    selBox,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 2f
                        color = Color.YELLOW
                    }
                )
            }
        }

        if (showGrid) {
            val gridP = Paint().apply {
                color = Color.argb(45, 255, 255, 255)
                strokeWidth = 1f
            }
            var gx = 20f
            while (gx < outW) {
                canvas.drawLine(gx, 0f, gx, outH.toFloat(), gridP)
                gx += 20f
            }
            var gy = 20f
            while (gy < outH) {
                canvas.drawLine(0f, gy, outW.toFloat(), gy, gridP)
                gy += 20f
            }
            val axisP = Paint().apply {
                color = Color.argb(120, 34, 211, 238)
                strokeWidth = 1.2f
            }
            canvas.drawLine(outW / 2f, 0f, outW / 2f, outH.toFloat(), axisP)
            canvas.drawLine(0f, outH / 2f, outW.toFloat(), outH / 2f, axisP)
        }
        return out
    }

    /**
     * Compiles an imported VeryWatchTool / CloudDialMake project ZIP into a boAt Xtend-ready
     * native `iwf\0` + `FastLz` `.iwf.lz` bundle (`RAW\0` `0x85` RGB565 BE or `102` `MONO4`).
     */
    fun estimateCompiledLzBytes(
        project: ImportedWatchProject,
        adaptToId206: Boolean = true
    ): Int {
        val optimized = WatchFaceAssetStudio.pruneUnusedAssets(project)
        val rawRootBytes = optimized.rootImages.values.sumOf { it.size * 2 }
        val rawSubBytes = optimized.subFolderImages.values.sumOf { m -> m.values.sumOf { it.size * 2 } }
        val overhead = 20_000 // preview + JSON + TOC
        val rawEst = (rawRootBytes + rawSubBytes + overhead).coerceAtLeast(18_000)
        // Calibrated against live fw 15 hybrid Neon+Pixel compile (177,724 B actual)
        return (rawEst * 0.28f).roundToInt()
    }

    fun compileProjectToNativeIwf(
        project: ImportedWatchProject,
        adaptToId206: Boolean = true,
        previewWidth: Int = NativeIwfBuilder.PREVIEW_WIDTH,
        previewHeight: Int = NativeIwfBuilder.PREVIEW_HEIGHT,
        previewFileName: String = "preview.png",
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE,
        previewFormat: Int = NativeIwfBuilder.FORMAT_ARGB565,
        iwfVersion: Int? = null,
        pruneUnused: Boolean = true
    ): NativeIwfBundle {
        val projectToCompile = if (pruneUnused) WatchFaceAssetStudio.pruneUnusedAssets(project) else project
        val targetW = if (adaptToId206) NativeIwfBuilder.ID206_WIDTH else projectToCompile.sourceWidth
        val targetH = if (adaptToId206) NativeIwfBuilder.ID206_HEIGHT else projectToCompile.sourceHeight
        val sx = if (adaptToId206) targetW.toFloat() / projectToCompile.sourceWidth else 1f
        val sy = if (adaptToId206) targetH.toFloat() / projectToCompile.sourceHeight else 1f
        val handScale = min(sx, sy)

        val rewrittenIwf = rewriteIwfJsonForTarget(
            iwfJsonRaw = projectToCompile.iwfJsonRaw,
            sourceW = projectToCompile.sourceWidth,
            sourceH = projectToCompile.sourceHeight,
            targetW = targetW,
            targetH = targetH,
            previewFileName = previewFileName,
            adaptCoords = adaptToId206,
            iwfVersion = iwfVersion
        )
        @Suppress("UNCHECKED_CAST")
        val rootObj = parseJson(rewrittenIwf) as? LinkedHashMap<String, Any?>
        val bgName = (rootObj?.get("bkground") as? String).orEmpty()
        @Suppress("UNCHECKED_CAST")
        val items = (rootObj?.get("item") as? List<*>)?.mapNotNull { it as? MutableMap<String, Any?> }.orEmpty()
        val handFileNames = items
            .filter { it["widget"]?.toString() == "watch" }
            .flatMap { listOfNotNull(it["hour"] as? String, it["minute"] as? String, it["second"] as? String) }
            .map { it.lowercase(Locale.US) }
            .toSet()

        val entries = mutableListOf<Pair<String, ByteArray>>()
        val seenNames = mutableSetOf<String>()
        fun addUnique(name: String, blob: ByteArray) {
            if (seenNames.add(name.lowercase(Locale.US))) {
                entries.add(name to blob)
            }
        }

        // ID206 fw 15 compatibility pass:
        // 1) Bake `custom/content` raw text labels to crisp transparent PNG `icon` widgets (preserving x AND y!)
        // 2) Match verified NativeIwfBuilder.kt schemas for `apm`, `week`, `date`, and `weather`
        //    (canonical short folder names, `align="left"`, uniform cell canvases, exact stems & fontnum)
        val apmFolders = mutableSetOf<String>()
        val weekFolders = mutableSetOf<String>()
        val weatherFolders = mutableSetOf<String>()
        val weatherMetaByFolder = mutableMapOf<String, Pair<Int, Int>>() // folderLow -> (fgColor, height)
        val folderRenameMap = mutableMapOf<String, String>() // oldFolderLow -> newCanonicalFolder
        val uniformCellByFolder = mutableMapOf<String, Pair<Int, Int>>() // newFolderLow -> (w, h)
        val bakedContentIcons = mutableListOf<Pair<String, ByteArray>>()
        val usedFontFolders = items.mapNotNull { (it["font"] as? String)?.lowercase(Locale.US)?.takeIf { s -> s.isNotBlank() } }.toSet()
        fun reserveCanonicalName(oldName: String, desired: String): String {
            val oldLow = oldName.lowercase(Locale.US)
            folderRenameMap[oldLow]?.let { return it }
            val desiredLow = desired.lowercase(Locale.US)
            val takenByOther = folderRenameMap.values.any { it.equals(desired, ignoreCase = true) } ||
                (oldLow != desiredLow && desiredLow in usedFontFolders)
            val chosen = if (takenByOther) oldName else desired
            folderRenameMap[oldLow] = chosen
            return chosen
        }
        if (rootObj != null) {
            items.forEachIndexed { idx, it ->
                val type = it["type"]?.toString().orEmpty()
                val fontName = it["font"]?.toString().orEmpty()
                when (type) {
                    "content" -> {
                        val txt = it["content"]?.toString().orEmpty()
                        if (txt.isNotBlank()) {
                            val cw = ((it["w"] as? Number)?.toInt() ?: 80).coerceIn(12, targetW)
                            val ch = ((it["h"] as? Number)?.toInt() ?: 18).coerceIn(10, targetH)
                            val fg = parseColorHex(it["fgcolor"]?.toString(), Color.WHITE)
                            val align = it["align"]?.toString()?.lowercase(Locale.US) ?: "center"
                            val oldX = (it["x"] as? Number)?.toInt() ?: 0
                            val oldY = (it["y"] as? Number)?.toInt() ?: 0
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = fg
                                textSize = (ch * 0.72f).coerceIn(8f, 36f)
                                isFakeBoldText = true
                                textAlign = when (align) {
                                    "center" -> Paint.Align.CENTER
                                    "right" -> Paint.Align.RIGHT
                                    else -> Paint.Align.LEFT
                                }
                            }
                            val textW = paint.measureText(txt).roundToInt() + 6
                            val outW = maxOf(cw, textW).coerceAtMost(targetW)
                            val adjX = if (outW > cw && align == "center") {
                                (oldX - (outW - cw) / 2).coerceIn(0, (targetW - outW).coerceAtLeast(0))
                            } else {
                                oldX.coerceIn(0, (targetW - outW).coerceAtLeast(0))
                            }
                            val adjY = oldY.coerceIn(0, (targetH - ch).coerceAtLeast(0))
                            val lblBmp = Bitmap.createBitmap(outW, ch, Bitmap.Config.ARGB_8888)
                            val lc = Canvas(lblBmp)
                            val tx = when (align) {
                                "center" -> outW / 2f
                                "right" -> (outW - 2).toFloat()
                                else -> 2f
                            }
                            lc.drawText(txt, tx, ch * 0.78f, paint)
                            val rawLbl = NativeIwfBuilder.encodeRawImage(
                                outW, ch, NativeIwfBuilder.bitmapToArgb(lblBmp), forceOpaque = false
                            )
                            lblBmp.recycle()
                            val iconKey = "txt_lbl_$idx.png"
                            bakedContentIcons.add(iconKey to rawLbl)
                            it.clear()
                            it["widget"] = "custom"
                            it["type"] = "icon"
                            it["bg"] = iconKey
                            it["x"] = adjX
                            it["y"] = adjY
                            it["w"] = outW
                            it["h"] = ch
                        }
                    }
                    "apm" -> {
                        val cw = ((it["w"] as? Number)?.toInt() ?: 28).coerceIn(18, targetW)
                        val ch = ((it["h"] as? Number)?.toInt() ?: 16).coerceIn(10, targetH)
                        if (fontName.isNotBlank()) {
                            apmFolders.add(fontName.lowercase(Locale.US))
                            val canon = reserveCanonicalName(fontName, "apm")
                            it["font"] = canon
                            uniformCellByFolder[canon.lowercase(Locale.US)] = cw to ch
                        }
                        it["w"] = cw
                        it["h"] = ch
                        it["align"] = "left"
                        it["fontnum"] = 2
                        it["fgcolor"] = "0xFFFFFFFF"
                        it["fgrender"] = "0x0"
                    }
                    "week" -> {
                        val cw = ((it["w"] as? Number)?.toInt() ?: 40).coerceIn(28, targetW)
                        val ch = ((it["h"] as? Number)?.toInt() ?: 16).coerceIn(10, targetH)
                        if (fontName.isNotBlank()) {
                            weekFolders.add(fontName.lowercase(Locale.US))
                            val canon = reserveCanonicalName(fontName, "week")
                            it["font"] = canon
                            uniformCellByFolder[canon.lowercase(Locale.US)] = cw to ch
                        }
                        it["w"] = cw
                        it["h"] = ch
                        it["align"] = "left"
                        it["style"] = 0
                        it["fontnum"] = 7
                        it["fgcolor"] = "0xFFFFFFFF"
                        it["fgrender"] = "0x0"
                    }
                    "date" -> {
                        if (!it.containsKey("style")) it["style"] = 1
                        it["fontnum"] = 11
                        it["fgrender"] = "0x0"
                    }
                    "weather" -> {
                        val curStyle = (it["style"] as? Number)?.toInt() ?: 0
                        val fg = parseColorHex(it["fgcolor"]?.toString(), Color.WHITE)
                        val ch = ((it["h"] as? Number)?.toInt() ?: 16).coerceIn(10, targetH)
                        val oldW = ((it["w"] as? Number)?.toInt() ?: 46).coerceAtLeast(16)
                        val oldX = (it["x"] as? Number)?.toInt() ?: 0
                        val minW = maxOf(oldW, (ch * 3.7f).roundToInt().coerceAtLeast(60)).coerceAtMost(targetW)
                        if (minW > oldW) {
                            val align = it["align"]?.toString()?.lowercase(Locale.US) ?: "left"
                            val adjX = when (align) {
                                "center" -> (oldX - (minW - oldW) / 2).coerceIn(0, (targetW - minW).coerceAtLeast(0))
                                "right" -> (oldX - (minW - oldW)).coerceIn(0, (targetW - minW).coerceAtLeast(0))
                                else -> oldX.coerceIn(0, (targetW - minW).coerceAtLeast(0))
                            }
                            it["x"] = adjX
                            it["w"] = minW
                        }
                        if (fontName.isNotBlank()) {
                            weatherFolders.add(fontName.lowercase(Locale.US))
                            weatherMetaByFolder[fontName.lowercase(Locale.US)] = fg to ch
                            val canon = reserveCanonicalName(fontName, "num_wx")
                            it["font"] = canon
                        }
                        if (curStyle != 2 && curStyle != 3) it["style"] = 2
                        it["align"] = "left"
                        it["fontnum"] = 13
                        it["fgcolor"] = "0xFFFFFFFF"
                        it["fgrender"] = "0x0"
                    }
                }
            }
        }
        val finalIwfJson = if (rootObj != null) stringifyJson(rootObj) else rewrittenIwf
        addUnique("iwf.json", finalIwfJson.toByteArray(StandardCharsets.UTF_8))
        bakedContentIcons.forEach { (k, blob) -> addUnique(k, blob) }
        projectToCompile.iwf1JsonRaw?.let { addUnique("iwf1.json", it.toByteArray(StandardCharsets.UTF_8)) }
        // Keep font.json folder names synchronized with canonical renames (`apm`, `week`, `num_wx`)
        val rawFontJson = projectToCompile.fontJsonRaw ?: """{"item":[]}"""
        val syncedFontJson = runCatching {
            @Suppress("UNCHECKED_CAST")
            val fj = parseJson(rawFontJson) as? LinkedHashMap<String, Any?> ?: return@runCatching rawFontJson
            @Suppress("UNCHECKED_CAST")
            val fItems = fj["item"] as? MutableList<Any?> ?: return@runCatching rawFontJson
            val seenFonts = mutableSetOf<String>()
            val outItems = mutableListOf<Any?>()
            for (fi in fItems) {
                @Suppress("UNCHECKED_CAST")
                val fm = fi as? MutableMap<String, Any?> ?: continue
                val n = fm["name"]?.toString().orEmpty()
                val mapped = folderRenameMap[n.lowercase(Locale.US)] ?: n
                if (mapped.isNotBlank() && seenFonts.add(mapped.lowercase(Locale.US))) {
                    fm["name"] = mapped
                    outItems.add(fm)
                }
            }
            for ((oldLow, newName) in folderRenameMap) {
                if (seenFonts.add(newName.lowercase(Locale.US))) {
                    outItems.add(linkedMapOf<String, Any?>("name" to newName, "bpp" to (projectToCompile.fontBppByName.entries.firstOrNull { it.key.equals(oldLow, true) }?.value ?: 16), "format" to "png"))
                }
            }
            fj["item"] = outItems
            stringifyJson(fj)
        }.getOrDefault(rawFontJson)
        addUnique("font.json", syncedFontJson.toByteArray(StandardCharsets.UTF_8))

        // Always render a clean preview thumbnail sized for the watch switcher
        val renderedPreviewFull = renderProjectPreviewBitmap(projectToCompile, adaptToId206 = adaptToId206)
        val previewScaled = Bitmap.createScaledBitmap(renderedPreviewFull, previewWidth, previewHeight, true)
        renderedPreviewFull.recycle()
        addUnique(
            previewFileName,
            NativeIwfBuilder.encodeRawImage(
                previewWidth, previewHeight,
                NativeIwfBuilder.bitmapToArgb(previewScaled),
                forceOpaque = true,
                formatByte = previewFormat
            )
        )
        previewScaled.recycle()

        // Encode root images (skip original preview since we generated exact previewFileName)
        val originalPreviewName = ((parseJson(projectToCompile.iwfJsonRaw) as? Map<*, *>)?.get("preview") as? String)
            ?.let(::stripCloudDialSuffix)
        for ((rawName, imgBytes) in projectToCompile.rootImages) {
            val cleanName = stripCloudDialSuffix(rawName)
            if (cleanName.equals(previewFileName, ignoreCase = true) ||
                (originalPreviewName != null && cleanName.equals(originalPreviewName, ignoreCase = true))
            ) {
                continue
            }
            val bmp = decodePngOrBmp(imgBytes) ?: continue
            val isBg = bgName.isNotBlank() && cleanName.equals(bgName, ignoreCase = true)
            val isHand = cleanName.lowercase(Locale.US) in handFileNames
            val finalBmp = when {
                isBg && (bmp.width != targetW || bmp.height != targetH) ->
                    Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                isHand && handScale != 1f ->
                    Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * handScale).roundToInt().coerceAtLeast(2),
                        (bmp.height * handScale).roundToInt().coerceAtLeast(2),
                        true
                    )
                else -> bmp
            }
            val rawBlob = if (rawName.contains("_4bit", ignoreCase = true)) {
                NativeIwfBuilder.encodeMono4Image(finalBmp.width, finalBmp.height, NativeIwfBuilder.bitmapToArgb(finalBmp))
            } else {
                NativeIwfBuilder.encodeRawImage(
                    finalBmp.width, finalBmp.height,
                    NativeIwfBuilder.bitmapToArgb(finalBmp),
                    forceOpaque = isBg
                )
            }
            addUnique(cleanName, rawBlob)
            if (finalBmp !== bmp) finalBmp.recycle()
            bmp.recycle()
        }

        // Encode subfolder font/animation assets (<fontName>_<symbol>)
        for ((folder, files) in projectToCompile.subFolderImages) {
            val bpp = projectToCompile.fontBppByName[folder] ?: 16
            val folderLow = folder.lowercase(Locale.US)
            val isApm = folderLow in apmFolders
            val isWeek = folderLow in weekFolders
            val isWeather = folderLow in weatherFolders
            val outFolder = folderRenameMap[folderLow] ?: folder
            val uniformCell = uniformCellByFolder[outFolder.lowercase(Locale.US)]
            val hasPrefixedAmPm = isApm && files.keys.any { stripCloudDialSuffix(it).equals("en_am", ignoreCase = true) }
            val emittedStems = mutableSetOf<String>()
            for ((stem, imgBytes) in files) {
                var cleanStem = stripCloudDialSuffix(stem)
                // Normalize legacy saved fonts for ID206 fw 15 (confirmed against official ProtocolUtil.js & VeryWatchTool!):
                // - apm: MUST use `en_am` & `en_pm` (NOT plain `am`/`pm`!), fontnum=2
                // - week: rewrite `en_tues` -> `en_tue` (matches NativeIwfBuilder.kt!)
                if (isApm) {
                    if (hasPrefixedAmPm && (cleanStem.equals("am", true) || cleanStem.equals("pm", true))) continue
                    if (cleanStem.equals("am", true)) cleanStem = "en_am"
                    if (cleanStem.equals("pm", true)) cleanStem = "en_pm"
                }
                if (isWeek && cleanStem.equals("en_tues", true)) {
                    cleanStem = "en_tue"
                }
                val bmp = decodePngOrBmp(imgBytes) ?: continue
                val rawBmp = if (adaptToId206 && (sx != 1f || sy != 1f)) {
                    val nw = (bmp.width * sx).roundToInt().coerceAtLeast(2)
                    val nh = (bmp.height * sy).roundToInt().coerceAtLeast(2)
                    if (nw != bmp.width || nh != bmp.height) {
                        Bitmap.createScaledBitmap(bmp, nw, nh, true)
                    } else bmp
                } else bmp
                // For `apm` and `week`, match working NativeIwfBuilder.kt: uniform `w × h` transparent canvas
                // with each glyph centered inside (`align="left"` in iwf.json)
                val finalBmp = if (uniformCell != null) {
                    val (uw, uh) = uniformCell
                    if (rawBmp.width == uw && rawBmp.height == uh) {
                        rawBmp
                    } else {
                        val canvasBmp = Bitmap.createBitmap(uw, uh, Bitmap.Config.ARGB_8888)
                        val c = Canvas(canvasBmp)
                        val fitScale = min(uw.toFloat() / rawBmp.width.coerceAtLeast(1), uh.toFloat() / rawBmp.height.coerceAtLeast(1)).coerceAtMost(1f)
                        val dw = (rawBmp.width * fitScale).roundToInt().coerceAtLeast(1)
                        val dh = (rawBmp.height * fitScale).roundToInt().coerceAtLeast(1)
                        val dx = (uw - dw) / 2f
                        val dy = (uh - dh) / 2f
                        c.drawBitmap(rawBmp, null, RectF(dx, dy, dx + dw, dy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                        canvasBmp
                    }
                } else rawBmp
                val rawBlob = if (bpp == 4 || stem.contains("_4bit", ignoreCase = true)) {
                    NativeIwfBuilder.encodeMono4Image(finalBmp.width, finalBmp.height, NativeIwfBuilder.bitmapToArgb(finalBmp))
                } else {
                    NativeIwfBuilder.encodeRawImage(
                        finalBmp.width, finalBmp.height,
                        NativeIwfBuilder.bitmapToArgb(finalBmp),
                        forceOpaque = false
                    )
                }
                addUnique("${outFolder}_$cleanStem", rawBlob)
                emittedStems.add(cleanStem.lowercase(Locale.US))
                if (finalBmp !== rawBmp) finalBmp.recycle()
                if (rawBmp !== bmp) rawBmp.recycle()
                bmp.recycle()
            }
            // Ensure weather fonts always contain 10 (`-`), 11 (`°C`), 12 (`°F`) to match `fontnum: 13`
            if (isWeather) {
                val (wxColor, wxH) = weatherMetaByFolder[folderLow] ?: (Color.WHITE to 16)
                val extras = listOf("10" to "-", "11" to "°C", "12" to "°F")
                for ((stemKey, glyphTxt) in extras) {
                    if (stemKey !in emittedStems) {
                        val gw = if (stemKey == "10") (wxH * 0.5f).roundToInt().coerceAtLeast(8) else (wxH * 1.15f).roundToInt().coerceAtLeast(18)
                        val gBmp = Bitmap.createBitmap(gw, wxH, Bitmap.Config.ARGB_8888)
                        val gc = Canvas(gBmp)
                        val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = wxColor
                            textSize = (wxH * 0.78f).coerceIn(9f, 28f)
                            isFakeBoldText = true
                            textAlign = Paint.Align.CENTER
                        }
                        gc.drawText(glyphTxt, gw / 2f, wxH * 0.82f, gp)
                        addUnique(
                            "${outFolder}_$stemKey",
                            NativeIwfBuilder.encodeRawImage(gw, wxH, NativeIwfBuilder.bitmapToArgb(gBmp), forceOpaque = false)
                        )
                        gBmp.recycle()
                    }
                }
            }
        }

        val safeName = WatchFaceGenerator.sanitizeFileName(project.projectName).take(16).ifBlank { "imported" }
        val rawIwf = NativeIwfBuilder.packIwfContainer(entries)
        val compressed = FastLz.compressBlocks(rawIwf, blockSize)
        return NativeIwfBundle(
            baseName = safeName,
            rawIwf = rawIwf,
            compressedIwfLz = compressed,
            width = targetW,
            height = targetH,
            fileCount = entries.size
        )
    }

    // -------------------------------------------------------------------------
    // 4. VeryWatchTool Project ZIP Exporter
    // -------------------------------------------------------------------------

    fun exportInspectedIwfToProjectZip(inspected: InspectedIwfBinary): ByteArray {
        val fontNames = mutableListOf<String>()
        inspected.fontJson?.let { fj ->
            val root = runCatching { parseJson(fj) as? Map<*, *> }.getOrNull()
            (root?.get("item") as? List<*>)?.forEach { item ->
                val name = (item as? Map<*, *>)?.get("name")?.toString()
                if (!name.isNullOrBlank()) fontNames.add(name)
            }
        }
        // Sort longest-first so "num_step" matches before "num"
        val sortedFonts = fontNames.sortedByDescending { it.length }

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for (entry in inspected.entries) {
                val lower = entry.name.lowercase(Locale.US)
                if (lower.endsWith(".json")) {
                    zos.putNextEntry(ZipEntry(entry.name))
                    zos.write(entry.data)
                    zos.closeEntry()
                    continue
                }
                val bmp = decodeEntryToBitmap(entry.data)
                if (bmp != null) {
                    val pngBytes = ByteArrayOutputStream().also {
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }.toByteArray()
                    bmp.recycle()

                    val matchedFont = sortedFonts.firstOrNull { fn ->
                        entry.name.startsWith("${fn}_")
                    }
                    val zipPath = if (matchedFont != null) {
                        val symbol = entry.name.removePrefix("${matchedFont}_")
                        "$matchedFont/$symbol.png"
                    } else if (entry.name.endsWith(".png", ignoreCase = true) ||
                        entry.name.endsWith(".bmp", ignoreCase = true) ||
                        entry.name.endsWith(".jpg", ignoreCase = true)
                    ) {
                        entry.name.substringBeforeLast('.') + ".png"
                    } else {
                        "${entry.name}.png"
                    }
                    zos.putNextEntry(ZipEntry(zipPath))
                    zos.write(pngBytes)
                    zos.closeEntry()
                } else {
                    zos.putNextEntry(ZipEntry(entry.name))
                    zos.write(entry.data)
                    zos.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    fun hitTestWidgetIndex(
        project: ImportedWatchProject,
        adaptToId206: Boolean,
        tapX: Float,
        tapY: Float
    ): Int {
        val outW = if (adaptToId206) NativeIwfBuilder.ID206_WIDTH else project.sourceWidth
        val outH = if (adaptToId206) NativeIwfBuilder.ID206_HEIGHT else project.sourceHeight
        val sx = if (adaptToId206) outW.toFloat() / project.sourceWidth else 1f
        val sy = if (adaptToId206) outH.toFloat() / project.sourceHeight else 1f
        val root = runCatching { parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull() ?: return -1
        val items = (root["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        // Reverse order picks the topmost layer first; skip full-screen watch/hand layers last
        for (i in items.indices.reversed()) {
            val it = items[i]
            if (it["widget"]?.toString() == "watch") continue
            val x = ((it["x"] as? Number)?.toFloat() ?: 0f) * sx
            val y = ((it["y"] as? Number)?.toFloat() ?: 0f) * sy
            val w = (((it["w"] as? Number)?.toFloat() ?: 40f) * sx).coerceAtLeast(16f)
            val h = (((it["h"] as? Number)?.toFloat() ?: 20f) * sy).coerceAtLeast(16f)
            if (tapX in (x - 4f)..(x + w + 4f) && tapY in (y - 4f)..(y + h + 4f)) {
                return i
            }
        }
        return -1
    }

    fun exportProjectToZip(project: ImportedWatchProject): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("iwf.json"))
            zos.write(project.iwfJsonRaw.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            if (!project.fontJsonRaw.isNullOrBlank()) {
                zos.putNextEntry(ZipEntry("font.json"))
                zos.write(project.fontJsonRaw.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }

            project.rootImages.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }

            project.subFolderImages.forEach { (folder, files) ->
                files.forEach { (name, bytes) ->
                    val entryFile = if (name.contains('.')) name else "$name.png"
                    zos.putNextEntry(ZipEntry("$folder/$entryFile"))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    fun exportStudioConfigAsProjectZip(
        config: WatchFaceConfig,
        customPhoto: Bitmap? = null
    ): ByteArray {
        val bundle = NativeIwfBuilder.buildFromWatchFaceConfig(config, customPhoto = customPhoto)
        val inspected = inspectIwfBinary(bundle.rawIwf)
            ?: throw IllegalStateException("Failed to inspect built bundle")
        return exportInspectedIwfToProjectZip(inspected)
    }

    fun saveProjectZipToDownloads(
        context: Context,
        baseName: String,
        zipBytes: ByteArray
    ): Result<String> = runCatching {
        val safe = WatchFaceGenerator.sanitizeFileName(baseName).take(20).ifBlank { "openxtend_project" }
        NativeIwfBuilder.writeDownloadFile(context, "${safe}_project.zip", zipBytes, "application/zip")
    }

    // -------------------------------------------------------------------------
    // Internal rendering & JSON helpers
    // -------------------------------------------------------------------------

    private fun drawCustomWidgetPreview(
        canvas: Canvas,
        project: ImportedWatchProject,
        item: Map<*, *>,
        type: String,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        sx: Float,
        sy: Float,
        hour24: Int,
        min: Int,
        sec: Int,
        steps: Int,
        hr: Int,
        battery: Int,
        tempC: Int
    ) {
        if (type == "icon") {
            val bgFile = item["bg"]?.toString() ?: return
            val bytes = findRootImage(project.rootImages, bgFile) ?: return
            val bmp = decodePngOrBmp(bytes) ?: return
            val dst = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
            canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
            return
        }

        if (type == "anima") {
            val folder = item["animaicon"]?.toString() ?: return
            val strip = findSubFolder(project.subFolderImages, folder) ?: return
            val imgBytes = findStripGlyph(strip, "0") ?: strip.values.firstOrNull() ?: return
            val bmp = decodePngOrBmp(imgBytes) ?: return
            canvas.drawBitmap(bmp, null, RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
            return
        }

        if (type == "content") {
            val txt = item["content"]?.toString().orEmpty().ifBlank { "TEXT" }
            val fg = parseColorHex(item["fgcolor"]?.toString(), Color.WHITE)
            val align = item["align"]?.toString()?.lowercase(Locale.US) ?: "left"
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fg
                textSize = (h * 0.72f).coerceIn(8f, 36f)
                isFakeBoldText = true
                textAlign = when (align) {
                    "center" -> Paint.Align.CENTER
                    "right" -> Paint.Align.RIGHT
                    else -> Paint.Align.LEFT
                }
            }
            val tx = when (align) {
                "center" -> x + w / 2f
                "right" -> (x + w).toFloat()
                else -> x.toFloat()
            }
            canvas.drawText(txt, tx, y + h * 0.78f, paint)
            return
        }

        if (type == "shortcut" || type == "bluetooth" || type == "sleep" || type == "multimeter") {
            val fg = parseColorHex((item["fgcolor"] ?: item["bgcolor"])?.toString(), Color.CYAN)
            val rect = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
            val badgeText = when (type) {
                "shortcut" -> (item["app"]?.toString() ?: "APP").take(3).uppercase(Locale.US)
                "bluetooth" -> "BT"
                "sleep" -> "DND"
                else -> "PTR"
            }
            if (type == "bluetooth") {
                val grp = item["animaicon"]?.toString()
                val strip = grp?.let { findSubFolder(project.subFolderImages, it) }
                val bmp = strip?.let { findStripGlyph(it, "1") ?: findStripGlyph(it, "0") }?.let { decodePngOrBmp(it) }
                if (bmp != null) {
                    canvas.drawBitmap(bmp, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                    bmp.recycle()
                    return
                }
            }
            if (type == "multimeter") {
                val startA = ((item["startangle"] as? Number)?.toFloat() ?: 0f) - 90f
                val endA = ((item["endangle"] as? Number)?.toFloat() ?: 270f) - 90f
                val arcP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 3f; color = fg
                }
                canvas.drawArc(rect, startA, (endA - startA).coerceAtLeast(30f), false, arcP)
                val rad = Math.toRadians((startA + (endA - startA) * 0.65f).toDouble())
                val cx = rect.centerX(); val cy = rect.centerY()
                val r = min(w, h) * 0.42f
                canvas.drawLine(cx, cy, (cx + kotlin.math.cos(rad) * r).toFloat(), (cy + kotlin.math.sin(rad) * r).toFloat(), arcP)
                return
            }
            canvas.drawRoundRect(rect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, Color.red(fg), Color.green(fg), Color.blue(fg)) })
            canvas.drawRoundRect(rect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = fg })
            canvas.drawText(badgeText, rect.centerX(), rect.centerY() + 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fg; textSize = (min(w, h) * 0.36f).coerceIn(7f, 14f); textAlign = Paint.Align.CENTER; isFakeBoldText = true
            })
            return
        }

        val folder = item["font"]?.toString()
        val strip = folder?.let { findSubFolder(project.subFolderImages, it) }
        if (strip == null) {
            if (type == "redpoint") {
                val fg = parseColorHex(item["bgcolor"]?.toString(), Color.RED)
                canvas.drawCircle(x + w / 2f, y + h / 2f, min(w, h) / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg })
                return
            }
            val rect = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
            val fg = parseColorHex(item["fgcolor"]?.toString(), Color.WHITE)
            canvas.drawRoundRect(rect, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(140, Color.red(fg), Color.green(fg), Color.blue(fg))
            })
            canvas.drawText(type.take(5).uppercase(Locale.US), rect.centerX(), rect.centerY() + 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fg; textSize = (h * 0.55f).coerceIn(7f, 14f); textAlign = Paint.Align.CENTER
            })
            return
        }

        if (type == "week" || type == "month" || type == "apm" || type == "redpoint") {
            val key = when (type) {
                "week" -> "en_wed"
                "month" -> "en_sept"
                "apm" -> if (hour24 < 12) "en_am" else "en_pm"
                else -> "0"
            }
            val imgBytes = findStripGlyph(strip, key)
                ?: (if (type == "apm") findStripGlyph(strip, if (hour24 < 12) "am" else "pm") else null)
                ?: strip.values.firstOrNull() ?: return
            val bmp = decodePngOrBmp(imgBytes) ?: return
            val gw = (bmp.width * sx).coerceAtLeast(1f)
            val gh = (bmp.height * sy).coerceAtLeast(1f)
            canvas.drawBitmap(bmp, null, RectF(x.toFloat(), y.toFloat(), x + gw, y + gh), Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
            return
        }

        val sample = when (type) {
            "time" -> String.format(Locale.US, "%02d:%02d", hour24, min)
            "hour" -> String.format(Locale.US, "%02d", hour24)
            "hourhi" -> (hour24 / 10).toString()
            "hourlo" -> (hour24 % 10).toString()
            "min" -> String.format(Locale.US, "%02d", min)
            "minhi" -> (min / 10).toString()
            "minlo" -> (min % 10).toString()
            "second" -> String.format(Locale.US, "%02d", sec)
            "date" -> "12/30"
            "day" -> "30"
            "year" -> "2026"
            "step" -> steps.toString()
            "calorie" -> "248"
            "heartrate" -> hr.toString()
            "distance" -> "4.8"
            "battery" -> if (((item["fontnum"] as? Number)?.toInt() ?: 11) <= 10) battery.toString() else "$battery%"
            "weather" -> {
                val style = (item["style"] as? Number)?.toInt() ?: 2
                val unitChar = if (style == 3) '\uE002' else '\uE001'
                val unitKey = if (style == 3) "12" else "11"
                if (findStripGlyph(strip, unitKey) != null) "$tempC$unitChar" else "$tempC"
            }
            else -> "0"
        }

        val glyphs = mutableListOf<Bitmap>()
        for (ch in sample) {
            val gKey = when (ch) {
                in '0'..'9' -> ch.toString()
                ':', '/', '%', '.', '-', '°' -> "10"
                '\uE001' -> "11"
                '\uE002' -> "12"
                else -> continue
            }
            val gBytes = findStripGlyph(strip, gKey) ?: continue
            decodePngOrBmp(gBytes)?.let { glyphs.add(it) }
        }
        if (glyphs.isEmpty()) return

        val totalW = glyphs.sumOf { (it.width * sx).roundToInt().coerceAtLeast(1) }
        val align = item["align"]?.toString()?.lowercase(Locale.US) ?: "left"
        var curX = when (align) {
            "center" -> x + ((w - totalW) / 2f)
            "right" -> x + (w - totalW).toFloat()
            else -> x.toFloat()
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (g in glyphs) {
            val gw = (g.width * sx).coerceAtLeast(1f)
            val gh = (g.height * sy).coerceAtLeast(1f)
            canvas.drawBitmap(g, null, RectF(curX, y.toFloat(), curX + gw, y + gh), paint)
            curX += gw
            g.recycle()
        }
    }

    private fun drawProjectHand(
        canvas: Canvas,
        project: ImportedWatchProject,
        fileName: String?,
        pivotX: Float,
        pivotY: Float,
        anchorX: Float,
        anchorY: Float,
        scale: Float,
        angleDeg: Float
    ) {
        if (fileName.isNullOrBlank()) return
        val bytes = findRootImage(project.rootImages, fileName) ?: return
        val bmp = decodePngOrBmp(bytes) ?: return
        val m = Matrix()
        m.postScale(scale, scale)
        m.postTranslate(-pivotX, -pivotY)
        m.postRotate(angleDeg)
        m.postTranslate(anchorX, anchorY)
        canvas.drawBitmap(bmp, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
    }

    private fun inferSourceDimensions(
        deviceId: String,
        items: List<Map<*, *>>,
        rootImages: Map<String, ByteArray>,
        bgName: String?
    ): Pair<Int, Int> {
        KNOWN_DEVICE_DIMS[deviceId.uppercase(Locale.US)]?.let { return it }
        val watchItem = items.firstOrNull { it["widget"]?.toString() == "watch" }
        val ww = (watchItem?.get("w") as? Number)?.toInt() ?: 0
        val wh = (watchItem?.get("h") as? Number)?.toInt() ?: 0
        if (ww >= 120 && wh >= 120) return ww to wh

        if (!bgName.isNullOrBlank()) {
            findRootImage(rootImages, bgName)?.let { pngOrBmpBounds(it) }?.let { return it }
        }
        return NativeIwfBuilder.ID206_WIDTH to NativeIwfBuilder.ID206_HEIGHT
    }

    private fun pngOrBmpBounds(bytes: ByteArray): Pair<Int, Int>? {
        // PNG IHDR at offset 16..23 (BE)
        if (bytes.size >= 24 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) {
            val w = readU32BE(bytes, 16)
            val h = readU32BE(bytes, 20)
            if (w > 0 && h > 0) return w to h
        }
        // BMP DIB header at offset 18..25 (LE)
        if (bytes.size >= 26 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
            val w = readU32LE(bytes, 18)
            val h = kotlin.math.abs(readU32LE(bytes, 22))
            if (w > 0 && h > 0) return w to h
        }
        return null
    }

    private fun decodePngOrBmp(bytes: ByteArray): Bitmap? =
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    private fun findRootImage(rootImages: Map<String, ByteArray>, name: String): ByteArray? {
        val clean = stripCloudDialSuffix(name)
        return rootImages.entries.firstOrNull {
            it.key.equals(name, ignoreCase = true) || stripCloudDialSuffix(it.key).equals(clean, ignoreCase = true)
        }?.value
    }

    private fun findSubFolder(
        subFolders: Map<String, Map<String, ByteArray>>,
        folder: String
    ): Map<String, ByteArray>? =
        subFolders.entries.firstOrNull { it.key.equals(folder, ignoreCase = true) }?.value

    private fun findStripGlyph(strip: Map<String, ByteArray>, key: String): ByteArray? =
        strip[key]
            ?: strip.entries.firstOrNull { stripCloudDialSuffix(it.key).equals(key, ignoreCase = true) }?.value

    fun stripCloudDialSuffix(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot >= 0) fileName.substring(0, dot) else fileName
        val ext = if (dot >= 0) fileName.substring(dot) else ""
        val cleanStem = stem
            .removeSuffix("_24bit").removeSuffix("_24BIT")
            .removeSuffix("_lz").removeSuffix("_LZ")
            .removeSuffix("_4bit").removeSuffix("_4BIT")
        return cleanStem + ext
    }

    private fun scaleIntField(map: MutableMap<String, Any?>, key: String, scale: Double) {
        val num = map[key] as? Number ?: return
        map[key] = (num.toDouble() * scale).roundToInt()
    }

    private fun parseColorHex(raw: String?, fallback: Int): Int {
        if (raw.isNullOrBlank()) return fallback
        val clean = raw.trim().removePrefix("0x").removePrefix("0X").removePrefix("#")
        return runCatching {
            val v = clean.toLong(16)
            if (clean.length <= 6) (0xFF000000L or v).toInt() else v.toInt()
        }.getOrDefault(fallback)
    }

    private fun matchesAt(data: ByteArray, offset: Int, magic: ByteArray): Boolean {
        if (offset < 0 || offset + magic.size > data.size) return false
        for (i in magic.indices) {
            if (data[offset + i] != magic[i]) return false
        }
        return true
    }

    private fun readNullTerminatedAscii(data: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(data.size)
        while (end < limit && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, StandardCharsets.US_ASCII)
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32LE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun readU32BE(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    // -------------------------------------------------------------------------
    // Minimal Pure-JVM JSON Parser & Serializer (avoids Android org.json stubs)
    // -------------------------------------------------------------------------

    internal fun parseJson(text: String): Any? = JsonParser(text).parseValue()

    internal fun stringifyJson(value: Any?): String = buildString {
        appendJson(value, this)
    }

    private fun appendJson(value: Any?, sb: StringBuilder) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is Number -> {
                if (value is Double && value % 1.0 == 0.0 && value >= Long.MIN_VALUE && value <= Long.MAX_VALUE) {
                    sb.append(value.toLong())
                } else {
                    sb.append(value)
                }
            }
            is String -> {
                sb.append('"')
                for (ch in value) {
                    when (ch) {
                        '"' -> sb.append("\\\"")
                        '\\' -> sb.append("\\\\")
                        '\b' -> sb.append("\\b")
                        '\u000C' -> sb.append("\\f")
                        '\n' -> sb.append("\\n")
                        '\r' -> sb.append("\\r")
                        '\t' -> sb.append("\\t")
                        else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
                    }
                }
                sb.append('"')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendJson(k.toString(), sb)
                    sb.append(':')
                    appendJson(v, sb)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendJson(item, sb)
                }
                sb.append(']')
            }
            else -> appendJson(value.toString(), sb)
        }
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${src[pos]}' at $pos")
            }
        }

        private fun parseObject(): LinkedHashMap<String, Any?> {
            pos++ // {
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') { pos++; return map }
            while (pos < src.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') { pos++; continue }
                if (pos < src.length && src[pos] == '}') { pos++; return map }
                throw IllegalArgumentException("Expected ',' or '}' at $pos")
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        private fun parseArray(): ArrayList<Any?> {
            pos++ // [
            val list = arrayListOf<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') { pos++; return list }
            while (pos < src.length) {
                list.add(parseValue())
                skipWs()
                if (pos < src.length && src[pos] == ',') { pos++; continue }
                if (pos < src.length && src[pos] == ']') { pos++; return list }
                throw IllegalArgumentException("Expected ',' or ']' at $pos")
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        private fun parseString(): String {
            if (src[pos] != '"') throw IllegalArgumentException("Expected '\"' at $pos")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= src.length) break
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = src.substring(pos, (pos + 4).coerceAtMost(src.length))
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true; pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true; pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val raw = src.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }

        private fun parseBoolean(): Boolean {
            return if (src.startsWith("true", pos)) { pos += 4; true }
            else if (src.startsWith("false", pos)) { pos += 5; false }
            else throw IllegalArgumentException("Invalid boolean at $pos")
        }

        private fun parseNull(): Any? {
            if (src.startsWith("null", pos)) { pos += 4; return null }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
