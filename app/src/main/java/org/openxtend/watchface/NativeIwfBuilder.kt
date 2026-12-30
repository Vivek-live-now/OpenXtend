package org.openxtend.watchface

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.cos
import kotlin.math.sin

data class NativeIwfBundle(
    val baseName: String,
    val rawIwf: ByteArray,
    val compressedIwfLz: ByteArray,
    val width: Int,
    val height: Int,
    val fileCount: Int
) {
    val isSinglePhotoZ: Boolean get() = fileCount == 1 && baseName == "wallpaper"
    val iwfFileName: String get() = if (isSinglePhotoZ) "wallpaper.raw" else "$baseName.iwf"
    val lzFileName: String get() = if (isSinglePhotoZ) "wallpaper.z" else "$baseName.iwf.lz"
    val compressionRatioPercent: Int
        get() = if (rawIwf.isEmpty()) 0 else (100 - (compressedIwfLz.size * 100) / rawIwf.size).coerceAtLeast(0)
}

/**
 * Firmware-native iDO / VeryFit `.iwf` and FastLZ `.iwf.lz` compiler matching
 * `CloudDialMake/make_watch_face.cpp`, `watch_face_rw_head.h`, `bitmap_tool.c`, and
 * `fastlz_util.c` byte-for-byte.
 *
 * Verified against real `f283.iwf` (`VeryEmulate/FORMAT_SPEC.md`) and boAt Xtend `V3 0x001A`
 * (ID206, fw 15, `240×280`, where `douiv6`/`lvgl`/`decode_jpg` are all 0 -> plain `RAW\0` RGB565 BE).
 */
object NativeIwfBuilder {

    const val ID206_WIDTH = 240
    const val ID206_HEIGHT = 280
    const val PREVIEW_WIDTH = 168
    const val PREVIEW_HEIGHT = 196

    const val CONTAINER_VERSION = 1
    const val TOC_ENTRY_SIZE = 40
    const val TOC_NAME_MAX = 30
    const val RAW_HEADER_SIZE = 16
    const val FORMAT_ARGB565 = 0x85
    const val FORMAT_MONO4 = 102
    const val ALPHA_NONE = 0x00
    const val ALPHA_MONO4 = 0x66

    /**
     * Pure-Kotlin `RAW\0` encoder matching `CloudDialMake/bitmap_tool.c`:
     * - 16 B LE header: `"RAW\0"`, `w:u16`, `h:u16`, `format:u8 (0x85)`, `alpha_format:u8`,
     *   2 B alignment pad, `alpha_data_start_offset:u32`
     * - RGB565 **BIG-ENDIAN** pixel plane (`w * h * 2` bytes)
     * - Optional 4bpp alpha plane (`alpha_format = 0x66`, **high nibble = even pixel, low nibble = odd pixel**)
     */
    fun encodeRawImage(
        width: Int,
        height: Int,
        argbPixels: IntArray,
        forceOpaque: Boolean = false
    ): ByteArray {
        require(width > 0 && height > 0) { "Invalid RAW image dimensions ${width}x$height" }
        require(argbPixels.size == width * height) { "Pixel buffer size mismatch" }

        val hasAlpha = !forceOpaque && argbPixels.any { ((it ushr 24) and 0xFF) < 255 }
        val rgbPlaneSize = width * height * 2
        val rowAlphaBytes = (width + 1) / 2
        val alphaPlaneSize = if (hasAlpha) rowAlphaBytes * height else 0
        val out = ByteArray(RAW_HEADER_SIZE + rgbPlaneSize + alphaPlaneSize)

        // Header ("RAW\0" + LE fields)
        out[0] = 'R'.code.toByte()
        out[1] = 'A'.code.toByte()
        out[2] = 'W'.code.toByte()
        out[3] = 0x00
        writeU16LE(out, 4, width)
        writeU16LE(out, 6, height)
        out[8] = FORMAT_ARGB565.toByte()
        out[9] = if (hasAlpha) ALPHA_MONO4.toByte() else ALPHA_NONE.toByte()
        out[10] = 0x00
        out[11] = 0x00
        writeU32LE(out, 12, if (hasAlpha) rgbPlaneSize else 0)

        // RGB565 BE plane
        var rgbOff = RAW_HEADER_SIZE
        for (px in argbPixels) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val rgb565 = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or ((b and 0xF8) ushr 3)
            out[rgbOff++] = ((rgb565 ushr 8) and 0xFF).toByte()
            out[rgbOff++] = (rgb565 and 0xFF).toByte()
        }

