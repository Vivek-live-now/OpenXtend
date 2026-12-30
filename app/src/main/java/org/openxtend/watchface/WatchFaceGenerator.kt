package org.openxtend.watchface

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object WatchFaceGenerator {

    private val IWF_MAGIC = byteArrayOf('I'.code.toByte(), 'W'.code.toByte(), 'F'.code.toByte(), '1'.code.toByte())
    private const val IWF_FORMAT_VERSION = 1
    private const val IWF_FLAG_HAS_RGB565 = 0x0001
    private const val HEADER_SIZE_BYTES = 4 + 2 + 2 + 2 + 2 + 4 // magic + version + flags + w + h + metaLen
    private const val DEFAULT_DIM = 240

    /**
     * Renders a crisp, high-contrast OLED watch face preview bitmap.
     */
    fun renderPreviewBitmap(
        config: WatchFaceConfig,
        steps: Int = 6842,
        heartRate: Int = 74,
        batteryPercent: Int = 86,
        tempC: Int = 27,
        customPhoto: Bitmap? = null,
        animFrame: Int = 0
    ): Bitmap {
        val size = config.sizePx.coerceAtLeast(64)
        val s = size / DEFAULT_DIM.toFloat()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val primary = parseColorSafe(config.primaryColorHex, Color.rgb(0, 229, 255))
        val secondary = parseColorSafe(config.secondaryColorHex, Color.rgb(240, 244, 248))
        val bgTop = parseColorSafe(config.bgTopHex, Color.rgb(6, 10, 16))
        val bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK)
        val muted = Color.rgb(139, 148, 158)
        val surfaceTint = Color.argb(145, 20, 25, 34)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                bgTop, bgBottom,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        val cal = Calendar.getInstance()
        val hour24 = cal.get(Calendar.HOUR_OF_DAY)
        val hour12 = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)
        val amPm = if (hour24 < 12) "AM" else "PM"
        val hourText = String.format(Locale.US, "%02d", if (config.is24Hour) hour24 else hour12)
        val minText = String.format(Locale.US, "%02d", minute)
        val secText = String.format(Locale.US, "%02d", second)
        val dateText = SimpleDateFormat("EEE dd MMM", Locale.US).format(cal.time).uppercase(Locale.US)
        val shortDate = SimpleDateFormat("dd MMM", Locale.US).format(cal.time).uppercase(Locale.US)

        val safeBattery = batteryPercent.coerceIn(0, 100)
        val safeSteps = steps.coerceAtLeast(0)
        val safeHr = heartRate.coerceAtLeast(0)
        val label = config.customLabel.trim().take(16).uppercase(Locale.US)

        when (config.style) {
            WatchFaceStyle.DIGITAL_STACKED -> drawDigitalStacked(
                canvas, size, s, config, primary, secondary, muted, surfaceTint,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC
            )

            WatchFaceStyle.DIGITAL_CENTER -> drawDigitalCenter(
                canvas, size, s, config, primary, secondary, muted, surfaceTint,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC
            )

            WatchFaceStyle.ANALOG_CLASSIC -> drawAnalogClassic(
                canvas, size, s, config, primary, secondary, muted, surfaceTint,
                hour24, minute, second, shortDate, label,
                safeSteps, safeHr, safeBattery, tempC
            )

            WatchFaceStyle.DESIGNER_SHOWCASE -> drawDesignerShowcase(
                canvas, size, s, config, primary, secondary, muted, surfaceTint,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC, animFrame
            )

            WatchFaceStyle.SAIYAN_AURA -> drawSaiyanAura(
                canvas, size, s, config, primary, secondary,
                hourText, minText, secText, amPm, shortDate, label,
                safeSteps, safeHr, safeBattery, tempC, animFrame
            )

            WatchFaceStyle.KAWAII_BEAM -> drawKawaiiBeam(
                canvas, size, s, config, primary, secondary,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC
            )

            WatchFaceStyle.PHOTO_WALLPAPER -> drawPhotoWallpaper(
                canvas, size, s, config, primary, secondary,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC, customPhoto
            )

            WatchFaceStyle.HUD_TACTICAL -> drawHudTactical(
                canvas, size, s, config, primary, secondary, muted, surfaceTint,
                hourText, minText, secText, amPm, dateText, label,
                safeSteps, safeHr, safeBattery, tempC
            )
        }

        return bitmap
    }

    private fun drawDigitalStacked(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        muted: Int,
        surfaceTint: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int
    ) {
        val cx = size / 2f
        // Subtle outer accent frame
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * s
            color = withAlpha(primary, 65)
        }
        canvas.drawRoundRect(
            RectF(6f * s, 6f * s, size - 6f * s, size - 6f * s),
            26f * s, 26f * s, framePaint
        )

        // Subtle side step progress arc / rail on left
        if (WatchFaceWidget.STEPS in config.enabledWidgets) {
            val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f * s
                strokeCap = Paint.Cap.ROUND
                color = withAlpha(primary, 45)
            }
            canvas.drawLine(14f * s, 58f * s, 14f * s, 178f * s, railPaint)
            val fillFrac = (steps / 10000f).coerceIn(0.05f, 1f)
            val fillPaint = Paint(railPaint).apply { color = primary }
            val topY = 178f * s - (120f * s * fillFrac)
            canvas.drawLine(14f * s, topY, 14f * s, 178f * s, fillPaint)
        }

        // Top bar: Date & Battery
        val topY = 29f * s
        val smallPaint = textPaint(11f * s, muted, Typeface.MONOSPACE, true)
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            smallPaint.textAlign = Paint.Align.LEFT
            smallPaint.color = secondary
            canvas.drawText(dateText, 24f * s, topY, smallPaint)
        } else if (label.isNotEmpty()) {
            smallPaint.textAlign = Paint.Align.LEFT
            smallPaint.color = withAlpha(primary, 200)
            canvas.drawText(label, 24f * s, topY, smallPaint)
        }

        if (WatchFaceWidget.BATTERY in config.enabledWidgets) {
            drawBatteryBadge(canvas, size - 24f * s, topY, s, battery, primary, secondary)
        }

        // Stacked Hour / Minute
        val hourPaint = textPaint(76f * s, primary, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), true).apply {
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.04f
        }
        val minPaint = textPaint(76f * s, secondary, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), true).apply {
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.04f
        }
        canvas.drawText(hourText, cx - (4f * s), 106f * s, hourPaint)
        canvas.drawText(minText, cx - (4f * s), 172f * s, minPaint)

        // Accent divider pill between HH and MM
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(primary, 130)
        }
        canvas.drawRoundRect(
            RectF(cx - 34f * s, 113f * s, cx + 26f * s, 115.5f * s),
            2f * s, 2f * s, divPaint
        )

        // Seconds / AM-PM side badges
        val badgePaint = textPaint(13f * s, primary, Typeface.MONOSPACE, true).apply {
            textAlign = Paint.Align.RIGHT
        }
        if (config.showSeconds) {
            val pillRect = RectF(size - 50f * s, 136f * s, size - 16f * s, 158f * s)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceTint }
            val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f * s
                color = withAlpha(primary, 140)
            }
            canvas.drawRoundRect(pillRect, 6f * s, 6f * s, pillBg)
            canvas.drawRoundRect(pillRect, 6f * s, 6f * s, pillStroke)
            badgePaint.textAlign = Paint.Align.CENTER
            canvas.drawText(secText, pillRect.centerX(), pillRect.centerY() + 4.5f * s, badgePaint)
        }
        if (!config.is24Hour) {
            val amPmPaint = textPaint(10f * s, muted, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(amPm, size - 33f * s, 98f * s, amPmPaint)
        }

        // Bottom telemetry row
        val bottomWidgets = buildList {
            if (WatchFaceWidget.STEPS in config.enabledWidgets) add("STP ${formatCompactSteps(steps)}")
            if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) add("♥ $heartRate")
            if (WatchFaceWidget.WEATHER in config.enabledWidgets) add("${tempC}°C")
        }
        if (bottomWidgets.isNotEmpty()) {
            val rowPaint = textPaint(10.5f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
            }
            val joined = bottomWidgets.joinToString("  •  ")
            canvas.drawText(joined, cx, 200f * s, rowPaint)
        }

        // Custom label
        if (label.isNotEmpty()) {
            val lblPaint = textPaint(9.5f * s, withAlpha(primary, 195), Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.18f
            }
            canvas.drawText(label, cx, 222f * s, lblPaint)
        }
    }

    private fun drawDigitalCenter(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        muted: Int,
        surfaceTint: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int
    ) {
        val cx = size / 2f
        val cy = size / 2f

        // Concentric OLED glow rings
        val outerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * s
            color = withAlpha(primary, 55)
        }
        canvas.drawCircle(cx, cy, 108f * s, outerRing)

        // Battery sweep arc on outer ring
        if (WatchFaceWidget.BATTERY in config.enabledWidgets) {
            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f * s
                strokeCap = Paint.Cap.ROUND
                color = primary
            }
            val oval = RectF(cx - 108f * s, cy - 108f * s, cx + 108f * s, cy + 108f * s)
            canvas.drawArc(oval, -90f, 360f * (battery / 100f), false, arcPaint)
        }

        // Top custom label
        if (label.isNotEmpty()) {
            val lblPaint = textPaint(10f * s, withAlpha(primary, 210), Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.2f
            }
            canvas.drawText(label, cx, 50f * s, lblPaint)
        }

        // Date
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            val datePaint = textPaint(12f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.08f
            }
            canvas.drawText(dateText, cx, 74f * s, datePaint)
        }

        // Centered HH:MM
        val timeText = "$hourText:$minText"
        val timePaint = textPaint(58f * s, primary, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), true).apply {
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(timeText, cx, cy + 16f * s, timePaint)

        // Subtle seconds or AM/PM under time
        val subLine = buildList {
            if (config.showSeconds) add(":$secText")
            if (!config.is24Hour) add(amPm)
        }.joinToString(" ")
        if (subLine.isNotEmpty()) {
            val secPaint = textPaint(14f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.12f
            }
            canvas.drawText(subLine, cx, cy + 38f * s, secPaint)
        }

        // Bottom metric chips
        val metrics = buildList {
            if (WatchFaceWidget.STEPS in config.enabledWidgets) add("${formatCompactSteps(steps)} STP")
            if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) add("♥ $heartRate")
            if (WatchFaceWidget.WEATHER in config.enabledWidgets) add("${tempC}°C")
            if (WatchFaceWidget.BATTERY in config.enabledWidgets) add("$battery%")
        }
        if (metrics.isNotEmpty()) {
            val pillRect = RectF(28f * s, 174f * s, size - 28f * s, 198f * s)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceTint }
            canvas.drawRoundRect(pillRect, 12f * s, 12f * s, pillBg)

            val metricPaint = textPaint(10f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(metrics.take(3).joinToString("  ·  "), cx, 190f * s, metricPaint)
            if (metrics.size > 3) {
                val extraPaint = textPaint(9.5f * s, muted, Typeface.MONOSPACE, true).apply {
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(metrics[3], cx, 212f * s, extraPaint)
            }
        }
    }

    private fun drawAnalogClassic(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        muted: Int,
        surfaceTint: Int,
        hour24: Int,
        minute: Int,
        second: Int,
        shortDate: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int
    ) {
        val cx = size / 2f
        val cy = size / 2f
        val radius = 104f * s

        // Outer dial ring
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * s
            color = withAlpha(primary, 90)
        }
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // 60 minute ticks + 12 major hour ticks
        val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(muted, 130)
            strokeWidth = 1.2f * s
            strokeCap = Paint.Cap.ROUND
        }
        val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primary
            strokeWidth = 2.8f * s
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 60) {
            val angle = Math.toRadians(i * 6.0 - 90.0)
            val isMajor = i % 5 == 0
            val isQuarter = i % 15 == 0
            val innerR = when {
                isQuarter -> radius - 14f * s
                isMajor -> radius - 10f * s
                else -> radius - 5f * s
            }
            val outerR = radius - 1.5f * s
            val paint = if (isMajor) majorTickPaint.apply {
                color = if (isQuarter) secondary else primary
                strokeWidth = if (isQuarter) 3.2f * s else 2.4f * s
            } else minorTickPaint
            canvas.drawLine(
                (cx + cos(angle) * innerR).toFloat(),
                (cy + sin(angle) * innerR).toFloat(),
                (cx + cos(angle) * outerR).toFloat(),
                (cy + sin(angle) * outerR).toFloat(),
                paint
            )
        }

        // Subtle label below 12 o'clock
        if (label.isNotEmpty()) {
            val lblPaint = textPaint(9.5f * s, withAlpha(secondary, 220), Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.2f
            }
            canvas.drawText(label, cx, cy - 46f * s, lblPaint)
        }

        // Date pill near 3 o'clock
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            val rect = RectF(cx + 26f * s, cy - 11f * s, cx + 80f * s, cy + 11f * s)
            canvas.drawRoundRect(rect, 4f * s, 4f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceTint })
            canvas.drawRoundRect(
                rect, 4f * s, 4f * s,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1f * s
                    color = withAlpha(secondary, 120)
                }
            )
            val datePaint = textPaint(9f * s, primary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(shortDate, rect.centerX(), rect.centerY() + 3.2f * s, datePaint)
        }

        // Sub-readout above 6 o'clock for battery/steps/HR/weather
        val subItems = buildList {
            if (WatchFaceWidget.BATTERY in config.enabledWidgets) add("$battery%")
            if (WatchFaceWidget.STEPS in config.enabledWidgets) add(formatCompactSteps(steps))
            if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) add("♥$heartRate")
            if (WatchFaceWidget.WEATHER in config.enabledWidgets) add("${tempC}°")
        }
        if (subItems.isNotEmpty()) {
            val subPaint = textPaint(9.5f * s, muted, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(subItems.joinToString(" · "), cx, cy + 56f * s, subPaint)
        }

        // Hands
        val hourAngle = ((hour24 % 12) + minute / 60.0) * 30.0 - 90.0
        val minAngle = (minute + second / 60.0) * 6.0 - 90.0
        val secAngle = second * 6.0 - 90.0

        drawHand(canvas, cx, cy, hourAngle, 52f * s, 6f * s, primary)
        drawHand(canvas, cx, cy, minAngle, 76f * s, 3.8f * s, primary)

        // Subtle inner cutout line on hour/min hands for precision feel
        drawHand(canvas, cx, cy, hourAngle, 44f * s, 1.5f * s, Color.BLACK)
        drawHand(canvas, cx, cy, minAngle, 66f * s, 1.0f * s, Color.BLACK)

        if (config.showSeconds) {
            val rad = secAngle * PI / 180.0
            val tailX = (cx - cos(rad) * 18f * s).toFloat()
            val tailY = (cy - sin(rad) * 18f * s).toFloat()
            val tipX = (cx + cos(rad) * 86f * s).toFloat()
            val tipY = (cy + sin(rad) * 86f * s).toFloat()
            val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = secondary
                strokeWidth = 1.8f * s
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(tailX, tailY, tipX, tipY, secPaint)
        }

        // Center cap
        canvas.drawCircle(cx, cy, 5.5f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary })
        canvas.drawCircle(cx, cy, 2.5f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
    }

    private fun drawHudTactical(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        muted: Int,
        surfaceTint: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int
    ) {
        val cx = size / 2f

        // Faint tactical grid
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(primary, 20)
            strokeWidth = 1f
        }
        val stepPx = (24f * s).toInt().coerceAtLeast(10)
        var x = stepPx
        while (x < size) {
            canvas.drawLine(x.toFloat(), 0f, x.toFloat(), size.toFloat(), gridPaint)
            x += stepPx
        }
        var y = stepPx
        while (y < size) {
            canvas.drawLine(0f, y.toFloat(), size.toFloat(), y.toFloat(), gridPaint)
            y += stepPx
        }

        // Corner brackets
        val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primary
            strokeWidth = 2.4f * s
            strokeCap = Paint.Cap.SQUARE
        }
        val pad = 10f * s
        val len = 18f * s
        // Top-left
        canvas.drawLine(pad, pad, pad + len, pad, bracketPaint)
        canvas.drawLine(pad, pad, pad, pad + len, bracketPaint)
        // Top-right
        canvas.drawLine(size - pad - len, pad, size - pad, pad, bracketPaint)
        canvas.drawLine(size - pad, pad, size - pad, pad + len, bracketPaint)
        // Bottom-left
        canvas.drawLine(pad, size - pad, pad + len, size - pad, bracketPaint)
        canvas.drawLine(pad, size - pad - len, pad, size - pad, bracketPaint)
        // Bottom-right
        canvas.drawLine(size - pad - len, size - pad, size - pad, size - pad, bracketPaint)
        canvas.drawLine(size - pad, size - pad - len, size - pad, size - pad, bracketPaint)

        // Top HUD header
        val headerPaint = textPaint(10f * s, primary, Typeface.MONOSPACE, true).apply {
            textAlign = Paint.Align.LEFT
            letterSpacing = 0.14f
        }
        canvas.drawText(label.ifEmpty { "HUD // 240" }, 20f * s, 30f * s, headerPaint)
        if (WatchFaceWidget.BATTERY in config.enabledWidgets) {
            drawBatteryBadge(canvas, size - 20f * s, 30f * s, s, battery, primary, secondary)
        }

        // Separator line
        val sepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(primary, 95)
            strokeWidth = 1.2f * s
        }
        canvas.drawLine(20f * s, 40f * s, size - 20f * s, 40f * s, sepPaint)

        // Date row
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            val datePaint = textPaint(11f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(dateText, 20f * s, 60f * s, datePaint)
        }
        if (!config.is24Hour) {
            val amPaint = textPaint(10.5f * s, muted, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText(amPm, size - 20f * s, 60f * s, amPaint)
        }

        // Main time block
        val timeBox = RectF(16f * s, 70f * s, size - 16f * s, 144f * s)
        canvas.drawRoundRect(timeBox, 8f * s, 8f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceTint })
        canvas.drawRoundRect(
            timeBox, 8f * s, 8f * s,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f * s
                color = withAlpha(primary, 120)
            }
        )

        val timePaint = textPaint(
            if (config.showSeconds) 46f * s else 56f * s,
            primary,
            Typeface.create(Typeface.MONOSPACE, Typeface.BOLD),
            true
        ).apply {
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText("$hourText:$minText", 26f * s, 123f * s, timePaint)

        if (config.showSeconds) {
            val secPaint = textPaint(22f * s, secondary, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText(secText, size - 26f * s, 122f * s, secPaint)
        }

        // Bottom 2x2 telemetry tiles
        val tiles = buildList {
            if (WatchFaceWidget.STEPS in config.enabledWidgets) add("STEPS" to String.format(Locale.US, "%,d", steps))
            if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) add("BPM" to "$heartRate")
            if (WatchFaceWidget.WEATHER in config.enabledWidgets) add("TEMP" to "${tempC}°C")
            if (WatchFaceWidget.BATTERY in config.enabledWidgets) add("POWER" to "$battery%")
        }.take(4)

        val tileTop = 156f * s
        val tileH = 30f * s
        val gap = 8f * s
        val tileW = (size - 32f * s - gap) / 2f
        tiles.forEachIndexed { idx, (k, v) ->
            val col = idx % 2
            val row = idx / 2
            val left = 16f * s + col * (tileW + gap)
            val top = tileTop + row * (tileH + gap)
            val rect = RectF(left, top, left + tileW, top + tileH)
            canvas.drawRoundRect(rect, 5f * s, 5f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceTint })
            canvas.drawRoundRect(
                rect, 5f * s, 5f * s,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1f * s
                    color = withAlpha(if (idx == 0) primary else secondary, 95)
                }
            )
            val kPaint = textPaint(8.5f * s, muted, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.LEFT
            }
            val vPaint = textPaint(12f * s, if (idx == 0) primary else Color.WHITE, Typeface.MONOSPACE, true).apply {
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText(k, left + 7f * s, top + 19f * s, kPaint)
            canvas.drawText(v, rect.right - 7f * s, top + 19.5f * s, vPaint)
        }

        // Tiny progress rail at bottom edge
        if (WatchFaceWidget.STEPS in config.enabledWidgets) {
            val railY = size - 13f * s
            canvas.drawLine(
                20f * s, railY, size - 20f * s, railY,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(primary, 55); strokeWidth = 2.5f * s }
            )
            val frac = (steps / 10000f).coerceIn(0.05f, 1f)
            val endX = 20f * s + (size - 40f * s) * frac
            canvas.drawLine(
                20f * s, railY, endX, railY,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primary; strokeWidth = 2.5f * s }
            )
        }
        // Keep center reference clear
        @Suppress("UNUSED_VARIABLE")
        val unused = cx
    }

    private fun drawDesignerShowcase(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        muted: Int,
        surfaceTint: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int,
        animFrame: Int = 0
    ) {
        val showCal = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showWx = !showCal && WatchFaceWidget.WEATHER in config.enabledWidgets
        val showDist = !showCal && !showWx && WatchFaceWidget.DISTANCE in config.enabledWidgets
        // Shared illustrated artwork matching the native 240x280 bg.png 1:1
        val art = Bitmap.createBitmap(NativeIwfBuilder.ID206_WIDTH, NativeIwfBuilder.ID206_HEIGHT, Bitmap.Config.ARGB_8888)
        val artCanvas = Canvas(art)
        NativeIwfBuilder.drawNekoPeekArtwork(
            canvas = artCanvas,
            width = NativeIwfBuilder.ID206_WIDTH,
            height = NativeIwfBuilder.ID206_HEIGHT,
            primary = primary,
            secondary = secondary,
            bgTop = parseColorSafe(config.bgTopHex, Color.rgb(30, 16, 40)),
            bgBottom = parseColorSafe(config.bgBottomHex, Color.rgb(7, 4, 14)),
            label = label.ifBlank { "NEKO" },
            showSteps = WatchFaceWidget.STEPS in config.enabledWidgets,
            showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets,
            showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets,
            showWeather = showWx,
            showCalories = showCal,
            showDistance = showDist,
            animFrame = if (config.animateArtwork) animFrame else 0
        )
        canvas.drawBitmap(art, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), null)
        art.recycle()

        val sx = size / NativeIwfBuilder.ID206_WIDTH.toFloat()
        val sy = size / NativeIwfBuilder.ID206_HEIGHT.toFloat()
        val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

        // Overlay sample live time + widgets matching NativeIwfBuilder coordinates
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            canvas.drawText(
                dateText.take(10),
                18f * sx,
                29f * sy,
                textPaint(10f * s, Color.rgb(255, 243, 210), bold, true).apply { textAlign = Paint.Align.LEFT }
            )
        }
        if (WatchFaceWidget.BATTERY in config.enabledWidgets) {
            canvas.drawText(
                "$battery%",
                214f * sx,
                29f * sy,
                textPaint(10f * s, primary, bold, true).apply { textAlign = Paint.Align.RIGHT }
            )
        }
        // 3D glowing time digits
        val hourP = textPaint(44f * s, primary, bold, true).apply {
            textAlign = Paint.Align.RIGHT
            setShadowLayer(4f * s, 1.5f * s, 2.5f * s, Color.rgb(20, 8, 12))
        }
        val minP = textPaint(44f * s, secondary, bold, true).apply {
            textAlign = Paint.Align.LEFT
            setShadowLayer(4f * s, 1.5f * s, 2.5f * s, Color.rgb(20, 8, 12))
        }
        canvas.drawText(hourText, 95f * sx, 95f * sy, hourP)
        canvas.drawText(minText, 108f * sx, 95f * sy, minP)
        if (config.showSeconds) {
            canvas.drawText(
                secText,
                206f * sx,
                92f * sy,
                textPaint(15f * s, primary, bold, true).apply { textAlign = Paint.Align.CENTER }
            )
        }
        if (!config.is24Hour) {
            canvas.drawText(
                amPm,
                206f * sx,
                64f * sy,
                textPaint(10f * s, Color.rgb(255, 236, 179), bold, true).apply { textAlign = Paint.Align.CENTER }
            )
        }
        // Telemetry strip above wooden plank
        val stripP = textPaint(11f * s, Color.rgb(255, 248, 225), bold, true).apply {
            textAlign = Paint.Align.LEFT
        }
        if (WatchFaceWidget.STEPS in config.enabledWidgets) {
            canvas.drawText(steps.toString(), 40f * sx, 250f * sy, stripP)
        }
        if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) {
            canvas.drawText(heartRate.toString(), 116f * sx, 250f * sy, stripP)
        }
        when {
            showCal -> canvas.drawText("${(steps * 0.04f).toInt()}", 188f * sx, 250f * sy, stripP)
            showWx -> canvas.drawText("${tempC}°", 190f * sx, 250f * sy, stripP)
            showDist -> canvas.drawText(String.format(Locale.US, "%.1f", steps * 0.0007f), 186f * sx, 250f * sy, stripP)
        }
        @Suppress("UNUSED_VARIABLE")
        val unusedMuted = muted
        @Suppress("UNUSED_VARIABLE")
        val unusedSurf = surfaceTint
    }

    private fun drawPhotoWallpaper(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int,
        customPhoto: Bitmap?
    ) {
        val showCal = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showWx = !showCal && WatchFaceWidget.WEATHER in config.enabledWidgets
        val showDist = !showCal && !showWx && WatchFaceWidget.DISTANCE in config.enabledWidgets
        val art = Bitmap.createBitmap(NativeIwfBuilder.ID206_WIDTH, NativeIwfBuilder.ID206_HEIGHT, Bitmap.Config.ARGB_8888)
        val artCanvas = Canvas(art)
        NativeIwfBuilder.drawPhotoWallpaperArtwork(
            canvas = artCanvas,
            width = NativeIwfBuilder.ID206_WIDTH,
            height = NativeIwfBuilder.ID206_HEIGHT,
            primary = primary,
            secondary = secondary,
            bgTop = parseColorSafe(config.bgTopHex, Color.rgb(16, 32, 58)),
            bgBottom = parseColorSafe(config.bgBottomHex, Color.rgb(7, 9, 18)),
            label = label.ifBlank { "MOMENT" },
            customPhoto = customPhoto,
            photoPosition = config.photoPosition,
            showSteps = WatchFaceWidget.STEPS in config.enabledWidgets,
            showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets,
            showBattery = WatchFaceWidget.BATTERY in config.enabledWidgets,
            showWeather = showWx,
            showCalories = showCal,
            showDistance = showDist
        )
        canvas.drawBitmap(art, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), null)
        art.recycle()

        val sx = size / NativeIwfBuilder.ID206_WIDTH.toFloat()
        val sy = size / NativeIwfBuilder.ID206_HEIGHT.toFloat()
        val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val pillTop = when (config.photoPosition) {
            1 -> 98f
            2 -> 154f
            else -> 40f
        }

        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            canvas.drawText(
                dateText.take(10),
                18f * sx,
                29f * sy,
                textPaint(10f * s, Color.rgb(245, 248, 255), bold, true).apply { textAlign = Paint.Align.LEFT }
            )
        }
        if (WatchFaceWidget.BATTERY in config.enabledWidgets) {
            canvas.drawText(
                "$battery%",
                214f * sx,
                29f * sy,
                textPaint(10f * s, primary, bold, true).apply { textAlign = Paint.Align.RIGHT }
            )
        }
        val hourP = textPaint(44f * s, primary, bold, true).apply {
            textAlign = Paint.Align.RIGHT
            setShadowLayer(4f * s, 1.5f * s, 2.5f * s, Color.rgb(8, 10, 18))
        }
        val minP = textPaint(44f * s, secondary, bold, true).apply {
            textAlign = Paint.Align.LEFT
            setShadowLayer(4f * s, 1.5f * s, 2.5f * s, Color.rgb(8, 10, 18))
        }
        canvas.drawText(hourText, 97f * sx, (pillTop + 53f) * sy, hourP)
        canvas.drawText(minText, 110f * sx, (pillTop + 53f) * sy, minP)
        if (config.showSeconds) {
            canvas.drawText(
                secText,
                206f * sx,
                (pillTop + 50f) * sy,
                textPaint(15f * s, primary, bold, true).apply { textAlign = Paint.Align.CENTER }
            )
        }
        if (!config.is24Hour) {
            canvas.drawText(
                amPm,
                206f * sx,
                (pillTop + 23f) * sy,
                textPaint(10f * s, Color.rgb(235, 245, 255), bold, true).apply { textAlign = Paint.Align.CENTER }
            )
        }
        val stripP = textPaint(11f * s, Color.rgb(245, 250, 255), bold, true).apply {
            textAlign = Paint.Align.LEFT
        }
        if (WatchFaceWidget.STEPS in config.enabledWidgets) {
            canvas.drawText(steps.toString(), 38f * sx, 251f * sy, stripP)
        }
        if (WatchFaceWidget.HEART_RATE in config.enabledWidgets) {
            canvas.drawText(heartRate.toString(), 114f * sx, 251f * sy, stripP)
        }
        when {
            showCal -> canvas.drawText("${(steps * 0.04f).toInt()}", 186f * sx, 251f * sy, stripP)
            showWx -> canvas.drawText("${tempC}°", 188f * sx, 251f * sy, stripP)
            showDist -> canvas.drawText(String.format(Locale.US, "%.1f", steps * 0.0007f), 184f * sx, 251f * sy, stripP)
        }
    }

    private fun drawSaiyanAura(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        shortDate: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int,
        animFrame: Int
    ) {
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets
        val showBat = WatchFaceWidget.BATTERY in config.enabledWidgets
        val showWx = WatchFaceWidget.WEATHER in config.enabledWidgets
        val showCal = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showDist = WatchFaceWidget.DISTANCE in config.enabledWidgets

        val art = Bitmap.createBitmap(NativeIwfBuilder.ID206_WIDTH, NativeIwfBuilder.ID206_HEIGHT, Bitmap.Config.ARGB_8888)
        val artCanvas = Canvas(art)
        NativeIwfBuilder.drawSaiyanAuraArtwork(
            canvas = artCanvas,
            width = NativeIwfBuilder.ID206_WIDTH,
            height = NativeIwfBuilder.ID206_HEIGHT,
            primary = primary,
            secondary = secondary,
            bgTop = parseColorSafe(config.bgTopHex, Color.rgb(4, 15, 5)),
            bgBottom = parseColorSafe(config.bgBottomHex, Color.BLACK),
            label = label.ifBlank { "Z POWER" },
            showSteps = showSteps,
            showHr = showHr,
            showBattery = showBat,
            showWeather = showWx,
            showCalories = showCal,
            showDistance = showDist,
            animFrame = if (config.animateArtwork) animFrame else 1
        )
        canvas.drawBitmap(art, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), null)
        art.recycle()

        val sx = size / NativeIwfBuilder.ID206_WIDTH.toFloat()
        val sy = size / NativeIwfBuilder.ID206_HEIGHT.toFloat()
        val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

        if (showBat) {
            canvas.drawText("$battery%", 33f * sx, 34f * sy, textPaint(10f * s, primary, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (showWx) {
            canvas.drawText("${tempC}°", 122f * sx, 16f * sy, textPaint(10.5f * s, Color.WHITE, bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            canvas.drawText(shortDate.take(10), 116f * sx, 61f * sy, textPaint(10.5f * s, Color.rgb(0, 229, 255), bold, true).apply { textAlign = Paint.Align.CENTER })
        }

        val timeP = textPaint(46f * s, primary, bold, true).apply {
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f * s, 1.5f * s, 2f * s, Color.BLACK)
        }
        canvas.drawText(hourText, 86f * sx, 118f * sy, timeP)
        canvas.drawText(minText, 86f * sx, 186f * sy, textPaint(46f * s, secondary, bold, true).apply {
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f * s, 1.5f * s, 2f * s, Color.BLACK)
        })
        if (!config.is24Hour) {
            canvas.drawText(amPm, 22f * sx, 125f * sy, textPaint(10f * s, primary, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (config.showSeconds) {
            canvas.drawText(secText, 22f * sx, 154f * sy, textPaint(14f * s, primary, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (showHr) {
            canvas.drawText(heartRate.toString(), 28f * sx, 258f * sy, textPaint(11f * s, Color.WHITE, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (showCal) {
            canvas.drawText("${(steps * 0.04f).toInt()}", 82f * sx, 261f * sy, textPaint(11f * s, Color.rgb(255, 198, 92), bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showSteps) {
            canvas.drawText(steps.toString(), 150f * sx, 239f * sy, textPaint(11f * s, primary, bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showDist) {
            canvas.drawText(String.format(Locale.US, "%.2f", steps * 0.0007f), 150f * sx, 260f * sy, textPaint(10.5f * s, Color.rgb(100, 232, 255), bold, true).apply { textAlign = Paint.Align.LEFT })
        }
    }

    private fun drawKawaiiBeam(
        canvas: Canvas,
        size: Int,
        s: Float,
        config: WatchFaceConfig,
        primary: Int,
        secondary: Int,
        hourText: String,
        minText: String,
        secText: String,
        amPm: String,
        dateText: String,
        label: String,
        steps: Int,
        heartRate: Int,
        battery: Int,
        tempC: Int
    ) {
        val showSteps = WatchFaceWidget.STEPS in config.enabledWidgets
        val showHr = WatchFaceWidget.HEART_RATE in config.enabledWidgets
        val showBat = WatchFaceWidget.BATTERY in config.enabledWidgets
        val showWx = WatchFaceWidget.WEATHER in config.enabledWidgets
        val showCal = WatchFaceWidget.CALORIES in config.enabledWidgets
        val showDist = WatchFaceWidget.DISTANCE in config.enabledWidgets

        val art = Bitmap.createBitmap(NativeIwfBuilder.ID206_WIDTH, NativeIwfBuilder.ID206_HEIGHT, Bitmap.Config.ARGB_8888)
        val artCanvas = Canvas(art)
        NativeIwfBuilder.drawKawaiiBeamArtwork(
            canvas = artCanvas,
            width = NativeIwfBuilder.ID206_WIDTH,
            height = NativeIwfBuilder.ID206_HEIGHT,
            primary = primary,
            secondary = secondary,
            bgTop = parseColorSafe(config.bgTopHex, Color.rgb(13, 14, 20)),
            bgBottom = parseColorSafe(config.bgBottomHex, Color.rgb(4, 5, 8)),
            label = label.ifBlank { "MOCHI" },
            showSteps = showSteps,
            showHr = showHr,
            showBattery = showBat,
            showWeather = showWx,
            showCalories = showCal,
            showDistance = showDist
        )
        canvas.drawBitmap(art, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), null)
        art.recycle()

        val sx = size / NativeIwfBuilder.ID206_WIDTH.toFloat()
        val sy = size / NativeIwfBuilder.ID206_HEIGHT.toFloat()
        val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val darkInk = Color.rgb(34, 14, 26)

        if (showSteps) {
            canvas.drawText(steps.toString(), 34f * sx, 25f * sy, textPaint(10.5f * s, Color.WHITE, bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showHr) {
            canvas.drawText(heartRate.toString(), 34f * sx, 51f * sy, textPaint(10.5f * s, Color.rgb(255, 130, 158), bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showWx) {
            canvas.drawText("${tempC}°", 34f * sx, 77f * sy, textPaint(10.5f * s, Color.WHITE, bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showBat) {
            canvas.drawText("$battery%", 142f * sx, 25f * sy, textPaint(10.5f * s, Color.WHITE, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (WatchFaceWidget.DATE in config.enabledWidgets) {
            canvas.drawText(dateText.take(10), 124f * sx, 87f * sy, textPaint(10.5f * s, darkInk, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        val dPaint = textPaint(44f * s, darkInk, bold, true)
        canvas.drawText(hourText, 88f * sx, 143f * sy, dPaint.apply { textAlign = Paint.Align.CENTER })
        canvas.drawText(minText, 172f * sx, 143f * sy, dPaint.apply { textAlign = Paint.Align.CENTER })
        if (!config.is24Hour) {
            canvas.drawText(amPm, 210f * sx, 111f * sy, textPaint(9.5f * s, darkInk, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (config.showSeconds) {
            canvas.drawText(secText, 210f * sx, 138f * sy, textPaint(13f * s, darkInk, bold, true).apply { textAlign = Paint.Align.CENTER })
        }
        if (showCal) {
            canvas.drawText("${(steps * 0.04f).toInt()}", 28f * sx, 260f * sy, textPaint(10.5f * s, Color.rgb(255, 178, 96), bold, true).apply { textAlign = Paint.Align.LEFT })
        }
        if (showDist) {
            canvas.drawText(String.format(Locale.US, "%.1f", steps * 0.0007f), 184f * sx, 260f * sy, textPaint(10.5f * s, Color.rgb(120, 232, 255), bold, true).apply { textAlign = Paint.Align.LEFT })
        }
    }

    private fun drawHand(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDeg: Double,
        length: Float,
        width: Float,
        color: Int
    ) {
        val rad = angleDeg * PI / 180.0
        val endX = (cx + cos(rad) * length).toFloat()
        val endY = (cy + sin(rad) * length).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx, cy, endX, endY, paint)
    }

    private fun drawBatteryBadge(
        canvas: Canvas,
        rightX: Float,
        baselineY: Float,
        s: Float,
        percent: Int,
        primary: Int,
        secondary: Int
    ) {
        val txt = "$percent%"
        val paint = textPaint(10f * s, secondary, Typeface.MONOSPACE, true).apply {
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(txt, rightX - 20f * s, baselineY, paint)
        val iconLeft = rightX - 17f * s
        val iconTop = baselineY - 8.5f * s
        val iconRect = RectF(iconLeft, iconTop, iconLeft + 15f * s, iconTop + 8.5f * s)
        canvas.drawRoundRect(
            iconRect, 2f * s, 2f * s,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f * s
                color = secondary
            }
        )
        canvas.drawRect(
            iconRect.right, iconTop + 2.5f * s,
            iconRect.right + 1.8f * s, iconTop + 6f * s,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondary }
        )
        val fillColor = when {
            percent <= 20 -> Color.rgb(255, 82, 82)
            percent <= 45 -> Color.rgb(255, 179, 0)
            else -> primary
        }
        val fillW = (11.5f * s) * (percent / 100f)
        canvas.drawRect(
            iconLeft + 1.7f * s, iconTop + 1.7f * s,
            iconLeft + 1.7f * s + fillW, iconRect.bottom - 1.7f * s,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        )
    }

    private fun textPaint(sizePx: Float, color: Int, typeface: Typeface, bold: Boolean): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.textSize = sizePx
            this.typeface = if (bold) Typeface.create(typeface, Typeface.BOLD) else typeface
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try {
            val cleaned = hex.trim().let { if (it.startsWith("#")) it else "#$it" }
            Color.parseColor(cleaned)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun formatCompactSteps(steps: Int): String {
        return if (steps >= 1000) {
            val k = steps / 1000f
            String.format(Locale.US, "%.1fk", k)
        } else {
            steps.toString()
        }
    }

    /**
     * Converts an Android Bitmap to little-endian RGB565 bytes (width * height * 2 bytes).
     */
    fun bitmapToRgb565(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val out = ByteArray(pixels.size * 2)
        var offset = 0
        for (argb in pixels) {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            val rgb565 = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or (b shr 3)
            out[offset++] = (rgb565 and 0xFF).toByte()
            out[offset++] = ((rgb565 shr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Computes standard IEEE 802.3 CRC32 checksum (pure JVM).
     */
    fun computeCrc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    /**
     * Builds a self-contained .iwf watch face container:
     * - 4 bytes magic: "IWF1"
     * - 2 bytes uint16 LE: version (1)
     * - 2 bytes uint16 LE: flags (bit 0 = RGB565 frame data present)
     * - 2 bytes uint16 LE: width px
     * - 2 bytes uint16 LE: height px
     * - 4 bytes uint32 LE: metadata JSON length
     * - N bytes UTF-8 metadata JSON
     * - 4 bytes uint32 LE: RGB565 frame payload length (0 if previewBitmap == null)
     * - M bytes optional RGB565 little-endian frame data
     * - 4 bytes uint32 LE: trailing CRC32 over all preceding bytes
     *
     * Safe to invoke from pure-JVM unit tests when [previewBitmap] is null.
     */
    fun buildIwfPackage(config: WatchFaceConfig, previewBitmap: Bitmap? = null): ByteArray {
        val metaJson = buildMetadataJson(config)
        val metaBytes = metaJson.toByteArray(Charsets.UTF_8)
        val frameBytes = if (previewBitmap != null) bitmapToRgb565(previewBitmap) else ByteArray(0)
        val flags = if (frameBytes.isNotEmpty()) IWF_FLAG_HAS_RGB565 else 0
        val width = previewBitmap?.width ?: config.sizePx
        val height = previewBitmap?.height ?: config.sizePx

        val bodySize = HEADER_SIZE_BYTES + metaBytes.size + 4 + frameBytes.size
        val body = ByteBuffer.allocate(bodySize).order(ByteOrder.LITTLE_ENDIAN)
        body.put(IWF_MAGIC)
        body.putShort(IWF_FORMAT_VERSION.toShort())
        body.putShort(flags.toShort())
        body.putShort(width.toShort())
        body.putShort(height.toShort())
        body.putInt(metaBytes.size)
        body.put(metaBytes)
        body.putInt(frameBytes.size)
        if (frameBytes.isNotEmpty()) {
            body.put(frameBytes)
        }

        val bodyBytes = body.array()
        val crcValue = computeCrc32(bodyBytes)

        val pkg = ByteBuffer.allocate(bodyBytes.size + 4).order(ByteOrder.LITTLE_ENDIAN)
        pkg.put(bodyBytes)
        pkg.putInt(crcValue.toInt())
        return pkg.array()
    }

    /**
     * Pure-JVM JSON serialization avoiding Android's org.json stubs during unit tests.
     */
    internal fun buildMetadataJson(config: WatchFaceConfig): String {
        val widgetsJson = config.enabledWidgets
            .map { it.name }
            .sorted()
            .joinToString(",") { "\"${escapeJson(it)}\"" }

        return buildString {
            append("{")
            append("\"format\":\"IWF1\",")
            append("\"version\":$IWF_FORMAT_VERSION,")
            append("\"name\":\"${escapeJson(config.name)}\",")
            append("\"preset\":\"${escapeJson(config.preset.name)}\",")
            append("\"style\":\"${escapeJson(config.style.name)}\",")
            append("\"sizePx\":${config.sizePx},")
            append("\"primaryColorHex\":\"${escapeJson(config.primaryColorHex)}\",")
            append("\"secondaryColorHex\":\"${escapeJson(config.secondaryColorHex)}\",")
            append("\"bgTopHex\":\"${escapeJson(config.bgTopHex)}\",")
            append("\"bgBottomHex\":\"${escapeJson(config.bgBottomHex)}\",")
            append("\"showSeconds\":${config.showSeconds},")
            append("\"is24Hour\":${config.is24Hour},")
            append("\"customLabel\":\"${escapeJson(config.customLabel)}\",")
            append("\"widgets\":[$widgetsJson]")
            append("}")
        }
    }

    private fun escapeJson(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        out.append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        return out.toString()
    }

    /**
     * Generates and saves both `.iwf` binary and `.png` preview into `Downloads/OpenXtend/`
     * (via MediaStore.Downloads on API 29+ or external app Downloads dir on API 26-28).
     * Returns `Pair(iwfPath, pngPath)`.
     */
    fun saveWatchFaceFiles(context: Context, config: WatchFaceConfig): Result<Pair<String, String>> {
        return runCatching {
            val bitmap = renderPreviewBitmap(config)
            val iwfBytes = buildIwfPackage(config, bitmap)
            val pngStream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngStream)
            val pngBytes = pngStream.toByteArray()

            val baseName = sanitizeFileName(config.name.ifBlank { config.preset.name })
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Calendar.getInstance().time)
            val iwfName = "${baseName}_${stamp}.iwf"
            val pngName = "${baseName}_${stamp}.png"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val iwfPath = saveToMediaStoreDownloads(context, iwfName, "application/octet-stream", iwfBytes)
                val pngPath = saveToMediaStoreDownloads(context, pngName, "image/png", pngBytes)
                iwfPath to pngPath
            } else {
                val root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                val dir = File(root, "OpenXtend").apply { mkdirs() }
                val iwfFile = File(dir, iwfName)
                val pngFile = File(dir, pngName)
                FileOutputStream(iwfFile).use { it.write(iwfBytes) }
                FileOutputStream(pngFile).use { it.write(pngBytes) }
                iwfFile.absolutePath to pngFile.absolutePath
            }
        }
    }

    private fun saveToMediaStoreDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): String {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/OpenXtend"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Failed to create MediaStore entry for $fileName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: throw IllegalStateException("Failed to open output stream for $fileName")

            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, publishValues, null, null)
            return "$relativePath/$fileName"
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(32)
        return cleaned.ifEmpty { "openxtend_face" }
    }
}
