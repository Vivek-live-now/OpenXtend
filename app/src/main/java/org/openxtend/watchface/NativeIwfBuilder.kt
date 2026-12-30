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
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
    ): NativeIwfBundle {
        return when (config.style) {
            WatchFaceStyle.ANALOG_CLASSIC -> buildNativeAnalogFromConfig(config, blockSize)
            WatchFaceStyle.DESIGNER_SHOWCASE,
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
        val mutedColor = Color.rgb(139, 148, 158)
        val heartRed = Color.rgb(255, 88, 110)

        val showDate = WatchFaceWidget.DATE in config.enabledWidgets
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets
        val showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets
        val showWeather = WatchFaceWidget.WEATHER in config.enabledWidgets
        val showSeconds = config.showSeconds
        val showAmPm = !config.is24Hour
        val isDesigner = config.style == WatchFaceStyle.DESIGNER_SHOWCASE
        val label = config.customLabel.trim().take(14).uppercase().ifBlank { if (isDesigner) "NEKO" else "OPENXTEND" }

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
        val wxX: Int; val wxY: Int
        val previewHourPos: Pair<Float, Float>
        val previewMinPos: Pair<Float, Float>
        val previewTimeSize: Float

        when (config.style) {
            WatchFaceStyle.DESIGNER_SHOWCASE -> {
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
                    showWeather = showWeather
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
                wxX = 184; wxY = 236
                previewHourPos = 56f to 95f
                previewMinPos = 146f to 95f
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
                if (showSteps) {
                    canvas.drawLine(16f, 64f, 16f, 184f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; color = withAlpha(primary, 55)
                    })
                    canvas.drawLine(16f, 108f, 16f, 184f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; color = primary
                    })
                }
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
                if (showWeather) drawSunIcon(canvas, 174f, 224f, secondary)
                if (showBattery) drawMiniBatteryFrame(canvas, 166f, 20f, secondary)
                canvas.drawText(label, cx, 263f, labelPaint(10.5f, withAlpha(primary, 215), boldMono, 0.14f))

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
                wxX = 186; wxY = 216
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
                if (showWeather) drawSunIcon(canvas, 174f, 206f, secondary)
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
                wxX = 186; wxY = 198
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
                if (showWeather) {
                    canvas.drawRoundRect(r3, 8f, 8f, cardFill); canvas.drawRoundRect(r3, 8f, 8f, cardStroke2)
                    canvas.drawText("TEMP", 24f, 237f, labelPaint(8.5f, mutedColor, boldMono, 0.08f).apply { textAlign = Paint.Align.LEFT })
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
                wxX = 62; wxY = 238
                previewHourPos = 58f to 142f
                previewMinPos = 140f to 142f
                previewTimeSize = 44f
            }
        }

        // Bake REAL RGB565 vertical-gradient glyphs (fw 15 ignores fgcolor tinting!)
        val pTop = lightenColor(primary, 0.35f)
        val pBot = darkenColor(primary, 0.14f)
        val sTop = lightenColor(secondary, 0.25f)
        val sBot = darkenColor(secondary, 0.10f)
        val glowH = if (isDesigner) withAlpha(primary, 130) else 0
        val glowM = if (isDesigner) withAlpha(secondary, 115) else 0
        val shadow = if (isDesigner) Color.rgb(26, 8, 18) else Color.argb(170, 0, 0, 0)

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
                extraEntries.add("num_step_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, pTop, pBot, shadow, 0))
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
                extraEntries.add("num_bat_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, pTop, pBot, shadow, 0))
            }
            extraEntries.add("num_bat_10" to renderColoredGlyphRaw("%", 12, smH, 13f, boldMono, pTop, pBot, shadow, 0))
            items.add("""{"widget":"custom","type":"battery","x":$batX,"y":$batY,"w":46,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"right","font":"num_bat","fontnum":11}""")
        }

        if (showWeather) {
            fontItems.add("""{"name":"num_wx","bpp":16,"format":"png"}""")
            for (d in 0..9) {
                extraEntries.add("num_wx_$d" to renderColoredGlyphRaw(d.toString(), smW, smH, 13.5f, boldMono, sTop, sBot, shadow, 0))
            }
            extraEntries.add("num_wx_10" to renderColoredGlyphRaw("°", 10, smH, 14f, boldMono, sTop, sBot, shadow, 0))
            items.add("""{"widget":"custom","type":"weather","x":$wxX,"y":$wxY,"w":40,"h":$smH,"fgcolor":"0xFFFFFFFF","fgrender":"0x0","align":"left","font":"num_wx","fontnum":11}""")
        }

        val iwfJson =
            """{"version":1,"clouddialversion":3,"preview":"preview.png","name":"$safeName","author":"OpenXtend","description":"ID206","deviceId":"ID206","bluetooth":false,"disturb":false,"battery":$showBattery,"environment":"Production","bkground":"bg.png","item":[${items.joinToString(",")}]}"""
        val fontJson = """{"item":[${fontItems.joinToString(",")}]}"""

        // Render preview thumbnail (sample 10:08)
        val previewFull = bgBmp.copy(Bitmap.Config.ARGB_8888, true)
        val pCanvas = Canvas(previewFull)
        pCanvas.drawText("10", previewHourPos.first, previewHourPos.second, labelPaint(previewTimeSize, primary, boldMono, 0.02f))
        pCanvas.drawText("08", previewMinPos.first, previewMinPos.second, labelPaint(previewTimeSize, secondary, boldMono, 0.02f))
        if (showSeconds) pCanvas.drawText("36", secX + secW.toFloat(), secY + secH - 3f, labelPaint(16f, primary, boldMono, 0.02f))
        if (showAmPm) pCanvas.drawText("AM", apmX + 14f, apmY + 12f, labelPaint(11f, primary, boldMono, 0.02f))
        if (showDate) {
            pCanvas.drawText("12/30", dateX + 24f, dateY + 13f, labelPaint(12f, secondary, boldMono, 0.02f))
            pCanvas.drawText("WED", weekX + 20f, weekY + 13f, labelPaint(12f, primary, boldMono, 0.03f))
        }
        if (showSteps) pCanvas.drawText("6842", stepX + 22f, stepY + 13f, labelPaint(12f, primary, boldMono, 0.02f))
        if (showHr) pCanvas.drawText("74", hrX + 14f, hrY + 13f, labelPaint(12f, heartRed, boldMono, 0.02f))
        if (showBattery) pCanvas.drawText("86%", batX + 24f, batY + 13f, labelPaint(12f, primary, boldMono, 0.02f))
        if (showWeather) pCanvas.drawText("24°", wxX + 18f, wxY + 13f, labelPaint(12f, secondary, boldMono, 0.02f))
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
        showWeather: Boolean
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
        val eyeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(primary, 65) }
        val eyeBase = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 158f, 0f, 190f, lightenColor(primary, 0.3f), darkenColor(primary, 0.1f), Shader.TileMode.CLAMP)
        }
        val pupilP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 12, 24) }
        val glintP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        for (ex in listOf(92f, 148f)) {
            canvas.drawCircle(ex, 174f, 19f, eyeGlow)
            canvas.drawOval(RectF(ex - 16f, 157f, ex + 16f, 191f), eyeBase)
            canvas.drawOval(RectF(ex - 7.5f, 160f, ex + 7.5f, 188f), pupilP)
            canvas.drawCircle(ex - 5f, 165f, 4.2f, glintP)
            canvas.drawCircle(ex + 5f, 178f, 2.0f, Paint(glintP).apply { alpha = 210 })
        }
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
        if (showWeather) drawSunIcon(canvas, 172f, 244f, secondary)
        if (showBattery) drawMiniBatteryFrame(canvas, 158f, 19f, primary)

        // Subtle label badge engraved under tray
        canvas.drawText(
            label,
            cx,
            274f,
            labelPaint(9.5f, withAlpha(primary, 200), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 0.24f)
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
    private fun renderColoredGlyphRaw(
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
