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
     * Renders a native **240×280** (boAt Xtend ID206) analog dial using the selected Watch Face
     * Studio colors & label, returning both `.iwf` and FastLZ level-2 `.iwf.lz`.
     */
    fun buildFromWatchFaceConfig(
        config: WatchFaceConfig,
        blockSize: Int = FastLz.DEFAULT_BLOCK_SIZE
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