        // Optional 4bpp alpha plane: high nibble = even x, low nibble = odd x (bitmap_tool.c:420)
        if (hasAlpha) {
            var aOff = RAW_HEADER_SIZE + rgbPlaneSize
            for (y in 0 until height) {
                val rowBase = y * width
                var x = 0
                while (x < width) {
                    val a0 = (argbPixels[rowBase + x] ushr 24) and 0xFF
                    val a1 = if (x + 1 < width) (argbPixels[rowBase + x + 1] ushr 24) and 0xFF else 0
                    out[aOff++] = ((a0 and 0xF0) or ((a1 ushr 4) and 0x0F)).toByte()
                    x += 2
                }
            }
        }
        return out
    }

    /**
     * Pure-Kotlin `MONO4` (`format = 102`, 4bpp grayscale) encoder matching
     * `CloudDialMake/bitmap_tool.c`'s `get_mono4_pixel_buff`:
     * - 16 B LE header: `"RAW\0"`, `w:u16`, `h:u16`, `format:u8 (102)`, `alpha_format:u8 (0)`,
     *   2 B pad, `alpha_data_start_offset:u32 (0)`
     * - High nibble = even x, low nibble = odd x.
     */
    fun encodeMono4Image(
        width: Int,
        height: Int,
        argbPixels: IntArray
    ): ByteArray {
        require(width > 0 && height > 0) { "Invalid MONO4 image dimensions ${width}x$height" }
        require(argbPixels.size == width * height) { "Pixel buffer size mismatch" }
        val rowBytes = (width + 1) / 2
        val out = ByteArray(RAW_HEADER_SIZE + rowBytes * height)
        out[0] = 'R'.code.toByte()
        out[1] = 'A'.code.toByte()
        out[2] = 'W'.code.toByte()
        out[3] = 0x00
        writeU16LE(out, 4, width)
        writeU16LE(out, 6, height)
        out[8] = FORMAT_MONO4.toByte()
        out[9] = ALPHA_NONE.toByte()
        out[10] = 0x00
        out[11] = 0x00
        writeU32LE(out, 12, 0)

        fun luma(px: Int): Int {
            val a = (px ushr 24) and 0xFF
            val r = (((px ushr 16) and 0xFF) * a) / 255
            val g = (((px ushr 8) and 0xFF) * a) / 255
            val b = ((px and 0xFF) * a) / 255
            return ((r * 30 + g * 59 + b * 11) / 100).coerceIn(0, 255)
        }

        var off = RAW_HEADER_SIZE
        for (y in 0 until height) {
            val rowBase = y * width
            var x = 0
            while (x < width) {
                val g0 = luma(argbPixels[rowBase + x])
                val g1 = if (x + 1 < width) luma(argbPixels[rowBase + x + 1]) else 0
                out[off++] = ((g0 and 0xF0) or ((g1 ushr 4) and 0x0F)).toByte()
                x += 2
            }
        }
        return out
    }

    /**
     * Pure-Kotlin flat `iwf\0` container packer matching `CloudDialMake/make_watch_face.cpp`.
     */
    fun packIwfContainer(entries: List<Pair<String, ByteArray>>): ByteArray {
        val headerSize = 8
        val tocSize = entries.size * TOC_ENTRY_SIZE
        val dataStart = headerSize + tocSize
        val totalData = entries.sumOf { it.second.size }
        val out = ByteArray(dataStart + totalData)

        out[0] = 'i'.code.toByte()
        out[1] = 'w'.code.toByte()
        out[2] = 'f'.code.toByte()
        out[3] = 0x00
        writeU16LE(out, 4, CONTAINER_VERSION)
        writeU16LE(out, 6, entries.size)

        var tocOff = headerSize
        var dataOff = dataStart
        for ((name, blob) in entries) {
            val nameBytes = name.toByteArray(StandardCharsets.US_ASCII)
            val copyLen = nameBytes.size.coerceAtMost(TOC_NAME_MAX - 1)
            System.arraycopy(nameBytes, 0, out, tocOff, copyLen)
            // Bytes [tocOff+30..31] stay 0x00 (C struct alignment padding)
            writeU32LE(out, tocOff + 32, dataOff)
            writeU32LE(out, tocOff + 36, blob.size)
            System.arraycopy(blob, 0, out, dataOff, blob.size)
            tocOff += TOC_ENTRY_SIZE
            dataOff += blob.size
        }
        return out
    }

    /**
     * Pure-Kotlin `MONO4` (`format = 102`, 4bpp grayscale) encoder matching
     * `CloudDialMake/bitmap_tool.c`'s `get_mono4_pixel_buff`:
     * - 16 B LE header: `"RAW\0"`, `w:u16`, `h:u16`, `format:u8 (102)`, `alpha_format:u8 (0)`,
     *   2 B pad, `alpha_data_start_offset:u32 (0)`
     * - High nibble = even x, low nibble = odd x.
     */
    fun encodeMono4Image(
        width: Int,
        height: Int,
        argbPixels: IntArray
    ): ByteArray {
        require(width > 0 && height > 0) { "Invalid MONO4 image dimensions ${width}x$height" }
        require(argbPixels.size == width * height) { "Pixel buffer size mismatch" }
        val rowBytes = (width + 1) / 2
        val out = ByteArray(RAW_HEADER_SIZE + rowBytes * height)
        out[0] = 'R'.code.toByte()
        out[1] = 'A'.code.toByte()
        out[2] = 'W'.code.toByte()
        out[3] = 0x00
        writeU16LE(out, 4, width)
        writeU16LE(out, 6, height)
        out[8] = FORMAT_MONO4.toByte()
        out[9] = ALPHA_NONE.toByte()
        out[10] = 0x00
        out[11] = 0x00
        writeU32LE(out, 12, 0)

        fun luma(px: Int): Int {
            val a = (px ushr 24) and 0xFF
            val r = (((px ushr 16) and 0xFF) * a) / 255
            val g = (((px ushr 8) and 0xFF) * a) / 255
            val b = ((px and 0xFF) * a) / 255
            return ((r * 30 + g * 59 + b * 11) / 100).coerceIn(0, 255)
        }

        var off = RAW_HEADER_SIZE
        for (y in 0 until height) {
            val rowBase = y * width
            var x = 0
            while (x < width) {
                val g0 = luma(argbPixels[rowBase + x])
                val g1 = if (x + 1 < width) luma(argbPixels[rowBase + x + 1]) else 0
                out[off++] = ((g0 and 0xF0) or ((g1 ushr 4) and 0x0F)).toByte()
                x += 2
            }
        }
        return out
    }

    /**
     * Pure-Kotlin builder producing an analog-hands `iwf\0` + `.iwf.lz` bundle matching the
     * exact verified `f283.iwf` schema (`iwf.json`, `font.json`, `bg.png`, `preview.png`,
     * `h.png`, `m.png`, `ss.png`).
     */
    fun buildAnalogBundle(
        baseName: String,
        width: Int = ID206_WIDTH,
        height: Int = ID206_HEIGHT,
        bgArgb: IntArray,
        previewWidth: Int = PREVIEW_WIDTH,
        previewHeight: Int = PREVIEW_HEIGHT,
        previewFileName: String = "preview.png",
        previewArgb: IntArray,
        hourW: Int, hourH: Int, hourPivotX: Int, hourPivotY: Int, hourArgb: IntArray,
        minW: Int, minH: Int, minPivotX: Int, minPivotY: Int, minArgb: IntArray,
        secW: Int, secH: Int, secPivotX: Int, secPivotY: Int, secArgb: IntArray,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        val safeName = WatchFaceGenerator.sanitizeFileName(baseName).take(16).ifBlank { "custom1" }
        val cx = width / 2
        val cy = height / 2
        val iwfJson = """
            {
              "version": 1,
              "clouddialversion": 3,
              "preview": "$previewFileName",
              "name": "$safeName",
              "author": "OpenXtend",
              "description": "ID206",
              "deviceId": "ID206",
              "bluetooth": false,
              "disturb": false,
              "battery": false,
              "environment": "Production",
              "item": [
                {
                  "widget": "watch",
                  "type": "time",
                  "x": 0,
                  "y": 0,
                  "w": $width,
                  "h": $height,
                  "stepless_rotation": 0,
                  "second": "ss.png",
                  "fgcolor": "0xFFFFFFFF",
                  "seccenterx": $secPivotX,
                  "seccentery": $secPivotY,
                  "secanchorx": $cx,
                  "secanchory": $cy,
                  "minute": "m.png",
                  "mincenterx": $minPivotX,
                  "mincentery": $minPivotY,
                  "minanchorx": $cx,
                  "minanchory": $cy,
                  "hour": "h.png",
                  "hourcenterx": $hourPivotX,
                  "hourcentery": $hourPivotY,
                  "houranchorx": $cx,
                  "houranchory": $cy
                }
              ],
              "bkground": "bg.png"
            }
        """.trimIndent()
        val fontJson = """{"item":[]}"""

        val entries = listOf(
            "iwf.json" to iwfJson.toByteArray(StandardCharsets.UTF_8),
            "font.json" to fontJson.toByteArray(StandardCharsets.UTF_8),
            "bg.png" to encodeRawImage(width, height, bgArgb, forceOpaque = true),
            previewFileName to encodeRawImage(previewWidth, previewHeight, previewArgb, forceOpaque = true),
            "h.png" to encodeRawImage(hourW, hourH, hourArgb, forceOpaque = false),
            "m.png" to encodeRawImage(minW, minH, minArgb, forceOpaque = false),
            "ss.png" to encodeRawImage(secW, secH, secArgb, forceOpaque = false)
        )
        val rawIwf = packIwfContainer(entries)
        val compressed = FastLz.compressBlocks(rawIwf, blockSize)
        return NativeIwfBundle(
            baseName = safeName,
            rawIwf = rawIwf,
            compressedIwfLz = compressed,
            width = width,
            height = height,
            fileCount = entries.size
        )
    }

    /**
     * Picks a short unique watch-face filename (e.g. `neko_1.iwf.lz`, `solar_2.iwf.lz`) that does
     * not collide with any face currently installed on the watch (`V3 0x0006` strips `.lz` -> `.iwf`).
     * Allows multiple custom watch faces to live side by side in the watch's extra dial slots!
     */
    fun suggestUniqueDialName(
        baseName: String,
        existingDialNames: Collection<String>,
        extension: String = ".iwf.lz"
    ): String {
        val words = WatchFaceGenerator.sanitizeFileName(baseName)
            .split('_')
            .filter { it.isNotBlank() }
        val cleanBase = buildString {
            for (word in words) {
                if (isEmpty()) {
                    append(word.take(8))
                } else if (length + 1 + word.length <= 12) {
                    append('_').append(word)
                } else {
                    break
                }
            }
        }.ifBlank { "oxface" }
        val taken = existingDialNames.map { it.lowercase().removeSuffix(".lz") }.toSet()
        for (i in 1..99) {
            val stem = "${cleanBase}_$i"
            if ("$stem.iwf" !in taken) {
                return "$stem$extension"
            }
        }
        return "${cleanBase}_${System.currentTimeMillis() % 1000}$extension"
    }

    /**
     * Renders a native **240×280** (boAt Xtend ID206) dial matching the selected [WatchFaceStyle]:
     * - [WatchFaceStyle.DESIGNER_SHOWCASE]: illustrated **Neko Peek** cyber-cat + 3D gradient digits + all live widgets
     * - [WatchFaceStyle.ANALOG_CLASSIC]: camera-verified `watch`/`time` hands (`h.png`, `m.png`, `ss.png`) + optional live complications
     * - [WatchFaceStyle.DIGITAL_STACKED]: `witch2.iwf.lz`-exact stacked `hour`/`min` + all enabled widgets
     * - [WatchFaceStyle.DIGITAL_CENTER]: centered `hour` : `min` + all enabled widgets
     * - [WatchFaceStyle.HUD_TACTICAL]: tactical grid HUD with `hour` : `min` + all enabled widgets
     *
     * Note (hardware-verified on boAt Xtend `fw 15`): firmware ignores `fgcolor` tinting on
     * `format=0x85` glyphs and renders their RGB565 plane directly. Every glyph is therefore baked
     * with real multi-color RGB565 gradients/glow/shadow and emitted with `"fgrender":"0x0"`.
     */
    fun buildFromWatchFaceConfig(
        config: WatchFaceConfig,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE,
        customPhoto: Bitmap? = null,
        previewWidth: Int = PREVIEW_WIDTH,
        previewHeight: Int = PREVIEW_HEIGHT,
        previewFileName: String = "preview.png"
    ): NativeIwfBundle {
        return when (config.style) {
            WatchFaceStyle.ANALOG_CLASSIC -> buildNativeAnalogFromConfig(
                config = config,
                blockSize = blockSize,
                previewWidth = previewWidth,
                previewHeight = previewHeight,
                previewFileName = previewFileName
            )
            WatchFaceStyle.DESIGNER_SHOWCASE,
            WatchFaceStyle.SAIYAN_AURA,
            WatchFaceStyle.KAWAII_BEAM,
            WatchFaceStyle.PHOTO_WALLPAPER,
            WatchFaceStyle.DIGITAL_STACKED,
            WatchFaceStyle.DIGITAL_CENTER,
            WatchFaceStyle.HUD_TACTICAL -> buildNativeDigitalFromConfig(
                config = config,
                blockSize = blockSize,
                customPhoto = customPhoto,
                previewWidth = previewWidth,
                previewHeight = previewHeight,
                previewFileName = previewFileName
            )
        }
    }

    /**
     * Pure-Kotlin builder producing a native digital `iwf\0` + `.iwf.lz` bundle matching the
     * verified `witch2.iwf.lz` / `f283.iwf` schemas (`hour`, `min`, optional `date`, `week`, `step`).
     */
    fun buildDigitalBundle(
        baseName: String,
        iwfJson: String,
        fontJson: String,
        width: Int = ID206_WIDTH,
        height: Int = ID206_HEIGHT,
        bgArgb: IntArray,
        previewWidth: Int = PREVIEW_WIDTH,
        previewHeight: Int = PREVIEW_HEIGHT,
        previewFileName: String = "preview.png",
        previewArgb: IntArray,
        extraRawEntries: List<Pair<String, ByteArray>>,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        val safeName = WatchFaceGenerator.sanitizeFileName(baseName).take(16).ifBlank { "custom1" }
        val entries = mutableListOf<Pair<String, ByteArray>>(
            "iwf.json" to iwfJson.toByteArray(StandardCharsets.UTF_8),
            "font.json" to fontJson.toByteArray(StandardCharsets.UTF_8),
            "bg.png" to encodeRawImage(width, height, bgArgb, forceOpaque = true),
            previewFileName to encodeRawImage(previewWidth, previewHeight, previewArgb, forceOpaque = true)
        )
        entries.addAll(extraRawEntries)
        val rawIwf = packIwfContainer(entries)
        val compressed = FastLz.compressBlocks(rawIwf, blockSize)
        return NativeIwfBundle(
            baseName = safeName,
            rawIwf = rawIwf,
            compressedIwfLz = compressed,
            width = width,
            height = height,
            fileCount = entries.size
        )
    }

    private fun buildNativeDigitalFromConfig(
        config: WatchFaceConfig,
        blockSize: Int,
        customPhoto: Bitmap? = null,
        previewWidth: Int = PREVIEW_WIDTH,
        previewHeight: Int = PREVIEW_HEIGHT,
        previewFileName: String = "preview.png"
    ): NativeIwfBundle {
        val w = ID206_WIDTH
        val h = ID206_HEIGHT
        val cx = w / 2f
        val safeName = WatchFaceGenerator.sanitizeFileName(config.name.ifBlank { "openxtend1" })
            .take(16)
            .ifBlank { "custom1" }
        val primary = parseColorSafe(config.primaryColorHex, Color.rgb(0, 229, 255))
        val secondary = parseColorSafe(config.secondaryColorHex, Color.rgb(240, 244, 248))
        val bgTop = parseColorSafe(config.bgTopHex, Color.rgb(6, 10, 16))
        val bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK)
        val mutedColor = Color.rgb(139, 148, 158)
        val heartRed = Color.rgb(255, 88, 110)
        val flameOrange = Color.rgb(255, 168, 76)
        val distCyan = Color.rgb(100, 232, 255)

        val showDate = WatchFaceWidget.DATE in config.enabledWidgets
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets
        val showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets
        val showWeather = WatchFaceWidget.WEATHER in config.enabledWidgets
        val showCalories = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showDistance = WatchFaceWidget.DISTANCE in config.enabledWidgets
        val showSeconds = config.showSeconds
        val showAmPm = !config.is24Hour
        val isDesigner = config.style == WatchFaceStyle.DESIGNER_SHOWCASE
        val isSaiyan = config.style == WatchFaceStyle.SAIYAN_AURA
        val isKawaii = config.style == WatchFaceStyle.KAWAII_BEAM
        val isPhoto = config.style == WatchFaceStyle.PHOTO_WALLPAPER
        val label = config.customLabel.trim().take(14).uppercase().ifBlank {
            when {
                isDesigner -> "NEKO"
                isSaiyan -> "Z POWER"
                isKawaii -> "MOCHI"
                isPhoto -> "MOMENT"
                else -> "OPENXTEND"
            }
        }

        val bgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bgBmp)
        val boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

        // Layout coordinates per style
        val digitW: Int
        val digitH: Int
        val hourX: Int; val hourY: Int
        val minX: Int; val minY: Int
        val secX: Int; val secY: Int; val secW: Int; val secH: Int
        val apmX: Int; val apmY: Int
        val dateX: Int; val dateY: Int
        val weekX: Int; val weekY: Int
        val batX: Int; val batY: Int
        val stepX: Int; val stepY: Int
        val hrX: Int; val hrY: Int
        var calX: Int = -1; var calY: Int = -1
        var distX: Int = -1; var distY: Int = -1
        var wxX: Int = -1; var wxY: Int = -1
        val previewHourPos: Pair<Float, Float>
        val previewMinPos: Pair<Float, Float>
        val previewTimeSize: Float

        when (config.style) {
            WatchFaceStyle.DESIGNER_SHOWCASE -> {
                val trayRight = when {
                    showCalories -> 1
                    showWeather -> 2
                    showDistance -> 3
                    else -> 0
                }
                drawNekoPeekArtwork(
                    canvas = canvas,
                    width = w,
                    height = h,
                    primary = primary,
                    secondary = secondary,
                    bgTop = bgTop,
                    bgBottom = bgBottom,
                    label = label,
                    showSteps = showSteps,
                    showHr = showHr,
                    showBattery = showBattery,
                    showWeather = trayRight == 2,
                    showCalories = trayRight == 1,
                    showDistance = trayRight == 3,
                    animFrame = 0
                )
                digitW = 38; digitH = 58
                hourX = 18; hourY = 48
                minX = 108; minY = 48
                secX = 192; secY = 74; secW = 14; secH = 22
                apmX = 192; apmY = 52
                dateX = 18; dateY = 14
                weekX = 86; weekY = 14
                batX = 176; batY = 14
                stepX = 36; stepY = 236
                hrX = 114; hrY = 236
                if (trayRight == 1) { calX = 184; calY = 236 }
                if (trayRight == 2) { wxX = 184; wxY = 236 }
                if (trayRight == 3) { distX = 184; distY = 236 }
                previewHourPos = 56f to 95f
                previewMinPos = 146f to 95f
                previewTimeSize = 44f
            }

            WatchFaceStyle.SAIYAN_AURA -> {
                drawSaiyanAuraArtwork(
                    canvas = canvas,
                    width = w,
                    height = h,
                    primary = primary,
                    secondary = secondary,
                    bgTop = bgTop,
                    bgBottom = bgBottom,
                    label = label,
                    showSteps = showSteps,
                    showHr = showHr,
                    showBattery = showBattery,
                    showWeather = showWeather,
                    showCalories = showCalories,
                    showDistance = showDistance,
                    animFrame = if (config.animateArtwork) 0 else 1
                )
                digitW = 36; digitH = 54
                hourX = 50; hourY = 74
                minX = 50; minY = 142
                secX = 8; secY = 138; secW = 14; secH = 22
                apmX = 8; apmY = 112
                dateX = 110; dateY = 48
                weekX = 62; weekY = 48
                batX = 7; batY = 20
                stepX = 146; stepY = 226
                hrX = 14; hrY = 244
                if (showCalories) { calX = 76; calY = 248 }
                if (showDistance) { distX = 146; distY = 248 }
                if (showWeather) { wxX = 104; wxY = 4 }
                previewHourPos = 86f to 118f
                previewMinPos = 86f to 186f
                previewTimeSize = 46f
            }

            WatchFaceStyle.KAWAII_BEAM -> {
                drawKawaiiBeamArtwork(
                    canvas = canvas,
                    width = w,
                    height = h,
                    primary = primary,
                    secondary = secondary,
                    bgTop = bgTop,
                    bgBottom = bgBottom,
                    label = label,
                    showSteps = showSteps,
                    showHr = showHr,
                    showBattery = showBattery,
                    showWeather = showWeather,
                    showCalories = showCalories,
                    showDistance = showDistance
                )
                digitW = 36; digitH = 54
                hourX = 52; hourY = 98
                minX = 136; minY = 98
                secX = 204; secY = 122; secW = 13; secH = 20
                apmX = 200; apmY = 98
                dateX = 116; dateY = 74
                weekX = 68; weekY = 74
                batX = 120; batY = 12
                stepX = 34; stepY = 12
                hrX = 34; hrY = 38
                if (showWeather) { wxX = 34; wxY = 64 }
                if (showCalories) { calX = 16; calY = 248 }
                if (showDistance) { distX = 182; distY = 248 }
                previewHourPos = 88f to 144f
                previewMinPos = 172f to 144f
                previewTimeSize = 44f
            }

            WatchFaceStyle.PHOTO_WALLPAPER -> {
                val pillTop = when (config.photoPosition) {
                    1 -> 98f
                    2 -> 154f
                    else -> 40f
                }
                val trayRight = when {
                    showCalories -> 1
                    showWeather -> 2
                    showDistance -> 3
                    else -> 0
                }
                drawPhotoWallpaperArtwork(
                    canvas = canvas,
                    width = w,
                    height = h,
                    primary = primary,
                    secondary = secondary,
                    bgTop = bgTop,
                    bgBottom = bgBottom,
                    label = label,
                    customPhoto = customPhoto,
                    photoPosition = config.photoPosition,
                    showSteps = showSteps,
                    showHr = showHr,
                    showBattery = showBattery,
                    showWeather = trayRight == 2,
                    showCalories = trayRight == 1,
                    showDistance = trayRight == 3
                )
                val py = pillTop.toInt()
                digitW = 38; digitH = 56
                hourX = 20; hourY = py + 8
                minX = 110; minY = py + 8
                secX = 192; secY = py + 32; secW = 14; secH = 22
                apmX = 192; apmY = py + 12
                dateX = 18; dateY = 14
                weekX = 86; weekY = 14
                batX = 176; batY = 14
                stepX = 34; stepY = 238
                hrX = 112; hrY = 238
                if (trayRight == 1) { calX = 182; calY = 238 }
                if (trayRight == 2) { wxX = 182; wxY = 238 }
                if (trayRight == 3) { distX = 182; distY = 238 }
                previewHourPos = 58f to (pillTop + 53f)
                previewMinPos = 148f to (pillTop + 53f)
                previewTimeSize = 44f
            }

            WatchFaceStyle.DIGITAL_STACKED -> {
                drawBgGradient(canvas, w, h, bgTop, bgBottom)
                canvas.drawRoundRect(
                    RectF(8f, 8f, w - 8f, h - 8f), 24f, 24f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; strokeWidth = 2f
                        color = withAlpha(primary, 95)
                    }
                )
                canvas.drawRoundRect(
                    RectF(cx - 38f, 127f, cx + 38f, 130f), 2f, 2f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(primary, 160) }
                )
                if (showSeconds) {
                    val pill = RectF(186f, 152f, 224f, 184f)
                    canvas.drawRoundRect(pill, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(18, 24, 34) })
                    canvas.drawRoundRect(pill, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; strokeWidth = 1.2f; color = withAlpha(primary, 150)
                    })
                }
                if (showSteps) drawFootprintIcon(canvas, 28f, 224f, primary)
                if (showHr) drawHeartIcon(canvas, 102f, 224f, heartRed)
                if (showCalories) drawFlameIcon(canvas, 174f, 224f, flameOrange)
                else if (showWeather) drawSunIcon(canvas, 174f, 224f, secondary)
                else if (showDistance) drawPinIcon(canvas, 174f, 224f, distCyan)
                if (showBattery) drawMiniBatteryFrame(canvas, 166f, 20f, secondary)
                canvas.drawText(label, cx, 260f, labelPaint(10.5f, withAlpha(primary, 215), boldMono, 0.14f))

                digitW = 54; digitH = 68
                hourX = 56; hourY = 52
                minX = 56; minY = 138
                secX = 191; secY = 157; secW = 14; secH = 22
                apmX = 188; apmY = 82
                dateX = 22; dateY = 16
                weekX = 90; weekY = 16
                batX = 184; batY = 16
                stepX = 40; stepY = 216
                hrX = 114; hrY = 216
                if (showCalories) { calX = 186; calY = 216 }
                else if (showWeather) { wxX = 186; wxY = 216 }
                else if (showDistance) { distX = 186; distY = 216 }
                previewHourPos = 110f to 110f
                previewMinPos = 110f to 196f
                previewTimeSize = 66f
            }

            WatchFaceStyle.DIGITAL_CENTER -> {
                drawBgGradient(canvas, w, h, bgTop, bgBottom)
                canvas.drawCircle(
                    cx, h / 2f - 4f, 108f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; strokeWidth = 2.5f; color = withAlpha(primary, 110)
                    }
                )
                canvas.drawText(label, cx, 46f, labelPaint(10.5f, withAlpha(primary, 220), boldMono, 0.18f))
                val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary }
                canvas.drawCircle(cx, 126f, 4f, colonPaint)
                canvas.drawCircle(cx, 148f, 4f, colonPaint)
                if (showSteps) drawFootprintIcon(canvas, 34f, 206f, primary)
                if (showHr) drawHeartIcon(canvas, 112f, 206f, heartRed)
                if (showCalories) drawFlameIcon(canvas, 174f, 206f, flameOrange)
                else if (showWeather) drawSunIcon(canvas, 174f, 206f, secondary)
                else if (showDistance) drawPinIcon(canvas, 174f, 206f, distCyan)
                if (showBattery) drawMiniBatteryFrame(canvas, 96f, 232f, primary)

                digitW = 40; digitH = 60
                hourX = 30; hourY = 108
                minX = 130; minY = 108
                secX = 106; secY = 172; secW = 14; secH = 20
                apmX = 152; apmY = 172
                dateX = 64; dateY = 66
                weekX = 128; weekY = 66
                batX = 114; batY = 228
                stepX = 46; stepY = 198
                hrX = 124; hrY = 198
                if (showCalories) { calX = 186; calY = 198 }
                else if (showWeather) { wxX = 186; wxY = 198 }
                else if (showDistance) { distX = 186; distY = 198 }
                previewHourPos = 70f to 160f
                previewMinPos = 170f to 160f
                previewTimeSize = 52f
            }

            else -> { // HUD_TACTICAL
                drawBgGradient(canvas, w, h, bgTop, bgBottom)
                val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(primary, 28); strokeWidth = 1f
                }
                var gx = 20f
                while (gx < w) { canvas.drawLine(gx, 0f, gx, h.toFloat(), gridPaint); gx += 20f }
                var gy = 20f
                while (gy < h) { canvas.drawLine(0f, gy, w.toFloat(), gy, gridPaint); gy += 20f }
                val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 3f; color = primary
                }
                val b = 22f; val m = 10f
                canvas.drawLine(m, m, m + b, m, bp); canvas.drawLine(m, m, m, m + b, bp)
                canvas.drawLine(w - m, m, w - m - b, m, bp); canvas.drawLine(w - m, m, w - m, m + b, bp)
                canvas.drawLine(m, h - m, m + b, h - m, bp); canvas.drawLine(m, h - m, m, h - m - b, bp)
                canvas.drawLine(w - m, h - m, w - m - b, h - m, bp); canvas.drawLine(w - m, h - m, w - m, h - m - b, bp)

                canvas.drawText(label, 22f, 34f, labelPaint(12f, primary, boldMono, 0.10f).apply { textAlign = Paint.Align.LEFT })
                if (showBattery) drawMiniBatteryFrame(canvas, 166f, 25f, primary)

                // Framed time card
                val timeRect = RectF(16f, 78f, w - 16f, 162f)
                canvas.drawRoundRect(timeRect, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(175, 12, 18, 24) })
                canvas.drawRoundRect(timeRect, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 1.5f; color = withAlpha(primary, 165)
                })
                val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary }
                canvas.drawCircle(98f, 110f, 3.5f, colonPaint)
                canvas.drawCircle(98f, 132f, 3.5f, colonPaint)

                // 2x2 HUD telemetry cards
                val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 12, 18, 24) }
                val cardStroke1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 1f; color = withAlpha(primary, 120)
                }
                val cardStroke2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 1f; color = withAlpha(secondary, 120)
                }
                val r1 = RectF(16f, 174f, 116f, 214f)
                val r2 = RectF(124f, 174f, 224f, 214f)
                val r3 = RectF(16f, 222f, 116f, 260f)
                val r4 = RectF(124f, 222f, 224f, 260f)
                if (showSteps) {
                    canvas.drawRoundRect(r1, 8f, 8f, cardFill); canvas.drawRoundRect(r1, 8f, 8f, cardStroke1)
                    canvas.drawText("STEPS", 24f, 190f, labelPaint(8.5f, mutedColor, boldMono, 0.08f).apply { textAlign = Paint.Align.LEFT })
                }
                if (showHr) {
                    canvas.drawRoundRect(r2, 8f, 8f, cardFill); canvas.drawRoundRect(r2, 8f, 8f, cardStroke2)
                    drawHeartIcon(canvas, 138f, 186f, heartRed)
                    canvas.drawText("BPM", 148f, 190f, labelPaint(8.5f, mutedColor, boldMono, 0.08f).apply { textAlign = Paint.Align.LEFT })
                }
                if (showCalories || showWeather || showDistance) {
                    val slotTitle = when {
                        showCalories -> "KCAL"
                        showDistance -> "DIST"
                        else -> "TEMP"
                    }
                    canvas.drawRoundRect(r3, 8f, 8f, cardFill); canvas.drawRoundRect(r3, 8f, 8f, cardStroke2)
                    canvas.drawText(slotTitle, 24f, 237f, labelPaint(8.5f, mutedColor, boldMono, 0.08f).apply { textAlign = Paint.Align.LEFT })
                }
                if (showBattery) {
                    canvas.drawRoundRect(r4, 8f, 8f, cardFill); canvas.drawRoundRect(r4, 8f, 8f, cardStroke1)
                    canvas.drawText("PWR", 132f, 237f, labelPaint(8.5f, mutedColor, boldMono, 0.08f).apply { textAlign = Paint.Align.LEFT })
                }

                digitW = 36; digitH = 54
                hourX = 22; hourY = 94
                minX = 104; minY = 94
                secX = 184; secY = 114; secW = 14; secH = 22
                apmX = 182; apmY = 88
                dateX = 20; dateY = 50
                weekX = 166; weekY = 50
                batX = 168; batY = 238
                stepX = 56; stepY = 192
                hrX = 172; hrY = 192
                if (showCalories) { calX = 56; calY = 238 }
                else if (showDistance) { distX = 54; distY = 238 }
                else if (showWeather) { wxX = 62; wxY = 238 }
                previewHourPos = 58f to 142f
                previewMinPos = 140f to 142f
                previewTimeSize = 44f
            }
        }

        // Bake REAL RGB565 vertical-gradient glyphs (fw 15 ignores fgcolor tinting!)
        val pTop = if (isKawaii) Color.rgb(38, 16, 28) else lightenColor(primary, 0.35f)
        val pBot = if (isKawaii) Color.rgb(18, 6, 14) else darkenColor(primary, 0.14f)
        val sTop = if (isKawaii) Color.rgb(52, 22, 38) else lightenColor(secondary, 0.25f)
        val sBot = if (isKawaii) Color.rgb(24, 10, 18) else darkenColor(secondary, 0.10f)
        val statTop = if (isKawaii) Color.WHITE else pTop
        val statBot = if (isKawaii) primary else pBot
        val statWxTop = if (isKawaii) Color.WHITE else sTop
        val statWxBot = if (isKawaii) primary else sBot
        val glowH = when {
            isKawaii -> withAlpha(Color.WHITE, 120)
            isDesigner || isSaiyan || isPhoto -> withAlpha(primary, 130)
            else -> 0
        }
        val glowM = when {
            isKawaii -> withAlpha(Color.WHITE, 120)
            isDesigner || isSaiyan || isPhoto -> withAlpha(secondary, 115)
            else -> 0
        }
        val shadow = when {
            isKawaii -> 0
            isDesigner || isSaiyan || isPhoto -> Color.rgb(20, 8, 16)
            else -> Color.argb(170, 0, 0, 0)
        }

        val extraEntries = mutableListOf<Pair<String, ByteArray>>()
        val fontItems = mutableListOf<String>()
        val items = mutableListOf<String>()

        fontItems.add("""{"name":"num_h","bpp":16,"format":"png"}""")
        for (d in 0..9) {
            extraEntries.add("num_h_$d" to renderColoredGlyphRaw(d.toString(), digitW, digitH, digitH * 0.90f, boldMono, pTop, pBot, shadow, glowH))
        }
        fontItems.add("""{"name":"num_m","bpp":16,"format":"png"}""")
        for (d in 0..9) {
            extraEntries.add("num_m_$d" to renderColoredGlyphRaw(d.toString(), digitW, digitH, digitH * 0.90f, boldMono, sTop, sBot, shadow, glowM))
        }

        items.add("""{"widget":"custom","type":"hour","x":$hourX,"y":$hourY,"w":${digitW * 2},"h":$digitH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_h","fontnum":10}""")
        items.add("""{"widget":"custom","type":"min","x":$minX,"y":$minY,"w":${digitW * 2},"h":$digitH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_m","fontnum":10}""")

        if (showSeconds) {
            fontItems.add("""{"name":"num_sec","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_sec_$d" to renderColoredGlyphRaw(d.toString(), secW, secH, secH * 0.85f, boldMono, pTop, pBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"second","x":$secX,"y":$secY,"w":${secW * 2},"h":$secH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"center","font":"num_sec","fontnum":10}""")
        }

        if (showAmPm) {
            fontItems.add("""{"name":"apm","bpp":16,"format":"png"}""")
            extraEntries.add("apm_am" to renderColoredGlyphRaw("AM", 28, 16, 12.5f, boldMono, pTop, pBot, shadow, 0))
            extraEntries.add("apm_pm" to renderColoredGlyphRaw("PM", 28, 16, 12.5f, boldMono, sTop, sBot, shadow, 0))
            items.add("""{"widget":"custom","type":"apm","x":$apmX,"y":$apmY,"w":28,"h":16,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"center","font":"apm","fontnum":2}""")
        }

        val smW = 10; val smH = 16
        if (showDate) {
            fontItems.add("""{"name":"num_date","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_date_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, sTop, sBot, shadow, 0))
            }
            extraEntries.add("num_date_10" to renderColoredGlyphRaw("/", 8, smH, 13.5f, boldMono, sTop, sBot, shadow, 0))
            items.add("""{"widget":"custom","type":"date","x":$dateX,"y":$dateY,"w":50,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","style":1,"font":"num_date","fontnum":11}""")

            fontItems.add("""{"name":"week","bpp":16,"format":"png"}""")
            val days = listOf(
                "week_en_sun" to "SUN", "week_en_mon" to "MON", "week_en_tue" to "TUE",
                "week_en_wed" to "WED", "week_en_thur" to "THU", "week_en_fri" to "FRI",
                "week_en_sat" to "SAT"
            )
            for ((entryName, labelText) in days) {
                extraEntries.add(entryName to renderColoredGlyphRaw(labelText, 40, smH, 13f, boldMono, pTop, pBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"week","x":$weekX,"y":$weekY,"w":40,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","style":0,"font":"week","fontnum":7}""")
        }

        if (showSteps) {
            fontItems.add("""{"name":"num_step","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_step_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, statTop, statBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"step","x":$stepX,"y":$stepY,"w":52,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_step","fontnum":10}""")
        }

        if (showHr) {
            val hrTop = lightenColor(heartRed, 0.25f)
            val hrBot = darkenColor(heartRed, 0.10f)
            fontItems.add("""{"name":"num_hr","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_hr_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, hrTop, hrBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"heartrate","x":$hrX,"y":$hrY,"w":38,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_hr","fontnum":10}""")
        }

        if (showBattery) {
            fontItems.add("""{"name":"num_bat","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_bat_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, statTop, statBot, shadow, 0))
            }
            extraEntries.add("num_bat_10" to renderColoredGlyphRaw("%", 12, smH, 13f, boldMono, statTop, statBot, shadow, 0))
            items.add("""{"widget":"custom","type":"battery","x":$batX,"y":$batY,"w":46,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"right","font":"num_bat","fontnum":11}""")
        }

        if (calX >= 0) {
            val cTop = lightenColor(flameOrange, 0.25f)
            val cBot = darkenColor(flameOrange, 0.10f)
            fontItems.add("""{"name":"num_cal","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_cal_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, cTop, cBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"calorie","x":$calX,"y":$calY,"w":42,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_cal","fontnum":10}""")
        }

        if (distX >= 0) {
            val dTop = lightenColor(distCyan, 0.20f)
            val dBot = darkenColor(distCyan, 0.12f)
            fontItems.add("""{"name":"num_dist","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_dist_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, dTop, dBot, shadow, 0))
            }
            extraEntries.add("num_dist_10" to renderColoredGlyphRaw(".", 6, smH, 13.5f, boldMono, dTop, dBot, shadow, 0))
            items.add("""{"widget":"custom","type":"distance","x":$distX,"y":$distY,"w":44,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","metricinch":1,"font":"num_dist","fontnum":11}""")
        }

        if (wxX >= 0) {
            fontItems.add("""{"name":"num_wx","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_wx_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, statWxTop, statWxBot, shadow, 0))
            }
            extraEntries.add("num_wx_10" to renderColoredGlyphRaw("-", 8, smH, 13.5f, boldMono, statWxTop, statWxBot, shadow, 0))
            extraEntries.add("num_wx_11" to renderColoredGlyphRaw("°C", 18, smH, 12f, boldMono, statWxTop, statWxBot, shadow, 0))
            extraEntries.add("num_wx_12" to renderColoredGlyphRaw("°F", 18, smH, 12f, boldMono, statWxTop, statWxBot, shadow, 0))
            items.add("""{"widget":"custom","type":"weather","x":$wxX,"y":$wxY,"w":46,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","style":2,"font":"num_wx","fontnum":13}""")
        }

        // Native firmware progressbar (verified in witch2.iwf)
        if (config.style == WatchFaceStyle.DIGITAL_STACKED && showSteps) {
            items.add("""{"widget":"progressbar","type":"step","x":24,"y":267,"w":192,"h":4,"fgcolor":"${toIwfColor(primary)}","bgcolor":"0xFF141822","ring_width":4,"ring_round":1,"style":0}""")
        } else if (config.style == WatchFaceStyle.HUD_TACTICAL && showSteps) {
            items.add("""{"widget":"progressbar","type":"step","x":24,"y":265,"w":192,"h":4,"fgcolor":"${toIwfColor(primary)}","bgcolor":"0xFF121820","ring_width":4,"ring_round":1,"style":0}""")
        } else if (isSaiyan && showSteps) {
            items.add("""{"widget":"progressbar","type":"step","x":130,"y":268,"w":98,"h":3,"fgcolor":"${toIwfColor(secondary)}","bgcolor":"0xFF1A1408","ring_width":3,"ring_round":1,"style":0}""")
        }

        // Experimental 4-frame blinking/winking cyber-cat eye sprite ('anima')
        if (isDesigner && config.animateArtwork) {
            val animW = 112
            val animH = 36
            val furMid = Color.rgb(54, 38, 66)
            val furDark = Color.rgb(34, 24, 42)
            fontItems.add("""{"name":"cat","bpp":16,"format":"bmp"}""")
            for (frame in 0 until 4) {
                val fBmp = Bitmap.createBitmap(animW, animH, Bitmap.Config.ARGB_8888)
                val fCanvas = Canvas(fBmp)
                // Fur fill matching head at (x=64..176, y=154..190) so corners stay transparent
                val furPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, -36f, 0f, 60f, furMid, furDark, Shader.TileMode.CLAMP)
                }
                fCanvas.drawRoundRect(RectF(2f, 0f, animW - 2f, animH.toFloat()), 12f, 12f, furPaint)
                drawNekoEyePair(fCanvas, animW / 2f, 28f, 20f, primary, Color.rgb(20, 12, 24), frame)
                extraEntries.add("cat_$frame" to encodeRawImage(animW, animH, bitmapToArgb(fBmp), forceOpaque = false))
                fBmp.recycle()
            }
            items.add("""{"widget":"custom","type":"anima","x":64,"y":154,"w":$animW,"h":$animH,"time":550,"turn":1,"animatype":"normal","animaicon":"cat","frame":4,"animabpp":16,"animaformat":"bmp"}""")
        }

        // Experimental 4-frame Saiyan power-up transformation sprite ('anima')
        if (isSaiyan && config.animateArtwork) {
            val animW = 92
            val animH = 132
            fontItems.add("""{"name":"ki","bpp":16,"format":"bmp"}""")
            for (frame in 0 until 4) {
                val fBmp = Bitmap.createBitmap(animW, animH, Bitmap.Config.ARGB_8888)
                val fCanvas = Canvas(fBmp)
                // Put Super Saiyan Gold at frame 0 so even if fw 15 stays static on frame 0 it looks SSJ
                val orderedFrame = (frame + 1) % 4
                drawSaiyanWarrior(fCanvas, animW / 2f, animH.toFloat(), orderedFrame, primary, secondary)
                extraEntries.add("ki_$frame" to encodeRawImage(animW, animH, bitmapToArgb(fBmp), forceOpaque = false))
                fBmp.recycle()
            }
            items.add("""{"widget":"custom","type":"anima","x":140,"y":74,"w":$animW,"h":$animH,"time":480,"turn":1,"animatype":"normal","animaicon":"ki","frame":4,"animabpp":16,"animaformat":"bmp"}""")
        }

        val iwfJson =
            """{"version":1,"clouddialversion":3,"preview":"$previewFileName","name":"$safeName","author":"OpenXtend","description":"ID206","deviceId":"ID206","bluetooth":false,"disturb":false,"battery":$showBattery,"environment":"Production","bkground":"bg.png","item":[${items.joinToString(",")}]}"""
        val fontJson = """{"item":[${fontItems.joinToString(",")}]}"""

        // Render preview thumbnail (120x140 sample 10:08)
        val previewFull = bgBmp.copy(Bitmap.Config.ARGB_8888, true)
        val pCanvas = Canvas(previewFull)
        pCanvas.drawText("10", previewHourPos.first, previewHourPos.second, labelPaint(previewTimeSize, pTop, boldMono, 0.02f))
        pCanvas.drawText("08", previewMinPos.first, previewMinPos.second, labelPaint(previewTimeSize, sTop, boldMono, 0.02f))
        if (showSeconds) pCanvas.drawText("36", secX + secW.toFloat(), secY + secH - 3f, labelPaint(16f, pTop, boldMono, 0.02f))
        if (showAmPm) pCanvas.drawText("AM", apmX + 14f, apmY + 12f, labelPaint(11f, pTop, boldMono, 0.02f))
        if (showDate) {
            pCanvas.drawText("12/30", dateX + 24f, dateY + 13f, labelPaint(12f, sTop, boldMono, 0.02f))
            pCanvas.drawText("WED", weekX + 20f, weekY + 13f, labelPaint(12f, pTop, boldMono, 0.03f))
        }
        if (showSteps) pCanvas.drawText("6842", stepX + 22f, stepY + 13f, labelPaint(12f, statTop, boldMono, 0.02f))
        if (showHr) pCanvas.drawText("74", hrX + 14f, hrY + 13f, labelPaint(12f, heartRed, boldMono, 0.02f))
        if (showBattery) pCanvas.drawText("86%", batX + 24f, batY + 13f, labelPaint(12f, statTop, boldMono, 0.02f))
        if (calX >= 0) pCanvas.drawText("248", calX + 18f, calY + 13f, labelPaint(12f, flameOrange, boldMono, 0.02f))
        if (distX >= 0) pCanvas.drawText("4.8", distX + 18f, distY + 13f, labelPaint(12f, distCyan, boldMono, 0.02f))
        if (wxX >= 0) pCanvas.drawText("24", wxX + 16f, wxY + 13f, labelPaint(12f, statWxTop, boldMono, 0.02f))
        val previewBmp = Bitmap.createScaledBitmap(previewFull, previewWidth, previewHeight, true)
        previewFull.recycle()

        val bundle = buildDigitalBundle(
            baseName = safeName,
            iwfJson = iwfJson,
            fontJson = fontJson,
            width = w,
            height = h,
            bgArgb = bitmapToArgb(bgBmp),
            previewWidth = previewWidth,
            previewHeight = previewHeight,
            previewFileName = previewFileName,
            previewArgb = bitmapToArgb(previewBmp),
            extraRawEntries = extraEntries,
            blockSize = blockSize
        )
        bgBmp.recycle()
        previewBmp.recycle()
        return bundle
    }

    private fun buildNativeAnalogFromConfig(
        config: WatchFaceConfig,
        blockSize: Int,
        previewWidth: Int = PREVIEW_WIDTH,
        previewHeight: Int = PREVIEW_HEIGHT,
        previewFileName: String = "preview.png"
    ): NativeIwfBundle {
        val w = ID206_WIDTH
        val h = ID206_HEIGHT
        val cx = w / 2f
        val cy = h / 2f
        val safeName = WatchFaceGenerator.sanitizeFileName(config.name.ifBlank { "openxtend1" })
            .take(16)
            .ifBlank { "custom1" }
        val primary = parseColorSafe(config.primaryColorHex, Color.rgb(0, 229, 255))
        val secondary = parseColorSafe(config.secondaryColorHex, Color.rgb(240, 244, 248))
        val bgTop = parseColorSafe(config.bgTopHex, Color.rgb(6, 10, 16))
        val bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK)
        val boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val heartRed = Color.rgb(255, 88, 110)
        val flameOrange = Color.rgb(255, 168, 76)
        val distCyan = Color.rgb(100, 232, 255)

        val showDate = WatchFaceWidget.DATE in config.enabledWidgets
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets
        val showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets
        val showWeather = WatchFaceWidget.WEATHER in config.enabledWidgets
        val showCalories = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showDistance = WatchFaceWidget.DISTANCE in config.enabledWidgets

        val bgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bgBmp)
        drawBgGradient(canvas, w, h, bgTop, bgBottom)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = withAlpha(primary, 120)
        }
        canvas.drawCircle(cx, cy, 102f, ringPaint)

        // 12 hour markers
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 12) {
            val angle = Math.toRadians((i * 30 - 90).toDouble())
            val major = i % 3 == 0
            val rOuter = 96f
            val rInner = if (major) 80f else 87f
            tickPaint.strokeWidth = if (major) 3.5f else 2f
            tickPaint.color = if (major) primary else secondary
            canvas.drawLine(
                (cx + cos(angle) * rInner).toFloat(),
                (cy + sin(angle) * rInner).toFloat(),
                (cx + cos(angle) * rOuter).toFloat(),
                (cy + sin(angle) * rOuter).toFloat(),
                tickPaint
            )
        }

        val label = config.customLabel.trim().take(12).uppercase().ifBlank { "OPENXTEND" }
        canvas.drawText(label, cx, cy - 44f, labelPaint(13f, primary, boldMono, 0.08f))

        // Subtle complication icons on analog canvas
        if (showDate) {
            val dateBox = RectF(146f, 129f, 204f, 151f)
            canvas.drawRoundRect(dateBox, 5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(160, 18, 24, 34) })
            canvas.drawRoundRect(dateBox, 5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1f; color = withAlpha(primary, 130)
            })
        }
        if (showBattery) drawMiniBatteryFrame(canvas, 166f, 17f, secondary)
        if (showSteps) drawFootprintIcon(canvas, 22f, 256f, primary)
        if (showHr) drawHeartIcon(canvas, 102f, 256f, heartRed)
        if (showCalories) drawFlameIcon(canvas, 174f, 256f, flameOrange)
        else if (showWeather) drawSunIcon(canvas, 174f, 256f, secondary)
        else if (showDistance) drawPinIcon(canvas, 174f, 256f, distCyan)

        // Complication glyphs (same RGB565 BE baked style as digital faces)
        val pTop = lightenColor(primary, 0.35f)
        val pBot = darkenColor(primary, 0.14f)
        val sTop = lightenColor(secondary, 0.25f)
        val sBot = darkenColor(secondary, 0.10f)
        val shadow = Color.argb(170, 0, 0, 0)
        val smW = 10; val smH = 16

        val fontItems = mutableListOf<String>()
        val extraEntries = mutableListOf<Pair<String, ByteArray>>()
        val items = mutableListOf<String>()

        if (showDate) {
            fontItems.add("""{"name":"num_date","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_date_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, pTop, pBot, shadow, 0))
            }
            extraEntries.add("num_date_10" to renderColoredGlyphRaw("/", 8, smH, 13f, boldMono, pTop, pBot, shadow, 0))
            items.add("""{"widget":"custom","type":"date","x":150,"y":132,"w":50,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"center","style":1,"font":"num_date","fontnum":11}""")

            fontItems.add("""{"name":"week","bpp":16,"format":"png"}""")
            listOf(
                "week_en_sun" to "SUN", "week_en_mon" to "MON", "week_en_tue" to "TUE",
                "week_en_wed" to "WED", "week_en_thur" to "THU", "week_en_fri" to "FRI",
                "week_en_sat" to "SAT"
            ).forEach { (k, txt) ->
                extraEntries.add(k to renderColoredGlyphRaw(txt, 40, smH, 12.5f, boldMono, sTop, sBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"week","x":16,"y":10,"w":40,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","style":0,"font":"week","fontnum":7}""")
        }
        if (showBattery) {
            fontItems.add("""{"name":"num_bat","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_bat_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, sTop, sBot, shadow, 0))
            }
            extraEntries.add("num_bat_10" to renderColoredGlyphRaw("%", 12, smH, 12.5f, boldMono, sTop, sBot, shadow, 0))
            items.add("""{"widget":"custom","type":"battery","x":184,"y":10,"w":46,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"right","font":"num_bat","fontnum":11}""")
        }
        if (showSteps) {
            fontItems.add("""{"name":"num_step","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_step_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, pTop, pBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"step","x":34,"y":248,"w":52,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_step","fontnum":10}""")
        }
        if (showHr) {
            val hrTop = lightenColor(heartRed, 0.25f)
            val hrBot = darkenColor(heartRed, 0.10f)
            fontItems.add("""{"name":"num_hr","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_hr_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, hrTop, hrBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"heartrate","x":114,"y":248,"w":38,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_hr","fontnum":10}""")
        }
        if (showCalories) {
            val cTop = lightenColor(flameOrange, 0.25f)
            val cBot = darkenColor(flameOrange, 0.10f)
            fontItems.add("""{"name":"num_cal","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_cal_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, cTop, cBot, shadow, 0))
            }
            items.add("""{"widget":"custom","type":"calorie","x":186,"y":248,"w":42,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_cal","fontnum":10}""")
        } else if (showWeather) {
            fontItems.add("""{"name":"num_wx","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_wx_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, sTop, sBot, shadow, 0))
            }
            extraEntries.add("num_wx_10" to renderColoredGlyphRaw("-", 8, smH, 13f, boldMono, sTop, sBot, shadow, 0))
            extraEntries.add("num_wx_11" to renderColoredGlyphRaw("°C", 18, smH, 12f, boldMono, sTop, sBot, shadow, 0))
            extraEntries.add("num_wx_12" to renderColoredGlyphRaw("°F", 18, smH, 12f, boldMono, sTop, sBot, shadow, 0))
            items.add("""{"widget":"custom","type":"weather","x":186,"y":248,"w":46,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","style":2,"font":"num_wx","fontnum":13}""")
        } else if (showDistance) {
            val dTop = lightenColor(distCyan, 0.20f)
            val dBot = darkenColor(distCyan, 0.12f)
            fontItems.add("""{"name":"num_dist","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_dist_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13f, boldMono, dTop, dBot, shadow, 0))
            }
            extraEntries.add("num_dist_10" to renderColoredGlyphRaw(".", 6, smH, 13f, boldMono, dTop, dBot, shadow, 0))
            items.add("""{"widget":"custom","type":"distance","x":186,"y":248,"w":44,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","metricinch":1,"font":"num_dist","fontnum":11}""")
        }

        // Hand sprites (even widths for clean 4bpp alpha packing)
        val hourBmp = renderHandBitmap(16, 76, 8f, 62f, 7f, secondary, primary)
        val minBmp = renderHandBitmap(14, 102, 7f, 88f, 5f, primary, secondary)
        val secBmp = if (config.showSeconds) {
            renderSecondHandBitmap(10, 120, 5f, 96f, Color.rgb(255, 82, 82))
        } else {
            renderSecondHandBitmap(2, 2, 1f, 1f, Color.TRANSPARENT)
        }

        // Preview thumbnail with sample 10:10 hands + complication samples
        val previewFull = bgBmp.copy(Bitmap.Config.ARGB_8888, true)
        val pCanvas = Canvas(previewFull)
        if (showDate) {
            pCanvas.drawText("12/30", 175f, 145f, labelPaint(11f, pTop, boldMono, 0.02f))
            pCanvas.drawText("WED", 34f, 23f, labelPaint(11f, sTop, boldMono, 0.02f))
        }
        if (showBattery) pCanvas.drawText("86%", 210f, 23f, labelPaint(11f, sTop, boldMono, 0.02f))
        if (showSteps) pCanvas.drawText("6842", 56f, 261f, labelPaint(11f, pTop, boldMono, 0.02f))
        if (showHr) pCanvas.drawText("74", 128f, 261f, labelPaint(11f, heartRed, boldMono, 0.02f))
        if (showCalories) pCanvas.drawText("248", 204f, 261f, labelPaint(11f, flameOrange, boldMono, 0.02f))
        else if (showWeather) pCanvas.drawText("27°C", 206f, 261f, labelPaint(11f, sTop, boldMono, 0.02f))
        else if (showDistance) pCanvas.drawText("4.8", 204f, 261f, labelPaint(11f, distCyan, boldMono, 0.02f))
        drawRotatedHand(pCanvas, hourBmp, 8f, 62f, cx, cy, 305f)
        drawRotatedHand(pCanvas, minBmp, 7f, 88f, cx, cy, 60f)
        if (config.showSeconds) {
            drawRotatedHand(pCanvas, secBmp, 5f, 96f, cx, cy, 180f)
        }
        val previewBmp = Bitmap.createScaledBitmap(previewFull, previewWidth, previewHeight, true)
        previewFull.recycle()

        val watchWidget = """{"widget":"watch","type":"time","x":0,"y":0,"w":$w,"h":$h,"stepless_rotation":0,"second":"ss.png","fgcolor":"0xFFFFFFFF","seccenterx":5,"seccentery":96,"secanchorx":${w / 2},"secanchory":${h / 2},"minute":"m.png","mincenterx":7,"mincentery":88,"minanchorx":${w / 2},"minanchory":${h / 2},"hour":"h.png","hourcenterx":8,"hourcentery":62,"houranchorx":${w / 2},"houranchory":${h / 2}}"""
        items.add(watchWidget)
        val iwfJson = """{"version":1,"clouddialversion":3,"preview":"$previewFileName","name":"$safeName","author":"OpenXtend","description":"ID206","deviceId":"ID206","bluetooth":false,"disturb":false,"battery":$showBattery,"environment":"Production","bkground":"bg.png","item":[${items.joinToString(",")}]}"""
        val fontJson = """{"item":[${fontItems.joinToString(",")}]}"""

        extraEntries.add("h.png" to encodeRawImage(hourBmp.width, hourBmp.height, bitmapToArgb(hourBmp), forceOpaque = false))
        extraEntries.add("m.png" to encodeRawImage(minBmp.width, minBmp.height, bitmapToArgb(minBmp), forceOpaque = false))
        extraEntries.add("ss.png" to encodeRawImage(secBmp.width, secBmp.height, bitmapToArgb(secBmp), forceOpaque = false))

        val bundle = buildDigitalBundle(
            baseName = safeName,
            iwfJson = iwfJson,
            fontJson = fontJson,
            width = w,
            height = h,
            bgArgb = bitmapToArgb(bgBmp),
            previewWidth = previewWidth,
            previewHeight = previewHeight,
            previewFileName = previewFileName,
            previewArgb = bitmapToArgb(previewBmp),
            extraRawEntries = extraEntries,
            blockSize = blockSize
        )

        bgBmp.recycle()
        previewBmp.recycle()
        hourBmp.recycle()
        minBmp.recycle()
        secBmp.recycle()
        return bundle
    }

    /**
     * Builds a genuine iDO photo wallpaper (`wallpaper.z`) matching `makePhoto::makeFile` in
     * `libprotocol_c.so`: a single opaque `240×280` `RAW\0` RGB565 bitmap compressed with
     * `FastLz` (`blockSize = 1024` default) — NO `iwf\0` archive wrapper or `iwf.json`.
     */
    fun buildWallpaperZFromPhoto(
        config: WatchFaceConfig,
        customPhoto: Bitmap? = null,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        val w = ID206_WIDTH
        val h = ID206_HEIGHT
        val bmp = if (customPhoto != null) {
            cropPhotoTo240x280(customPhoto)
        } else {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
                val canvas = Canvas(out)
                val primary = parseColorSafe(config.primaryColorHex, Color.rgb(0, 229, 255))
                val secondary = parseColorSafe(config.secondaryColorHex, Color.rgb(240, 244, 248))
                val bgTop = parseColorSafe(config.bgTopHex, Color.rgb(6, 10, 16))
                val bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK)
                drawPhotoWallpaperArtwork(
                    canvas = canvas,
                    width = w,
                    height = h,
                    primary = primary,
                    secondary = secondary,
                    bgTop = bgTop,
                    bgBottom = bgBottom,
                    label = config.customLabel.trim().take(12).uppercase().ifBlank { "PHOTO" },
                    customPhoto = null,
                    photoPosition = config.photoPosition,
                    showSteps = WatchFaceWidget.STEPS in config.enabledWidgets,
                    showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets,
                    showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets,
                    showWeather = WatchFaceWidget.WEATHER in config.enabledWidgets,
                    showCalories = WatchFaceWidget.CALORIES in config.enabledWidgets,
                    showDistance = WatchFaceWidget.DISTANCE in config.enabledWidgets
                )
            }
        }
        val rawPhoto = encodeRawImage(w, h, bitmapToArgb(bmp), forceOpaque = true)
        bmp.recycle()
        val compressed = FastLz.compressBlocks(rawPhoto, blockSize)
        return NativeIwfBundle(
            baseName = "wallpaper",
            rawIwf = rawPhoto,
            compressedIwfLz = compressed,
            width = w,
            height = h,
            fileCount = 1
        )
    }

    fun saveBundleToDownloads(context: Context, bundle: NativeIwfBundle): Result<Pair<String, String>> {
        return runCatching {
            val p1 = writeDownloadFile(context, bundle.iwfFileName, bundle.rawIwf, "application/octet-stream")
            val p2 = writeDownloadFile(context, bundle.lzFileName, bundle.compressedIwfLz, "application/octet-stream")
            p1 to p2
        }
    }

    internal fun writeDownloadFile(context: Context, fileName: String, bytes: ByteArray, mime: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/OpenXtend")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create MediaStore file for $fileName")
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Could not open stream for $fileName")
            "Downloads/OpenXtend/$fileName"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "OpenXtend")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, fileName)
            out.writeBytes(bytes)
            out.absolutePath
        }
    }

    private fun renderHandBitmap(
        width: Int,
        height: Int,
        pivotX: Float,
        pivotY: Float,
        bodyWidth: Float,
        fillColor: Int,
        edgeColor: Int
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(pivotX - bodyWidth / 2f, 4f, pivotX + bodyWidth / 2f, pivotY + 6f)
        c.drawRoundRect(
            rect,
            bodyWidth / 2f,
            bodyWidth / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        )
        c.drawCircle(pivotX, pivotY, bodyWidth * 0.65f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = edgeColor })
        return bmp
    }

    private fun renderSecondHandBitmap(width: Int, height: Int, pivotX: Float, pivotY: Float, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val path = Path().apply {
            moveTo(pivotX - 1.5f, pivotY + 18f)
            lineTo(pivotX + 1.5f, pivotY + 18f)
            lineTo(pivotX + 1f, 3f)
            lineTo(pivotX - 1f, 3f)
            close()
        }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        c.drawCircle(pivotX, pivotY, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return bmp
    }

    private fun drawRotatedHand(
        canvas: Canvas,
        hand: Bitmap,
        pivotX: Float,
        pivotY: Float,
        anchorX: Float,
        anchorY: Float,
        degrees: Float
    ) {
        canvas.save()
        canvas.rotate(degrees, anchorX, anchorY)
        canvas.drawBitmap(hand, anchorX - pivotX, anchorY - pivotY, null)
        canvas.restore()
    }

    /**
     * Renders the flagship boutique-designer **Neko Peek** 240×280 background scene:
     * starry twilight sky, glowing crescent moon, subtle skyline silhouette, floating sparkles,
     * framed neon-gold time window, **adorable peeking cyber-cat** with expressive glossy golden
     * eyes, rosy cheeks, whiskers & gripping paws over a warm carved wooden plank with brass rivets!
     * Shared 1:1 between the in-app preview and the native watch `bg.png`.
     */
    internal fun drawNekoPeekArtwork(
        canvas: Canvas,
        width: Int,
        height: Int,
        primary: Int,
        secondary: Int,
        bgTop: Int,
        bgBottom: Int,
        label: String,
        showSteps: Boolean,
        showHr: Boolean,
        showBattery: Boolean,
        showWeather: Boolean,
        showCalories: Boolean = false,
        showDistance: Boolean = false,
        animFrame: Int = 0
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f

        // 1. Rich twilight plum-to-midnight sky gradient
        canvas.drawRect(
            0f, 0f, w, h,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h, bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
        )
        // Soft warm horizon ambient glow behind the cat
        canvas.drawCircle(
            cx, 178f, 118f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.RadialGradient(
                    cx, 178f, 118f,
                    intArrayOf(withAlpha(primary, 68), withAlpha(secondary, 26), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        )

        // 2. Twinkling stars & crescent moon
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 245, 210) }
        val stars = listOf(
            24f to 118f to 1.6f, 44f to 136f to 1.1f, 198f to 124f to 1.8f,
            218f to 144f to 1.2f, 176f to 116f to 1.0f, 58f to 156f to 1.4f,
            208f to 170f to 1.5f, 30f to 166f to 1.2f, 188f to 152f to 1.1f
        )
        stars.forEach { (pos, r) ->
            canvas.drawCircle(pos.first, pos.second, r, starPaint)
        }
        // Sparkle cross-stars
        drawSparkle(canvas, 34f, 134f, 6f, primary)
        drawSparkle(canvas, 206f, 132f, 7f, secondary)
        drawSparkle(canvas, 184f, 170f, 4.5f, primary)

        // Crescent moon (top-right behind time bezel)
        canvas.drawCircle(198f, 146f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(primary, 215) })
        canvas.drawCircle(192f, 142f, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgTop })

        // 3. Framed translucent glass bezel for the 3D time digits
        val glassRect = RectF(10f, 38f, w - 10f, 114f)
        canvas.drawRoundRect(
            glassRect, 18f, 18f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 38f, 0f, 114f, Color.argb(135, 36, 18, 46), Color.argb(165, 16, 8, 22), Shader.TileMode.CLAMP)
            }
        )
        canvas.drawRoundRect(
            glassRect, 18f, 18f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.6f
                shader = LinearGradient(0f, 38f, w, 114f, withAlpha(primary, 195), withAlpha(secondary, 175), Shader.TileMode.CLAMP)
            }
        )
        // Glossy top edge highlight on glass bezel
        canvas.drawLine(30f, 40f, w - 30f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 250, 230); strokeWidth = 1.2f
        })
        // Colon dots between HH and MM
        canvas.drawCircle(101f, 68f, 3.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primary })
        canvas.drawCircle(101f, 88f, 3.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })

        // 4. Cute Peeking Cyber-Cat rising behind the wooden plank!
        val furDark = Color.rgb(34, 24, 42)
        val furMid = Color.rgb(54, 38, 66)
        val furRim = withAlpha(primary, 140)
        val cheekColor = withAlpha(secondary, 155)
        val earPink = Color.rgb(255, 138, 150)

        // Left & right pointed ears
        val leftEar = Path().apply {
            moveTo(64f, 166f); lineTo(58f, 118f); lineTo(100f, 144f); close()
        }
        val rightEar = Path().apply {
            moveTo(176f, 166f); lineTo(182f, 118f); lineTo(140f, 144f); close()
        }
        val furPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(cx, 118f, cx, 214f, furMid, furDark, Shader.TileMode.CLAMP)
        }
        canvas.drawPath(leftEar, furPaint)
        canvas.drawPath(rightEar, furPaint)
        // Rim light on ears
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.8f; color = furRim
        }
        canvas.drawPath(leftEar, rimPaint)
        canvas.drawPath(rightEar, rimPaint)
        // Inner pink ears
        val pinkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(earPink, 200) }
        canvas.drawPath(Path().apply { moveTo(68f, 158f); lineTo(64f, 129f); lineTo(92f, 146f); close() }, pinkPaint)
        canvas.drawPath(Path().apply { moveTo(172f, 158f); lineTo(176f, 129f); lineTo(148f, 146f); close() }, pinkPaint)

        // Fluffy round head peeking over plank
        val headRect = RectF(56f, 136f, 184f, 232f)
        canvas.drawOval(headRect, furPaint)
        canvas.drawOval(headRect, rimPaint)

        // Cute forehead tuft / cyber gem
        canvas.drawPath(Path().apply { moveTo(116f, 142f); lineTo(120f, 134f); lineTo(124f, 142f); lineTo(120f, 148f); close() },
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primary })

        // Huge expressive glowing golden eyes!
        drawNekoEyePair(canvas, cx, 28f, 174f, primary, Color.rgb(20, 12, 24), animFrame)
        // Rosy blush cheeks
        canvas.drawOval(RectF(63f, 186f, 83f, 196f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cheekColor })
        canvas.drawOval(RectF(157f, 186f, 177f, 196f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cheekColor })
        // Cute tiny nose & smile
        canvas.drawPath(Path().apply { moveTo(116f, 190f); lineTo(124f, 190f); lineTo(120f, 195f); close() },
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = earPink })
        val smileP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(255, 226, 200)
        }
        canvas.drawArc(RectF(110f, 191f, 120f, 200f), 0f, 160f, false, smileP)
        canvas.drawArc(RectF(120f, 191f, 130f, 200f), 20f, 160f, false, smileP)
        // Whiskers
        val whiskP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.3f; strokeCap = Paint.Cap.ROUND; color = withAlpha(primary, 190) }
        canvas.drawLine(64f, 184f, 36f, 178f, whiskP)
        canvas.drawLine(62f, 190f, 34f, 192f, whiskP)
        canvas.drawLine(176f, 184f, 204f, 178f, whiskP)
        canvas.drawLine(178f, 190f, 206f, 192f, whiskP)

        // 5. Warm carved wooden plank shelf (bottom tray!)
        val plankTop = 204f
        canvas.drawRect(
            0f, plankTop, w, h,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, plankTop, 0f, h, Color.rgb(122, 68, 36), Color.rgb(48, 24, 12), Shader.TileMode.CLAMP)
            }
        )
        // Subtle wood-grain horizontal lines
        val grainP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(42, 30, 12, 6); strokeWidth = 1.5f }
        for (gy in listOf(214f, 224f, 238f, 254f, 268f)) {
            canvas.drawLine(0f, gy, w, gy + if (gy.toInt() % 4 == 0) 2f else -1f, grainP)
        }
        // Highlight top lip of plank
        canvas.drawLine(0f, plankTop, w, plankTop, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(186, 118, 66); strokeWidth = 2.6f
        })
        // Brass rivets on plank corners
        for (rx in listOf(14f, w - 14f)) {
            canvas.drawCircle(rx, 214f, 3.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(45, 22, 10) })
            canvas.drawCircle(rx - 0.5f, 213.5f, 2.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primary })
        }

        // Cute cat paws gripping over the wooden plank lip!
        for (px in listOf(84f, 156f)) {
            val pawRect = RectF(px - 14f, plankTop - 9f, px + 14f, plankTop + 13f)
            canvas.drawOval(pawRect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = furMid })
            canvas.drawOval(pawRect, rimPaint)
            // Toe-beans
            canvas.drawCircle(px - 6f, plankTop + 4f, 2.4f, pinkPaint)
            canvas.drawCircle(px, plankTop + 6f, 2.8f, pinkPaint)
            canvas.drawCircle(px + 6f, plankTop + 4f, 2.4f, pinkPaint)
        }

        // Tiny designer telemetry pill tray carved into bottom plank
        val trayRect = RectF(12f, 228f, w - 12f, 262f)
        canvas.drawRoundRect(trayRect, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 18, 10, 14) })
        canvas.drawRoundRect(trayRect, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.2f; color = withAlpha(primary, 130)
        })
        if (showSteps) drawFootprintIcon(canvas, 24f, 244f, primary)
        if (showHr) drawHeartIcon(canvas, 102f, 244f, Color.rgb(255, 88, 110))
        if (showCalories) drawFlameIcon(canvas, 172f, 244f, Color.rgb(255, 168, 76))
        else if (showWeather) drawSunIcon(canvas, 172f, 244f, secondary)
        else if (showDistance) drawPinIcon(canvas, 172f, 244f, Color.rgb(100, 232, 255))
        if (showBattery) drawMiniBatteryFrame(canvas, 158f, 19f, primary)

        // Subtle label badge engraved under tray
        canvas.drawText(
            label,
            cx,
            274f,
            labelPaint(9.5f, withAlpha(primary, 200), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0.24f)
        )
    }

    /**
     * Center-crops and scales any user photo into a crisp `240×280` ID206 bitmap.
     */
    fun cropPhotoTo240x280(source: Bitmap): Bitmap {
        val targetW = ID206_WIDTH
        val targetH = ID206_HEIGHT
        val srcW = source.width.toFloat().coerceAtLeast(1f)
        val srcH = source.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(targetW / srcW, targetH / srcH)
        val drawW = srcW * scale
        val drawH = srcH * scale
        val dx = (targetW - drawW) / 2f
        val dy = (targetH - drawH) / 2f
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(source, null, RectF(dx, dy, dx + drawW, dy + drawH), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /**
     * Pure-Kotlin `MONO4` (`format = 102`, 4bpp grayscale) encoder matching
     * `CloudDialMake/bitmap_tool.c`'s `get_mono4_pixel_buff`:
     * - 16 B LE header: `"RAW\0"`, `w:u16`, `h:u16`, `format:u8 (102)`, `alpha_format:u8 (0)`,
     *   2 B pad, `alpha_data_start_offset:u32 (0)`
     * - High nibble = even x, low nibble = odd x.
     */
    fun encodeMono4Image(
        width: Int,
        height: Int,
        argbPixels: IntArray
    ): ByteArray {
        require(width > 0 && height > 0) { "Invalid MONO4 image dimensions ${width}x$height" }
        require(argbPixels.size == width * height) { "Pixel buffer size mismatch" }
        val rowBytes = (width + 1) / 2
        val out = ByteArray(RAW_HEADER_SIZE + rowBytes * height)
        out[0] = 'R'.code.toByte()
        out[1] = 'A'.code.toByte()
        out[2] = 'W'.code.toByte()
        out[3] = 0x00
        writeU16LE(out, 4, width)
        writeU16LE(out, 6, height)
        out[8] = FORMAT_MONO4.toByte()
        out[9] = ALPHA_NONE.toByte()
        out[10] = 0x00
        out[11] = 0x00
        writeU32LE(out, 12, 0)

        fun luma(px: Int): Int {
            val a = (px ushr 24) and 0xFF
            val r = (((px ushr 16) and 0xFF) * a) / 255
            val g = (((px ushr 8) and 0xFF) * a) / 255
            val b = ((px and 0xFF) * a) / 255
            return ((r * 30 + g * 59 + b * 11) / 100).coerceIn(0, 255)
        }

        var off = RAW_HEADER_SIZE
        for (y in 0 until height) {
            val rowBase = y * width
            var x = 0
            while (x < width) {
                val g0 = luma(argbPixels[rowBase + x])
                val g1 = if (x + 1 < width) luma(argbPixels[rowBase + x + 1]) else 0
                out[off++] = ((g0 and 0xF0) or ((g1 ushr 4) and 0x0F)).toByte()
                x += 2
            }
        }
        return out
    }

    internal fun drawPhotoWallpaperArtwork(
        canvas: Canvas,
        width: Int,
        height: Int,
        primary: Int,
        secondary: Int,
        bgTop: Int,
        bgBottom: Int,
        label: String,
        customPhoto: Bitmap?,
        photoPosition: Int,
        showSteps: Boolean,
        showHr: Boolean,
        showBattery: Boolean,
        showWeather: Boolean,
        showCalories: Boolean,
        showDistance: Boolean
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f

        if (customPhoto != null) {
            val cropped = if (customPhoto.width == width && customPhoto.height == height) {
                customPhoto
            } else {
                cropPhotoTo240x280(customPhoto)
            }
            canvas.drawBitmap(cropped, 0f, 0f, null)
            if (cropped !== customPhoto) cropped.recycle()
        } else {
            // Built-in dreamy aurora twilight mountain backdrop when no custom photo is chosen yet
            drawBgGradient(canvas, width, height, bgTop, bgBottom)
            canvas.drawCircle(
                cx, 92f, 90f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.RadialGradient(
                        cx, 92f, 90f,
                        intArrayOf(withAlpha(primary, 95), withAlpha(secondary, 45), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
            )
            drawSparkle(canvas, 42f, 68f, 5f, secondary)
            drawSparkle(canvas, 198f, 84f, 6f, primary)
            val m1 = Path().apply {
                moveTo(0f, 200f); lineTo(58f, 134f); lineTo(126f, 184f); lineTo(186f, 126f); lineTo(w, 186f); lineTo(w, h); lineTo(0f, h); close()
            }
            canvas.drawPath(m1, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(18, 28, 48) })
            val m2 = Path().apply {
                moveTo(0f, 224f); lineTo(88f, 174f); lineTo(156f, 212f); lineTo(w, 168f); lineTo(w, h); lineTo(0f, h); close()
            }
            canvas.drawPath(m2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 14, 24) })
        }

        // Top & bottom contrast vignettes for legible telemetry over any photo
        canvas.drawRect(
            0f, 0f, w, 46f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, 46f, Color.argb(170, 6, 8, 14), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
        )
        canvas.drawRect(
            0f, h - 62f, w, h,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, h - 62f, 0f, h, Color.TRANSPARENT, Color.argb(195, 6, 8, 14), Shader.TileMode.CLAMP)
            }
        )

        // Translucent frosted bezel around time at Top / Center / Bottom
        val pillTop = when (photoPosition) {
            1 -> 98f
            2 -> 154f
            else -> 40f
        }
        val pillRect = RectF(12f, pillTop, w - 12f, pillTop + 72f)
        canvas.drawRoundRect(pillRect, 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(138, 10, 14, 22) })
        canvas.drawRoundRect(
            pillRect, 16f, 16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.4f; color = withAlpha(primary, 170)
            }
        )
        canvas.drawCircle(103f, pillTop + 28f, 3.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primary })
        canvas.drawCircle(103f, pillTop + 46f, 3.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })

        if (showSteps) drawFootprintIcon(canvas, 22f, 246f, primary)
        if (showHr) drawHeartIcon(canvas, 100f, 246f, Color.rgb(255, 88, 110))
        if (showCalories) drawFlameIcon(canvas, 170f, 246f, Color.rgb(255, 168, 76))
        else if (showWeather) drawSunIcon(canvas, 170f, 246f, secondary)
        else if (showDistance) drawPinIcon(canvas, 170f, 246f, Color.rgb(100, 232, 255))
        if (showBattery) drawMiniBatteryFrame(canvas, 158f, 19f, primary)
        canvas.drawText(
            label,
            cx,
            274f,
            labelPaint(9.5f, withAlpha(secondary, 210), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0.22f)
        )
    }

    private fun drawNekoEyePair(
        canvas: Canvas,
        cx: Float,
        offsetX: Float,
        ey: Float,
        primary: Int,
        pupilColor: Int,
        frame: Int
    ) {
        val eyeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(primary, 65) }
        val eyeBase = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, ey - 16f, 0f, ey + 16f, lightenColor(primary, 0.3f), darkenColor(primary, 0.1f), Shader.TileMode.CLAMP)
        }
        val pupilP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pupilColor }
        val glintP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val lidStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3.0f; strokeCap = Paint.Cap.ROUND; color = lightenColor(primary, 0.3f)
        }

        val leftX = cx - offsetX
        val rightX = cx + offsetX
        val drawWideEye: (Float) -> Unit = { ex ->
            canvas.drawCircle(ex, ey, 19f, eyeGlow)
            canvas.drawOval(RectF(ex - 16f, ey - 17f, ex + 16f, ey + 17f), eyeBase)
            canvas.drawOval(RectF(ex - 7.5f, ey - 14f, ex + 7.5f, ey + 14f), pupilP)
            canvas.drawCircle(ex - 5f, ey - 9f, 4.2f, glintP)
            canvas.drawCircle(ex + 5f, ey + 4f, 2.0f, Paint(glintP).apply { alpha = 210 })
        }
        val drawHappyArc: (Float) -> Unit = { ex ->
            canvas.drawArc(RectF(ex - 14f, ey - 8f, ex + 14f, ey + 14f), 195f, 150f, false, lidStroke)
        }

        when (frame % 4) {
            1 -> {
                for (ex in listOf(leftX, rightX)) {
                    canvas.drawOval(RectF(ex - 16f, ey - 6f, ex + 16f, ey + 8f), eyeBase)
                    canvas.drawOval(RectF(ex - 7f, ey - 5f, ex + 7f, ey + 7f), pupilP)
                    canvas.drawCircle(ex - 4f, ey - 2f, 2.2f, glintP)
                }
            }
            2 -> {
                drawHappyArc(leftX)
                drawHappyArc(rightX)
            }
            3 -> {
                drawWideEye(leftX)
                drawHappyArc(rightX)
            }
            else -> {
                drawWideEye(leftX)
                drawWideEye(rightX)
            }
        }
    }

    internal fun drawSaiyanAuraArtwork(
        canvas: Canvas,
        width: Int,
        height: Int,
        primary: Int,
        secondary: Int,
        bgTop: Int,
        bgBottom: Int,
        label: String,
        showSteps: Boolean,
        showHr: Boolean,
        showBattery: Boolean,
        showWeather: Boolean,
        showCalories: Boolean,
        showDistance: Boolean,
        animFrame: Int = 1
    ) {
        val w = width.toFloat()
        val h = height.toFloat()

        // Pure OLED black base + subtle emerald ki aura behind clock
        drawBgGradient(canvas, width, height, bgTop, bgBottom)
        canvas.drawCircle(
            84f, 138f, 84f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.RadialGradient(
                    84f, 138f, 84f,
                    intArrayOf(Color.argb(65, 30, 140, 45), Color.argb(24, 15, 70, 22), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        )

        // Subtle emerald coiled dragon silhouette behind stacked time (left column)
        val dragonGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 10f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            color = Color.argb(72, 22, 130, 42)
        }
        val dragonCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 5.5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            color = Color.argb(125, 42, 180, 62)
        }
        val dragonPath = Path().apply {
            moveTo(64f, 78f)
            cubicTo(116f, 84f, 118f, 126f, 68f, 136f)
            cubicTo(30f, 144f, 34f, 186f, 92f, 202f)
        }
        canvas.drawPath(dragonPath, dragonGlow)
        canvas.drawPath(dragonPath, dragonCore)
        // Dragon crest head & glowing eyes
        canvas.drawCircle(64f, 78f, 6.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(38, 150, 54) })
        canvas.drawCircle(62f, 77f, 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 68, 68) })

        // Far-left moon crescent above seconds / AM-PM
        val moonCx = 21f; val moonCy = 86f
        canvas.drawCircle(moonCx, moonCy, 8.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(175, 184, 198) })
        canvas.drawCircle(moonCx + 3.2f, moonCy - 1.5f, 7.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgBottom })

        // Top-left gold battery arc gauge + lightning bolt
        if (showBattery) {
            val arcRect = RectF(13f, 8f, 53f, 48f)
            canvas.drawArc(arcRect, 128f, 284f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.rgb(42, 34, 18); strokeCap = Paint.Cap.ROUND
            })
            canvas.drawArc(arcRect, 128f, 224f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = secondary; strokeCap = Paint.Cap.ROUND
            })
            val bolt = Path().apply {
                moveTo(35f, 39f); lineTo(29f, 45f); lineTo(33f, 45f); lineTo(31f, 51f); lineTo(38f, 43.5f); lineTo(34f, 43.5f); close()
            }
            canvas.drawPath(bolt, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 196, 0) })
        }

        // Top sun & status dots
        if (showWeather) {
            drawSunIcon(canvas, 92f, 12f, Color.rgb(255, 184, 28))
        }
        canvas.drawCircle(198f, 14f, 4.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(198, 255, 0) })
        canvas.drawCircle(216f, 14f, 6.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(41, 121, 255) })
        canvas.drawText("B", 216f, 17.5f, labelPaint(9f, Color.WHITE, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0f))

        // Fiery Z-POWER metallic emblem badge at top center
        val crestRect = RectF(74f, 22f, 184f, 43f)
        canvas.drawRoundRect(crestRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 22f, 0f, 43f, Color.rgb(255, 224, 60), Color.rgb(220, 48, 20), Shader.TileMode.CLAMP)
        })
        canvas.drawRoundRect(crestRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.4f; color = Color.rgb(255, 245, 157)
        })
        canvas.drawText(
            label,
            129f,
            36.5f,
            labelPaint(11f, Color.rgb(26, 8, 4), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0.10f)
        )

        // Vertical silver divider between stacked clock and fighter column
        canvas.drawLine(
            132f, 72f, 132f, 212f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(145, 200, 210, 220); strokeWidth = 1.3f }
        )

        // Fighter drawn at (140, 74) size 92x132 -> failsafe underneath animated 'ki_0..3' sprite
        canvas.save()
        canvas.translate(140f, 74f)
        drawSaiyanWarrior(canvas, 46f, 132f, animFrame, primary, secondary)
        canvas.restore()

        // Bottom left: Heart Rate
        if (showHr) {
            drawHeartIcon(canvas, 28f, 230f, Color.rgb(255, 68, 92))
            val pill = RectF(10f, 219f, 46f, 240f)
            canvas.drawRoundRect(pill, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(100, 255, 88, 110)
            })
        }

        // Bottom center: Glowing Green Dragon Radar orb + Calories flame
        val rx = 76f; val ry = 234f
        canvas.drawCircle(rx, ry, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 48, 22) })
        canvas.drawCircle(rx, ry, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.8f; color = Color.rgb(160, 178, 190)
        })
        val radarGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 0.8f; color = Color.rgb(34, 195, 75)
        }
        canvas.drawCircle(rx, ry, 7f, radarGrid)
        canvas.drawLine(rx - 11f, ry, rx + 11f, ry, radarGrid)
        canvas.drawLine(rx, ry - 11f, rx, ry + 11f, radarGrid)
        canvas.drawCircle(rx + 4f, ry - 3f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 220, 40) })
        canvas.drawCircle(rx - 3f, ry + 4f, 1.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 220, 40) })
        if (showCalories) {
            drawFlameIcon(canvas, 64f, 256f, Color.rgb(255, 168, 52))
        }

        // Bottom right: Framed Scouter Telemetry Box (Steps + Distance)
        if (showSteps || showDistance) {
            val scouter = RectF(126f, 222f, w - 8f, h - 8f)
            canvas.drawRoundRect(scouter, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 14, 18, 16) })
            canvas.drawRoundRect(scouter, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.3f; color = Color.argb(165, 220, 232, 240)
            })
            if (showSteps) drawFootprintIcon(canvas, 136f, 234f, primary)
            if (showDistance) drawPinIcon(canvas, 136f, 256f, Color.rgb(100, 232, 255))
        }
    }

    internal fun drawSaiyanWarrior(
        canvas: Canvas,
        cx: Float,
        bottomY: Float,
        stage: Int,
        primary: Int,
        secondary: Int
    ) {
        val form = ((stage % 4) + 4) % 4
        val hairColor = when (form) {
            0 -> Color.rgb(20, 24, 34)          // Base obsidian hair
            1 -> Color.rgb(255, 224, 54)         // SSJ1 bright gold
            2 -> Color.rgb(255, 212, 24)         // SSJ3 fierce gold
            else -> Color.rgb(235, 36, 72)       // Crimson God hair
        }
        val auraOuter = when (form) {
            0 -> Color.argb(90, 80, 210, 255)
            1 -> Color.argb(190, 255, 210, 30)
            2 -> Color.argb(225, 255, 235, 80)
            else -> Color.argb(225, 255, 68, 24)
        }
        val auraInner = when (form) {
            0 -> withAlpha(primary, 95)
            1 -> Color.argb(215, 255, 250, 175)
            2 -> Color.argb(235, 255, 252, 210)
            else -> Color.argb(220, 255, 196, 64)
        }

        // Dramatic jagged ki flame aura behind fighter
        val flame = Path().apply {
            moveTo(cx - 24f, bottomY - 4f)
            lineTo(cx - 38f, bottomY - 38f)
            lineTo(cx - 28f, bottomY - 46f)
            lineTo(cx - 36f, bottomY - 82f)
            lineTo(cx - 20f, bottomY - 86f)
            lineTo(cx - 18f, bottomY - 122f)
            lineTo(cx - 4f, bottomY - 108f)
            lineTo(cx + 2f, bottomY - 128f)
            lineTo(cx + 12f, bottomY - 106f)
            lineTo(cx + 26f, bottomY - 120f)
            lineTo(cx + 22f, bottomY - 84f)
            lineTo(cx + 38f, bottomY - 76f)
            lineTo(cx + 29f, bottomY - 44f)
            lineTo(cx + 39f, bottomY - 30f)
            lineTo(cx + 24f, bottomY - 4f)
            close()
        }
        canvas.drawPath(flame, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = auraOuter })
        canvas.save()
        canvas.scale(0.84f, 0.88f, cx, bottomY - 12f)
        canvas.drawPath(flame, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = auraInner })
        canvas.restore()

        // SSJ3 flowing golden back mane
        if (form == 2) {
            val mane = Path().apply {
                moveTo(cx - 12f, bottomY - 98f)
                lineTo(cx - 26f, bottomY - 56f)
                lineTo(cx - 14f, bottomY - 42f)
                lineTo(cx, bottomY - 54f)
                lineTo(cx + 15f, bottomY - 40f)
                lineTo(cx + 27f, bottomY - 58f)
                lineTo(cx + 12f, bottomY - 98f)
                close()
            }
            canvas.drawPath(mane, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(245, 194, 16) })
            // Crackling cyan ki lightning arcs
            val boltP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.6f; color = Color.rgb(120, 240, 255)
            }
            canvas.drawLine(cx - 34f, bottomY - 92f, cx - 24f, bottomY - 76f, boltP)
            canvas.drawLine(cx - 24f, bottomY - 76f, cx - 32f, bottomY - 64f, boltP)
            canvas.drawLine(cx + 33f, bottomY - 88f, cx + 24f, bottomY - 70f, boltP)
            canvas.drawLine(cx + 24f, bottomY - 70f, cx + 32f, bottomY - 56f, boltP)
        }

        // Boots & Martial Arts Gi Pants (Vermilion Orange + Cobalt Belt)
        val giDark = Color.rgb(218, 86, 12)
        val giBright = Color.rgb(255, 136, 28)
        val bootBlue = Color.rgb(24, 62, 168)
        val pantPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(cx - 18f, bottomY - 60f, cx + 18f, bottomY, giBright, giDark, Shader.TileMode.CLAMP)
        }
        val legs = Path().apply {
            moveTo(cx - 12f, bottomY - 56f); lineTo(cx + 12f, bottomY - 56f)
            lineTo(cx + 19f, bottomY - 14f); lineTo(cx + 6f, bottomY - 14f)
            lineTo(cx, bottomY - 38f)
            lineTo(cx - 6f, bottomY - 14f); lineTo(cx - 19f, bottomY - 14f)
            close()
        }
        canvas.drawPath(legs, pantPaint)
        canvas.drawRoundRect(RectF(cx - 20f, bottomY - 16f, cx - 5f, bottomY - 3f), 3f, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })
        canvas.drawRoundRect(RectF(cx + 5f, bottomY - 16f, cx + 20f, bottomY - 3f), 3f, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })
        canvas.drawRect(cx - 19f, bottomY - 14f, cx - 6f, bottomY - 11.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })
        canvas.drawRect(cx + 6f, bottomY - 14f, cx + 19f, bottomY - 11.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })

        // Torso Gi + Blue Undershirt + Power Sash + Arms
        val torso = Path().apply {
            moveTo(cx - 16f, bottomY - 88f); lineTo(cx + 16f, bottomY - 88f)
            lineTo(cx + 12f, bottomY - 54f); lineTo(cx - 12f, bottomY - 54f); close()
        }
        canvas.drawPath(torso, pantPaint)
        // Cobalt V-neck undershirt
        val vest = Path().apply {
            moveTo(cx - 8f, bottomY - 88f); lineTo(cx + 8f, bottomY - 88f); lineTo(cx, bottomY - 68f); close()
        }
        canvas.drawPath(vest, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })
        // Blue waist belt
        canvas.drawRoundRect(RectF(cx - 13f, bottomY - 58f, cx + 13f, bottomY - 52f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })

        // Powering-up muscular arms & fists
        val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(245, 198, 158) }
        canvas.drawRoundRect(RectF(cx - 25f, bottomY - 85f, cx - 14f, bottomY - 60f), 5f, 5f, skinPaint)
        canvas.drawRoundRect(RectF(cx + 14f, bottomY - 85f, cx + 25f, bottomY - 60f), 5f, 5f, skinPaint)
        canvas.drawRoundRect(RectF(cx - 25f, bottomY - 68f, cx - 15f, bottomY - 62f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })
        canvas.drawRoundRect(RectF(cx + 15f, bottomY - 68f, cx + 25f, bottomY - 62f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bootBlue })

        // Head & fierce gaze
        val headY = bottomY - 96f
        canvas.drawOval(RectF(cx - 8.5f, headY - 9f, cx + 8.5f, headY + 9f), skinPaint)
        val eyeC = when (form) {
            0 -> Color.rgb(24, 28, 36)
            3 -> Color.rgb(255, 42, 75)
            else -> Color.rgb(32, 210, 235)
        }
        canvas.drawCircle(cx - 3.5f, headY - 1f, 1.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = eyeC })
        canvas.drawCircle(cx + 3.5f, headY - 1f, 1.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = eyeC })

        // Spiky Warrior Hair Crown
        val hair = Path().apply {
            moveTo(cx - 9f, headY - 2f)
            lineTo(cx - 17f, headY - 11f); lineTo(cx - 9f, headY - 11f)
            lineTo(cx - 15f, headY - 23f); lineTo(cx - 5f, headY - 16f)
            lineTo(cx - 2f, bottomY - 124f); lineTo(cx + 4f, headY - 17f)
            lineTo(cx + 14f, headY - 24f); lineTo(cx + 10f, headY - 12f)
            lineTo(cx + 18f, headY - 11f); lineTo(cx + 9f, headY - 2f)
            close()
        }
        canvas.drawPath(hair, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = hairColor })
        canvas.drawPath(hair, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(120, 255, 255, 255)
        })
    }

    internal fun drawKawaiiBeamArtwork(
        canvas: Canvas,
        width: Int,
        height: Int,
        primary: Int,
        secondary: Int,
        bgTop: Int,
        bgBottom: Int,
        label: String,
        showSteps: Boolean,
        showHr: Boolean,
        showBattery: Boolean,
        showWeather: Boolean,
        showCalories: Boolean,
        showDistance: Boolean
    ) {
        val w = width.toFloat()
        val h = height.toFloat()

        // Deep matte charcoal background so the pastel pink beam glows sharply
        drawBgGradient(canvas, width, height, bgTop, bgBottom)

        // Dual diagonal pastel spotlight beams projecting from top-right down across the dial
        val beamRim = Path().apply {
            moveTo(246f, -12f); lineTo(w + 10f, 16f); lineTo(42f, 186f); lineTo(4f, 148f); close()
        }
        canvas.drawPath(beamRim, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(220f, 10f, 20f, 170f, withAlpha(primary, 95), withAlpha(primary, 15), Shader.TileMode.CLAMP)
        })

        val mainBeam = Path().apply {
            moveTo(212f, -6f)
            lineTo(w + 14f, 28f)
            lineTo(234f, 266f)
            lineTo(14f, 254f)
            lineTo(20f, 120f)
            close()
        }
        canvas.drawPath(mainBeam, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                220f, 10f, 90f, 258f,
                intArrayOf(lightenColor(primary, 0.36f), primary, withAlpha(primary, 125), Color.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
        })

        // Soft glowing spotlight pool under plushies
        canvas.drawOval(
            RectF(36f, 232f, 212f, 270f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.RadialGradient(
                    124f, 250f, 90f,
                    intArrayOf(withAlpha(primary, 120), withAlpha(primary, 35), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.6f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        )

        // Luminous pastel ribbon banner across the upper beam for Date/Week & Time clarity
        val ribbon = RectF(44f, 70f, 224f, 160f)
        canvas.drawRoundRect(ribbon, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(44f, 70f, 224f, 160f, withAlpha(secondary, 228), withAlpha(primary, 215), Shader.TileMode.CLAMP)
        })
        canvas.drawRoundRect(ribbon, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.6f; color = withAlpha(Color.WHITE, 185)
        })
        // Dark espresso colon dots inside bright spotlight ribbon
        val colonInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 14, 26) }
        canvas.drawCircle(130f, 118f, 3.2f, colonInk)
        canvas.drawCircle(130f, 136f, 3.2f, colonInk)

        // Top-left dark zone kawaii mini head badges
        val inkLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.4f; color = withAlpha(Color.WHITE, 230)
        }
        val miniFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 255, 255) }
        if (showSteps) {
            // Bunny badge (y=20)
            canvas.drawCircle(20f, 22f, 7f, miniFill); canvas.drawCircle(20f, 22f, 7f, inkLine)
            canvas.drawOval(RectF(15f, 10f, 19f, 17f), inkLine)
            canvas.drawOval(RectF(21f, 10f, 25f, 17f), inkLine)
        }
        if (showHr) {
            // Kitty badge (y=46)
            canvas.drawCircle(20f, 46f, 7f, miniFill); canvas.drawCircle(20f, 46f, 7f, inkLine)
            canvas.drawCircle(20f, 46f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 118, 148) })
        }
        if (showWeather) {
            // Tiny bear / weather badge (y=72)
            canvas.drawCircle(20f, 72f, 6.5f, miniFill); canvas.drawCircle(20f, 72f, 6.5f, inkLine)
            canvas.drawCircle(14.5f, 66.5f, 2.5f, inkLine); canvas.drawCircle(25.5f, 66.5f, 2.5f, inkLine)
        }
        if (showBattery) {
            drawMiniBatteryFrame(canvas, 104f, 20f, primary)
        }

        // Kawaii Bunny-Hooded Mochi Plushie (center-left cx=92, baseY=258)
        val bx = 92f; val by = 224f
        val inkOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.2f; color = Color.rgb(34, 18, 28)
        }
        val hoodFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(bx, by - 58f, bx, by + 32f, Color.rgb(255, 186, 210), Color.rgb(245, 134, 172), Shader.TileMode.CLAMP)
        }
        // Tall fluffy bunny ears
        canvas.save(); canvas.rotate(-14f, bx - 16f, by - 36f)
        canvas.drawOval(RectF(bx - 24f, by - 64f, bx - 8f, by - 26f), hoodFill)
        canvas.drawOval(RectF(bx - 24f, by - 64f, bx - 8f, by - 26f), inkOutline)
        canvas.restore()
        canvas.save(); canvas.rotate(14f, bx + 16f, by - 36f)
        canvas.drawOval(RectF(bx + 8f, by - 64f, bx + 24f, by - 26f), hoodFill)
        canvas.drawOval(RectF(bx + 8f, by - 64f, bx + 24f, by - 26f), inkOutline)
        canvas.restore()
        // Chubby pink plushie hood & body
        canvas.drawOval(RectF(bx - 26f, by - 6f, bx + 26f, by + 32f), hoodFill)
        canvas.drawOval(RectF(bx - 26f, by - 6f, bx + 26f, by + 32f), inkOutline)
        canvas.drawOval(RectF(bx - 30f, by - 36f, bx + 30f, by + 16f), hoodFill)
        canvas.drawOval(RectF(bx - 30f, by - 36f, bx + 30f, by + 16f), inkOutline)
        // Creamy oval face inside hood
        canvas.drawOval(RectF(bx - 22f, by - 26f, bx + 22f, by + 10f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })
        canvas.drawOval(RectF(bx - 22f, by - 26f, bx + 22f, by + 10f), inkOutline)
        // Sparkly dark kawaii eyes & rosy cheeks
        val eyeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 18, 28) }
        val cheekFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(145, 255, 130, 165) }
        canvas.drawCircle(bx - 9.5f, by - 11f, 3.6f, eyeFill)
        canvas.drawCircle(bx + 9.5f, by - 11f, 3.6f, eyeFill)
        canvas.drawCircle(bx - 10.7f, by - 12.2f, 1.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(bx + 8.3f, by - 12.2f, 1.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawOval(RectF(bx - 18f, by - 6f, bx - 10f, by - 1f), cheekFill)
        canvas.drawOval(RectF(bx + 10f, by - 6f, bx + 18f, by - 1f), cheekFill)
        // Cute 'w' smile + tiny arms
        canvas.drawArc(RectF(bx - 4.5f, by - 7f, bx, by - 2.5f), 0f, 180f, false, inkOutline)
        canvas.drawArc(RectF(bx, by - 7f, bx + 4.5f, by - 2.5f), 0f, 180f, false, inkOutline)
        canvas.drawOval(RectF(bx - 30f, by + 6f, bx - 16f, by + 20f), hoodFill)
        canvas.drawOval(RectF(bx - 30f, by + 6f, bx - 16f, by + 20f), inkOutline)
        canvas.drawOval(RectF(bx + 16f, by + 6f, bx + 30f, by + 20f), hoodFill)
        canvas.drawOval(RectF(bx + 16f, by + 6f, bx + 30f, by + 20f), inkOutline)

        // Sleepy Fluffy Charcoal Puff Companion (right cx=176, cy=224)
        val px = 176f; val py = 224f
        val puffFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(48, 52, 64) }
        val puffOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(18, 20, 26)
        }
        for (a in 0 until 8) {
            val rad = Math.toRadians(a * 45.0)
            canvas.drawCircle((px + cos(rad) * 16f).toFloat(), (py + sin(rad) * 12f).toFloat(), 11f, puffOutline)
        }
        for (a in 0 until 8) {
            val rad = Math.toRadians(a * 45.0)
            canvas.drawCircle((px + cos(rad) * 16f).toFloat(), (py + sin(rad) * 12f).toFloat(), 10f, puffFill)
        }
        canvas.drawOval(RectF(px - 20f, py - 14f, px + 20f, py + 14f), puffFill)
        val sleepyEye = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(218, 224, 236)
        }
        canvas.drawLine(px - 11f, py - 1f, px - 5f, py - 1f, sleepyEye)
        canvas.drawLine(px + 5f, py - 1f, px + 11f, py - 1f, sleepyEye)
        canvas.drawArc(RectF(px - 3f, py + 2f, px + 3f, py + 7f), 190f, 160f, false, sleepyEye)

        // Sparkles + Bottom optional telemetry + tiny badge label
        drawSparkle(canvas, 44f, 184f, 5.5f, primary)
        drawSparkle(canvas, 146f, 182f, 4.5f, secondary)
        drawSparkle(canvas, 212f, 202f, 5f, primary)
        if (showCalories) drawFlameIcon(canvas, 22f, 236f, Color.rgb(255, 168, 76))
        if (showDistance) drawPinIcon(canvas, 172f, 256f, Color.rgb(100, 232, 255))
        canvas.drawText(
            label,
            120f,
            274f,
            labelPaint(9.5f, withAlpha(primary, 215), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0.24f)
        )
    }

    private fun drawBgGradient(canvas: Canvas, w: Int, h: Int, bgTop: Int, bgBottom: Int) {
        canvas.drawRect(
            0f, 0f, w.toFloat(), h.toFloat(),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
        )
    }

    private fun drawSparkle(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = withAlpha(color, 220) }
        val path = Path().apply {
            moveTo(cx, cy - r)
            lineTo(cx + r * 0.28f, cy - r * 0.28f)
            lineTo(cx + r, cy)
            lineTo(cx + r * 0.28f, cy + r * 0.28f)
            lineTo(cx, cy + r)
            lineTo(cx - r * 0.28f, cy + r * 0.28f)
            lineTo(cx - r, cy)
            lineTo(cx - r * 0.28f, cy - r * 0.28f)
            close()
        }
        canvas.drawPath(path, p)
    }

    private fun drawFootprintIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawOval(RectF(cx - 4f, cy - 3f, cx + 1f, cy + 5f), p)
        canvas.drawOval(RectF(cx + 1f, cy - 6f, cx + 5f, cy + 1f), p)
    }

    private fun drawHeartIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val path = Path().apply {
            moveTo(cx, cy + 5f)
            cubicTo(cx - 8f, cy - 1f, cx - 7f, cy - 7f, cx, cy - 2f)
            cubicTo(cx + 7f, cy - 7f, cx + 8f, cy - 1f, cx, cy + 5f)
            close()
        }
        canvas.drawPath(path, p)
    }

    private fun drawFlameIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val outer = Path().apply {
            moveTo(cx, cy - 6f)
            cubicTo(cx + 5f, cy - 1f, cx + 5f, cy + 5f, cx, cy + 6f)
            cubicTo(cx - 5f, cy + 5f, cx - 5f, cy - 1f, cx, cy - 6f)
            close()
        }
        canvas.drawPath(outer, p)
        canvas.drawCircle(cx, cy + 2f, 1.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.rgb(255, 238, 170) })
    }

    private fun drawPinIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; this.color = color
        }
        canvas.drawLine(cx - 5f, cy + 3f, cx + 5f, cy - 3f, p)
        canvas.drawCircle(cx - 5f, cy + 3f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        canvas.drawCircle(cx + 5f, cy - 3f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    internal fun toIwfColor(color: Int): String =
        "0xFF%06X".format(color and 0x00FFFFFF)

    private fun drawSunIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawCircle(cx, cy, 3.6f, p)
        val ray = Paint(p).apply { strokeWidth = 1.2f }
        for (a in 0 until 8) {
            val rad = Math.toRadians(a * 45.0)
            canvas.drawLine(
                (cx + cos(rad) * 5f).toFloat(), (cy + sin(rad) * 5f).toFloat(),
                (cx + cos(rad) * 7f).toFloat(), (cy + sin(rad) * 7f).toFloat(), ray
            )
        }
    }

    private fun drawMiniBatteryFrame(canvas: Canvas, x: Float, y: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.2f; this.color = color
        }
        canvas.drawRoundRect(RectF(x, y - 4f, x + 12f, y + 4f), 1.5f, 1.5f, p)
        canvas.drawRect(x + 12f, y - 2f, x + 14f, y + 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        canvas.drawRect(x + 2f, y - 2f, x + 9.5f, y + 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    /**
     * Renders a rich RGB565 vertical-gradient glyph with drop shadow, optional outer glow,
     * and crisp 4bpp anti-aliased alpha mask.
     * Required on boAt Xtend `fw 15` because firmware ignores `fgcolor` tinting on `0x85` glyphs!
     */
    internal fun renderColoredGlyphRaw(
        text: String,
        width: Int,
        height: Int,
        textSize: Float,
        typeface: Typeface,
        topColor: Int,
        bottomColor: Int,
        shadowColor: Int = 0,
        glowColor: Int = 0
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            this.typeface = typeface
            textAlign = Paint.Align.CENTER
        }
        val fm = paint.fontMetrics
        val baseline = (height - (fm.descent + fm.ascent)) / 2f

        if (Color.alpha(glowColor) > 0) {
            paint.shader = null
            paint.color = glowColor
            for ((dx, dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
                c.drawText(text, width / 2f + dx, baseline + dy, paint)
            }
        }
        if (Color.alpha(shadowColor) > 0) {
            paint.shader = null
            paint.color = shadowColor
            c.drawText(text, width / 2f + 1.5f, baseline + 2.0f, paint)
        }
        paint.shader = LinearGradient(0f, height * 0.12f, 0f, height * 0.88f, topColor, bottomColor, Shader.TileMode.CLAMP)
        c.drawText(text, width / 2f, baseline, paint)

        val pixels = bitmapToArgb(bmp)
        bmp.recycle()
        return encodeRawImage(width, height, pixels, forceOpaque = false)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun lightenColor(color: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (Color.red(color) + (255 - Color.red(color)) * f).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * f).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * f).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun darkenColor(color: Int, fraction: Float): Int {
        val f = (1f - fraction.coerceIn(0f, 1f))
        return Color.rgb(
            (Color.red(color) * f).toInt().coerceIn(0, 255),
            (Color.green(color) * f).toInt().coerceIn(0, 255),
            (Color.blue(color) * f).toInt().coerceIn(0, 255)
        )
    }

    private fun labelPaint(
        textSize: Float,
        color: Int,
        typeface: Typeface,
        letterSpacing: Float
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        this.textSize = textSize
        this.typeface = typeface
        this.textAlign = Paint.Align.CENTER
        this.letterSpacing = letterSpacing
    }

    internal fun bitmapToArgb(bmp: Bitmap): IntArray {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return pixels
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int = runCatching {
        Color.parseColor(hex.trim().let { if (it.startsWith("#")) it else "#$it" })
    }.getOrDefault(fallback)

    internal fun writeU16LE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    internal fun writeU32LE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
