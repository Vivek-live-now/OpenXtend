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
import java.io.ByteArrayOutputStream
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
    val iwfFileName: String get() = "$baseName.iwf"
    val lzFileName: String get() = "$baseName.iwf.lz"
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
    private const val PREVIEW_WIDTH = 160
    private const val PREVIEW_HEIGHT = 186

    const val CONTAINER_VERSION = 1
    const val TOC_ENTRY_SIZE = 40
    const val TOC_NAME_MAX = 30
    const val RAW_HEADER_SIZE = 16
    const val FORMAT_ARGB565 = 0x85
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
              "preview": "preview.png",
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
            "preview.png" to encodeRawImage(previewWidth, previewHeight, previewArgb, forceOpaque = true),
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
     * Renders a native **240×280** (boAt Xtend ID206) dial matching the selected [WatchFaceStyle]:
     * - [WatchFaceStyle.ANALOG_CLASSIC]: camera-verified `watch`/`time` hands (`h.png`, `m.png`, `ss.png`)
     * - [WatchFaceStyle.DIGITAL_STACKED]: `witch2.iwf.lz`-exact stacked `hour`/`min` + `date`/`week`/`step`
     * - [WatchFaceStyle.DIGITAL_CENTER]: centered `hour` : `min` + `date`/`week`/`step`
     * - [WatchFaceStyle.HUD_TACTICAL]: tactical grid HUD with `hour` : `min` + `date`/`week`/`step`
     *
     * Every image asset uses `RAW\0` RGB565 BE (+ optional 4bpp alpha, high nibble = even pixel),
     * matching `CloudDialMake` and real `witch2.iwf.lz` / `f283.iwf` captures.
     * Digit/weekday glyphs use solid-white (`0xFFFF`) RGB planes + 4bpp alpha masks tinted by
     * `fgcolor` (`"0xFFRRGGBB"`), matching both `witch2.iwf.lz` and `f283.iwf` byte-for-byte.
     */
    fun buildFromWatchFaceConfig(
        config: WatchFaceConfig,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        return when (config.style) {
            WatchFaceStyle.ANALOG_CLASSIC -> buildNativeAnalogFromConfig(config, blockSize)
            WatchFaceStyle.DIGITAL_STACKED,
            WatchFaceStyle.DIGITAL_CENTER,
            WatchFaceStyle.HUD_TACTICAL -> buildNativeDigitalFromConfig(config, blockSize)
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
        previewArgb: IntArray,
        extraRawEntries: List<Pair<String, ByteArray>>,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        val safeName = WatchFaceGenerator.sanitizeFileName(baseName).take(16).ifBlank { "custom1" }
        val entries = mutableListOf<Pair<String, ByteArray>>(
            "iwf.json" to iwfJson.toByteArray(StandardCharsets.UTF_8),
            "font.json" to fontJson.toByteArray(StandardCharsets.UTF_8),
            "bg.png" to encodeRawImage(width, height, bgArgb, forceOpaque = true),
            "preview.png" to encodeRawImage(previewWidth, previewHeight, previewArgb, forceOpaque = true)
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
        blockSize: Int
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
        val primaryHex = toIwfHexColor(primary)
        val secondaryHex = toIwfHexColor(secondary)
        val mutedColor = Color.rgb(139, 148, 158)
        val showDate = WatchFaceWidget.DATE in config.enabledWidgets
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val label = config.customLabel.trim().take(14).uppercase().ifBlank { "OPENXTEND" }

        val bgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bgBmp)
        canvas.drawRect(
            0f, 0f, w.toFloat(), h.toFloat(),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
        )

        val digitW: Int
        val digitH: Int
        val hourX: Int
        val hourY: Int
        val minX: Int
        val minY: Int
        val dateX: Int
        val dateY: Int
        val weekX: Int
        val weekY: Int
        val stepX: Int
        val stepY: Int
        val previewHourPos: Pair<Float, Float>
        val previewMinPos: Pair<Float, Float>
        val previewTimeSize: Float

        val boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        when (config.style) {
            WatchFaceStyle.DIGITAL_STACKED -> {
                // Outer rounded accent bezel
                canvas.drawRoundRect(
                    RectF(8f, 8f, w - 8f, h - 8f),
                    24f, 24f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 2f
                        color = Color.argb(85, Color.red(primary), Color.green(primary), Color.blue(primary))
                    }
                )
                // Divider pill between stacked HH and MM
                canvas.drawRoundRect(
                    RectF(cx - 38f, 129f, cx + 38f, 132f),
                    2f, 2f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(145, Color.red(primary), Color.green(primary), Color.blue(primary))
                    }
                )
                if (showSteps) {
                    canvas.drawText(
                        "STEPS",
                        cx,
                        227f,
                        labelPaint(10f, mutedColor, boldMono, 0.14f)
                    )
                }
                canvas.drawText(
                    label,
                    cx,
                    262f,
                    labelPaint(11f, Color.argb(210, Color.red(primary), Color.green(primary), Color.blue(primary)), boldMono, 0.14f)
                )
                digitW = 60
                digitH = 74
                hourX = 60
                hourY = 50
                minX = 60
                minY = 138
                dateX = 24
                dateY = 22
                weekX = 166
                weekY = 22
                stepX = 76
                stepY = 230
                previewHourPos = 120f to 114f
                previewMinPos = 120f to 202f
                previewTimeSize = 72f
            }

            WatchFaceStyle.DIGITAL_CENTER -> {
                // Concentric OLED ring
                canvas.drawCircle(
                    cx, h / 2f, 108f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 2.5f
                        color = Color.argb(110, Color.red(primary), Color.green(primary), Color.blue(primary))
                    }
                )
                canvas.drawText(
                    label,
                    cx,
                    50f,
                    labelPaint(11f, Color.argb(220, Color.red(primary), Color.green(primary), Color.blue(primary)), boldMono, 0.18f)
                )
                // Crisp ':' colon between HH and MM
                val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary }
                canvas.drawCircle(cx, 128f, 4f, colonPaint)
                canvas.drawCircle(cx, 152f, 4f, colonPaint)
                if (showSteps) {
                    canvas.drawText("STEPS", cx, 198f, labelPaint(10f, mutedColor, boldMono, 0.14f))
                }
                digitW = 42
                digitH = 62
                hourX = 26
                hourY = 109
                minX = 130
                minY = 109
                dateX = 68
                dateY = 74
                weekX = 128
                weekY = 74
                stepX = 76
                stepY = 202
                previewHourPos = 68f to 162f
                previewMinPos = 172f to 162f
                previewTimeSize = 54f
            }

            else -> { // HUD_TACTICAL
                val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(26, Color.red(primary), Color.green(primary), Color.blue(primary))
                    strokeWidth = 1f
                }
                var gx = 20f
                while (gx < w) {
                    canvas.drawLine(gx, 0f, gx, h.toFloat(), gridPaint)
                    gx += 20f
                }
                var gy = 20f
                while (gy < h) {
                    canvas.drawLine(0f, gy, w.toFloat(), gy, gridPaint)
                    gy += 20f
                }
                // Tactical corner L-brackets
                val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                    color = primary
                }
                val b = 22f
                val m = 10f
                canvas.drawLine(m, m, m + b, m, bracketPaint)
                canvas.drawLine(m, m, m, m + b, bracketPaint)
                canvas.drawLine(w - m, m, w - m - b, m, bracketPaint)
                canvas.drawLine(w - m, m, w - m, m + b, bracketPaint)
                canvas.drawLine(m, h - m, m + b, h - m, bracketPaint)
                canvas.drawLine(m, h - m, m, h - m - b, bracketPaint)
                canvas.drawLine(w - m, h - m, w - m - b, h - m, bracketPaint)
                canvas.drawLine(w - m, h - m, w - m, h - m - b, bracketPaint)

                // Top header label
                canvas.drawText(
                    label,
                    24f,
                    36f,
                    labelPaint(12f, primary, boldMono, 0.10f).apply { textAlign = Paint.Align.LEFT }
                )
                // Time card frame
                val timeRect = RectF(16f, 88f, w - 16f, 178f)
                canvas.drawRoundRect(
                    timeRect, 12f, 12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 12, 18, 24) }
                )
                canvas.drawRoundRect(
                    timeRect, 12f, 12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1.5f
                        color = Color.argb(150, Color.red(primary), Color.green(primary), Color.blue(primary))
                    }
                )
                val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary }
                canvas.drawCircle(cx, 122f, 4f, colonPaint)
                canvas.drawCircle(cx, 146f, 4f, colonPaint)

                // Bottom telemetry frame
                if (showSteps) {
                    val stepRect = RectF(28f, 198f, w - 28f, 250f)
                    canvas.drawRoundRect(
                        stepRect, 10f, 10f,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(160, 12, 18, 24) }
                    )
                    canvas.drawRoundRect(
                        stepRect, 10f, 10f,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = 1f
                            color = Color.argb(95, Color.red(primary), Color.green(primary), Color.blue(primary))
                        }
                    )
                    canvas.drawText("STEPS", cx, 216f, labelPaint(10f, mutedColor, boldMono, 0.16f))
                }
                digitW = 42
                digitH = 62
                hourX = 26
                hourY = 102
                minX = 130
                minY = 102
                dateX = 22
                dateY = 58
                weekX = 166
                weekY = 58
                stepX = 76
                stepY = 222
                previewHourPos = 68f to 156f
                previewMinPos = 172f to 156f
                previewTimeSize = 54f
            }
        }

        // Build white+alpha RAW\0 glyph sets (tinted by firmware using fgcolor, matching witch2.iwf.lz)
        val extraEntries = mutableListOf<Pair<String, ByteArray>>()
        val fontItems = mutableListOf<String>()

        fontItems.add("""{"name":"num_big","bpp":16,"format":"png"}""")
        for (d in 0..9) {
            extraEntries.add("num_big_$d" to renderWhiteGlyphRaw(d.toString(), digitW, digitH, digitH * 0.94f, boldMono))
        }

        val smDigitW = 12
        val smDigitH = 18
        val weekW = 48
        val weekH = 18
        if (showDate || showSteps) {
            fontItems.add("""{"name":"num_sm","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_sm_$d" to renderWhiteGlyphRaw(d.toString(), smDigitW, smDigitH, 16f, boldMono))
            }
            if (showDate) {
                // f283.iwf uses glyph index 10 as date separator
                extraEntries.add("num_sm_10" to renderWhiteGlyphRaw("/", 10, smDigitH, 16f, boldMono))
            }
        }

        if (showDate) {
            fontItems.add("""{"name":"week","bpp":16,"format":"png"}""")
            val days = listOf(
                "week_en_sun" to "SUN",
                "week_en_mon" to "MON",
                "week_en_tue" to "TUE",
                "week_en_wed" to "WED",
                "week_en_thur" to "THU",
                "week_en_fri" to "FRI",
                "week_en_sat" to "SAT"
            )
            for ((entryName, labelText) in days) {
                extraEntries.add(entryName to renderWhiteGlyphRaw(labelText, weekW, weekH, 14f, boldMono))
            }
        }

        val items = mutableListOf<String>()
        items.add(
            """{"widget":"custom","type":"hour","x":$hourX,"y":$hourY,"w":${digitW * 2},"h":$digitH,"fgcolor":"$primaryHex","font":"num_big","fontnum":10}"""
        )
        items.add(
            """{"widget":"custom","type":"min","x":$minX,"y":$minY,"w":${digitW * 2},"h":$digitH,"fgcolor":"$secondaryHex","font":"num_big","fontnum":10}"""
        )
        if (showDate) {
            items.add(
                """{"widget":"custom","type":"date","x":$dateX,"y":$dateY,"w":58,"h":$smDigitH,"fgcolor":"$secondaryHex","fgrender":"$secondaryHex","align":"left","style":1,"font":"num_sm","fontnum":11}"""
            )
            items.add(
                """{"widget":"custom","type":"week","x":$weekX,"y":$weekY,"w":$weekW,"h":$weekH,"fgcolor":"$primaryHex","fgrender":"$primaryHex","align":"left","style":0,"font":"week","fontnum":7}"""
            )
        }
        if (showSteps) {
            items.add(
                """{"widget":"custom","type":"step","x":$stepX,"y":$stepY,"w":88,"h":$smDigitH,"fgcolor":"$primaryHex","align":"center","font":"num_sm","fontnum":10}"""
            )
        }

        val iwfJson =
            """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"$safeName","author":"OpenXtend","description":"ID206","deviceId":"ID206","bluetooth":false,"disturb":false,"battery":false,"environment":"Production","bkground":"bg.png","item":[${items.joinToString(",")}]}"""
        val fontJson = """{"item":[${fontItems.joinToString(",")}]}"""

        // Render preview thumbnail (sample 10:08)
        val previewFull = bgBmp.copy(Bitmap.Config.ARGB_8888, true)
        val pCanvas = Canvas(previewFull)
        pCanvas.drawText("10", previewHourPos.first, previewHourPos.second, labelPaint(previewTimeSize, primary, boldMono, 0.02f))
        pCanvas.drawText("08", previewMinPos.first, previewMinPos.second, labelPaint(previewTimeSize, secondary, boldMono, 0.02f))
        if (showDate) {
            pCanvas.drawText("12/30", dateX + 28f, dateY + 14f, labelPaint(13f, secondary, boldMono, 0.02f))
            pCanvas.drawText("WED", weekX + 24f, weekY + 14f, labelPaint(13f, primary, boldMono, 0.04f))
        }
        if (showSteps) {
            pCanvas.drawText("6842", stepX + 44f, stepY + 15f, labelPaint(15f, primary, boldMono, 0.04f))
        }
        val previewBmp = Bitmap.createScaledBitmap(previewFull, PREVIEW_WIDTH, PREVIEW_HEIGHT, true)
        previewFull.recycle()

        val bundle = buildDigitalBundle(
            baseName = safeName,
            iwfJson = iwfJson,
            fontJson = fontJson,
            width = w,
            height = h,
            bgArgb = bitmapToArgb(bgBmp),
            previewWidth = PREVIEW_WIDTH,
            previewHeight = PREVIEW_HEIGHT,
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
        blockSize: Int
    ): NativeIwfBundle {
        val w = ID206_WIDTH
        val h = ID206_HEIGHT
        val cx = w / 2f
        val cy = h / 2f
        val primary = parseColorSafe(config.primaryColorHex, Color.rgb(0, 229, 255))
        val secondary = parseColorSafe(config.secondaryColorHex, Color.rgb(240, 244, 248))
        val bgTop = parseColorSafe(config.bgTopHex, Color.rgb(6, 10, 16))
        val bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK)

        val bgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bgBmp)
        canvas.drawRect(
            0f, 0f, w.toFloat(), h.toFloat(),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
        )

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(120, Color.red(primary), Color.green(primary), Color.blue(primary))
        }
        canvas.drawCircle(cx, cy, 104f, ringPaint)

        // 12 hour markers
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 12) {
            val angle = Math.toRadians((i * 30 - 90).toDouble())
            val major = i % 3 == 0
            val rOuter = 98f
            val rInner = if (major) 82f else 89f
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
        canvas.drawText(
            label,
            cx,
            cy - 44f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primary
                textSize = 14f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.08f
            }
        )

        // Hand sprites (even widths for clean 4bpp alpha packing)
        val hourBmp = renderHandBitmap(16, 76, 8f, 62f, 7f, secondary, primary)
        val minBmp = renderHandBitmap(14, 102, 7f, 88f, 5f, primary, secondary)
        val secBmp = renderSecondHandBitmap(10, 120, 5f, 96f, Color.rgb(255, 82, 82))

        // Preview thumbnail with sample 10:10 hands drawn
        val previewFull = bgBmp.copy(Bitmap.Config.ARGB_8888, true)
        val pCanvas = Canvas(previewFull)
        drawRotatedHand(pCanvas, hourBmp, 8f, 62f, cx, cy, 305f)
        drawRotatedHand(pCanvas, minBmp, 7f, 88f, cx, cy, 60f)
        drawRotatedHand(pCanvas, secBmp, 5f, 96f, cx, cy, 180f)
        val previewBmp = Bitmap.createScaledBitmap(previewFull, PREVIEW_WIDTH, PREVIEW_HEIGHT, true)
        previewFull.recycle()

        val bundle = buildAnalogBundle(
            baseName = config.name.ifBlank { "openxtend1" },
            width = w,
            height = h,
            bgArgb = bitmapToArgb(bgBmp),
            previewWidth = PREVIEW_WIDTH,
            previewHeight = PREVIEW_HEIGHT,
            previewArgb = bitmapToArgb(previewBmp),
            hourW = hourBmp.width, hourH = hourBmp.height, hourPivotX = 8, hourPivotY = 62, hourArgb = bitmapToArgb(hourBmp),
            minW = minBmp.width, minH = minBmp.height, minPivotX = 7, minPivotY = 88, minArgb = bitmapToArgb(minBmp),
            secW = secBmp.width, secH = secBmp.height, secPivotX = 5, secPivotY = 96, secArgb = bitmapToArgb(secBmp),
            blockSize = blockSize
        )

        bgBmp.recycle()
        previewBmp.recycle()
        hourBmp.recycle()
        minBmp.recycle()
        secBmp.recycle()
        return bundle
    }

    fun saveBundleToDownloads(context: Context, bundle: NativeIwfBundle): Result<Pair<String, String>> {
        return runCatching {
            val p1 = writeDownloadFile(context, bundle.iwfFileName, bundle.rawIwf, "application/octet-stream")
            val p2 = writeDownloadFile(context, bundle.lzFileName, bundle.compressedIwfLz, "application/octet-stream")
            p1 to p2
        }
    }

    private fun writeDownloadFile(context: Context, fileName: String, bytes: ByteArray, mime: String): String {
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

    /**
     * Renders a solid-white RGB565 (`0xFFFF`) glyph with an anti-aliased 4bpp alpha mask
     * matching real `witch2.iwf.lz` (`num_hour_min_0..9`) and `f283.iwf` (`g282_*`, `week_en_*`).
     */
    private fun renderWhiteGlyphRaw(
        text: String,
        width: Int,
        height: Int,
        textSize: Float,
        typeface: Typeface
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            this.typeface = typeface
            textAlign = Paint.Align.CENTER
        }
        val fm = paint.fontMetrics
        val baseline = (height - (fm.descent + fm.ascent)) / 2f
        c.drawText(text, width / 2f, baseline, paint)

        val pixels = bitmapToArgb(bmp)
        bmp.recycle()
        // Keep RGB plane pure white (0xFFFFFF) so firmware tints cleanly via fgcolor and FastLZ shrinks tightly
        for (i in pixels.indices) {
            val a = (pixels[i] ushr 24) and 0xFF
            pixels[i] = (a shl 24) or 0x00FFFFFF
        }
        return encodeRawImage(width, height, pixels, forceOpaque = false)
    }

    private fun toIwfHexColor(color: Int): String =
        "0xFF%06X".format(color and 0x00FFFFFF)

    private fun bitmapToArgb(bmp: Bitmap): IntArray {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return pixels
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int = runCatching {
        Color.parseColor(hex.trim().let { if (it.startsWith("#")) it else "#$it" })
    }.getOrDefault(fallback)

    private fun writeU16LE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeU32LE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
