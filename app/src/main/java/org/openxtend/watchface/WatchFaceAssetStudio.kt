package org.openxtend.watchface

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Built-in creative font families rendered cleanly to CloudDialMake PNG glyph strips.
 * Works directly on-device so `boAt Xtend (ID206 fw 15)` displays crisp custom typography
 * even though firmware ignores `fgcolor` tinting (`fgrender = "0x0"`).
 */
enum class StudioFontStyle(val id: String, val label: String, val subtitle: String) {
    BOLD_SANS("bold_sans", "Bold Sans", "Crisp modern"),
    HUD_MICRO_DOT("stark_dot", "Stark Dot", "HD LED grid"),
    MICRO_BLOCK("stark_grid", "Stark Grid", "Halftone block"),
    HUD_BEVEL_LCD("hud_bevel", "HUD Bevel", "Sharp 7-seg"),
    WIDE_SCIFI("wide_cyber", "Wide Cyber", "Stark wide"),
    CONDENSED_TALL("condensed", "Condensed", "Sport tall"),
    ROUNDED_MODERN("rounded", "Rounded", "Soft thick"),
    MINIMAL_THIN("thin", "Minimal", "Sleek light"),
    SERIF_CLASSIC("serif", "Serif", "Luxury dial"),
    LCD_DIGITAL("lcd", "LCD 7-Seg", "Retro Casio"),
    RETRO_PIXEL("pixel", "Pixel 5×7", "8-bit arcade"),
    NEON_OUTLINE("neon", "Neon Line", "Hollow glow"),
    GOTHIC_SLAB("slab", "Heavy Slab", "Sport block"),
    DOT_MATRIX("dots", "LED Matrix", "Dot grid"),
    STENCIL_TECH("stencil", "Stencil", "Tactical cut"),
    DOUBLE_OUTLINE("double", "Double Line", "Dual hollow"),
    SPORT_ITALIC("italic", "Sport Italic", "Fast slant"),
    CUTE_ROUND("cute", "Cute Round", "Soft playful")
}

enum class FontGradientDir(val id: String, val label: String) {
    VERTICAL("v", "Vertical"),
    HORIZONTAL("h", "Horizontal"),
    DIAGONAL("d", "Diagonal"),
    SOLID("s", "Solid")
}

enum class FontBadgeStyle(val id: String, val label: String) {
    NONE("none", "None"),
    ROUNDED_PILL("pill", "Pill BG"),
    HUD_BORDER("hud", "Border"),
    UNDERLINE("underline", "Underline")
}

enum class WordCaseStyle(val id: String, val label: String) {
    UPPER("upper", "WED"),
    TITLE("title", "Wed"),
    LOWER("lower", "wed")
}

enum class StickerShape(val id: String, val label: String) {
    CIRCLE("circle", "Circle"),
    ROUNDED_CARD("card", "Card"),
    PILL_BAR("pill", "Pill"),
    BORDER_FRAME("frame", "Frame"),
    HEART("heart", "Heart"),
    STAR("star", "Star"),
    ARC_CORE("arc_core", "Arc Core"),
    RETICLE("reticle", "Reticle"),
    HEX_FRAME("hex", "Hex Frame"),
    HUD_BRACKETS("brackets", "HUD Corners"),
    LIGHTNING("bolt", "Bolt"),
    CROWN("crown", "Crown"),
    MOON("moon", "Moon"),
    SHIELD("shield", "Shield")
}

enum class AnalogDialStyle(val id: String, val label: String) {
    NONE("none", "No Dial"),
    ARABIC_12("arabic", "Arabic 1–12"),
    ARC_REACTOR("jarvis", "Arc Reactor"),
    MINIMAL_TICKS("minimal", "Minimal Ticks"),
    CLASSIC_ROMAN("roman", "Classic Roman"),
    CHRONOGRAPH("chrono", "Chronograph"),
    DIVER_BEZEL("diver", "Diver Bezel"),
    BAUHAUS_DOTS("bauhaus", "Bauhaus Dots"),
    NEON_CYBER("neon", "Neon Cyber"),
    SKELETON_TECH("skeleton", "Skeleton Tech"),
    RADAR_COMPASS("radar", "Radar Compass"),
    SOLAR_BURST("sunburst", "Solar Burst")
}

enum class AnalogHandStyle(val id: String, val label: String) {
    BATON("baton", "Baton"),
    DAUPHINE("dauphine", "Sword"),
    SKELETON("skeleton", "Skeleton"),
    DIVER_ARROW("diver", "Diver Arrow"),
    NEEDLE_THIN("needle", "Thin Needle"),
    NEON_GLOW("neon", "Neon Glow"),
    LOLLIPOP("lollipop", "Lollipop"),
    BREGUET_MOON("breguet", "Breguet Moon"),
    CATHEDRAL("cathedral", "Cathedral"),
    MERCEDES("mercedes", "Mercedes"),
    SYRINGE("syringe", "Syringe"),
    ARC_BLADE("arc_blade", "Arc Blade")
}

enum class BgPatternStyle(val id: String, val label: String) {
    SOLID("solid", "Solid"),
    LINEAR_GRADIENT("linear", "Gradient"),
    RADIAL_GLOW("radial", "Radial Glow"),
    CYBER_GRID("grid", "Cyber Grid"),
    STARFIELD("stars", "Starfield"),
    CARBON("carbon", "Carbon Weave")
}

data class HandAsset(
    val pngBytes: ByteArray,
    val width: Int,
    val height: Int,
    val pivotX: Int,
    val pivotY: Int
)

object WatchFaceAssetStudio {

    private const val ID206_W = NativeIwfBuilder.ID206_WIDTH
    private const val ID206_H = NativeIwfBuilder.ID206_HEIGHT

    // -------------------------------------------------------------------------
    // PNG encoding / decoding & basic transforms
    // -------------------------------------------------------------------------

    fun bitmapToPng(bmp: Bitmap): ByteArray = ByteArrayOutputStream().use { baos ->
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        baos.toByteArray()
    }

    fun decodePng(bytes: ByteArray): Bitmap? =
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    fun cropResizeToPng(src: Bitmap, targetW: Int, targetH: Int): ByteArray {
        val tw = targetW.coerceAtLeast(1)
        val th = targetH.coerceAtLeast(1)
        val scale = maxOf(tw.toFloat() / src.width, th.toFloat() / src.height)
        val scaledW = (src.width * scale).roundToInt().coerceAtLeast(tw)
        val scaledH = (src.height * scale).roundToInt().coerceAtLeast(th)
        val scaled = Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
        val x = ((scaledW - tw) / 2).coerceAtLeast(0)
        val y = ((scaledH - th) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(scaled, x, y, tw, th)
        val bytes = bitmapToPng(cropped)
        if (cropped !== scaled) cropped.recycle()
        if (scaled !== src) scaled.recycle()
        return bytes
    }

    /**
     * Re-bakes every non-transparent pixel of a glyph/hand PNG with a solid color or
     * vertical gradient (`primaryColor` -> `secondaryColor`), preserving alpha edges
     * and optional luminance shading so baked RGB565 assets ACTUALLY change color on `fw 15`.
     */
    fun recolorPngBytes(
        pngBytes: ByteArray,
        primaryColor: Int,
        secondaryColor: Int = primaryColor,
        preserveLuminance: Boolean = true,
        glow: Boolean = false
    ): ByteArray {
        val src = decodePng(pngBytes) ?: return pngBytes
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        src.recycle()

        val pr = Color.red(primaryColor)
        val pg = Color.green(primaryColor)
        val pb = Color.blue(primaryColor)
        val sr = Color.red(secondaryColor)
        val sg = Color.green(secondaryColor)
        val sb = Color.blue(secondaryColor)

        val outPixels = IntArray(w * h)
        val denom = (h - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until h) {
            val t = y / denom
            val tr = pr + (sr - pr) * t
            val tg = pg + (sg - pg) * t
            val tb = pb + (sb - pb) * t
            val row = y * w
            for (x in 0 until w) {
                val px = pixels[row + x]
                val a = Color.alpha(px)
                if (a == 0) {
                    outPixels[row + x] = 0
                    continue
                }
                val shade = if (preserveLuminance) {
                    val lum = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f
                    // Boost dark glyphs so recoloring a dim or colored glyph stays vivid
                    (0.58f + lum * 0.42f).coerceIn(0.45f, 1f)
                } else {
                    1f
                }
                outPixels[row + x] = Color.argb(
                    a,
                    (tr * shade).roundToInt().coerceIn(0, 255),
                    (tg * shade).roundToInt().coerceIn(0, 255),
                    (tb * shade).roundToInt().coerceIn(0, 255)
                )
            }
        }

        val tinted = Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
        if (!glow) {
            val out = bitmapToPng(tinted)
            tinted.recycle()
            return out
        }

        val pad = 4
        val glowBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val gCanvas = Canvas(glowBmp)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = android.graphics.PorterDuffColorFilter(primaryColor, android.graphics.PorterDuff.Mode.SRC_IN)
            maskFilter = BlurMaskFilter(pad.toFloat(), BlurMaskFilter.Blur.NORMAL)
            alpha = 190
        }
        gCanvas.drawBitmap(tinted, 0f, 0f, glowPaint)
        gCanvas.drawBitmap(tinted, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        tinted.recycle()
        val out = bitmapToPng(glowBmp)
        glowBmp.recycle()
        return out
    }

    /**
     * Quick image transform utility for any root image (`bg.png`, icons, hands, stickers).
     */
    fun transformPngBytes(
        pngBytes: ByteArray,
        tintColor: Int? = null,
        brightnessDelta: Float = 0f, // -0.5 .. +0.5
        flipH: Boolean = false,
        flipV: Boolean = false,
        invert: Boolean = false,
        opacity: Float = 1f,
        rotationDeg: Int = 0
    ): ByteArray {
        val src = decodePng(pngBytes) ?: return pngBytes
        if (src.width <= 0 || src.height <= 0) {
            src.recycle()
            return pngBytes
        }
        val m = Matrix().apply {
            if (rotationDeg % 360 != 0) postRotate(rotationDeg.toFloat())
            if (flipH || flipV) postScale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
        }
        val rawTransformed = if (m.isIdentity) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (rawTransformed !== src) src.recycle()

        // FIX: Bitmap.createBitmap with identity matrix returns an IMMUTABLE bitmap on Android;
        // copying to mutable ARGB_8888 prevents IllegalStateException crash on setPixels!
        val mutable = if (rawTransformed.isMutable && rawTransformed.config == Bitmap.Config.ARGB_8888) {
            rawTransformed
        } else {
            rawTransformed.copy(Bitmap.Config.ARGB_8888, true).also {
                if (rawTransformed !== it) rawTransformed.recycle()
            }
        }
        val w = mutable.width
        val h = mutable.height
        val pixels = IntArray(w * h)
        mutable.getPixels(pixels, 0, w, 0, 0, w, h)
        val brShift = (brightnessDelta * 255f).roundToInt()
        val tr = tintColor?.let { Color.red(it) } ?: 0
        val tg = tintColor?.let { Color.green(it) } ?: 0
        val tb = tintColor?.let { Color.blue(it) } ?: 0
        val alphaScale = opacity.coerceIn(0.05f, 1f)

        for (i in pixels.indices) {
            val px = pixels[i]
            val a = Color.alpha(px)
            if (a == 0) continue
            var r = Color.red(px)
            var g = Color.green(px)
            var b = Color.blue(px)
            if (invert) {
                r = 255 - r
                g = 255 - g
                b = 255 - b
            }
            if (tintColor != null) {
                r = (r * 0.45f + tr * 0.55f).roundToInt()
                g = (g * 0.45f + tg * 0.55f).roundToInt()
                b = (b * 0.45f + tb * 0.55f).roundToInt()
            }
            if (brShift != 0) {
                r += brShift
                g += brShift
                b += brShift
            }
            val newA = (a * alphaScale).roundToInt().coerceIn(0, 255)
            pixels[i] = Color.argb(newA, r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
        }
        mutable.setPixels(pixels, 0, w, 0, 0, w, h)
        val out = bitmapToPng(mutable)
        mutable.recycle()
        return out
    }

    // -------------------------------------------------------------------------
    // Real-baking color mutation for Cloud-Dial Editor (fixes "color didn't change")
    // -------------------------------------------------------------------------

    fun recolorWidgetAssets(
        project: ImportedWatchProject,
        widgetIndex: Int,
        primaryColor: Int,
        secondaryColor: Int = primaryColor,
        glow: Boolean = false
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as? MutableList<Any?> ?: return project
        if (widgetIndex !in items.indices) return project
        @Suppress("UNCHECKED_CAST")
        val item = items[widgetIndex] as? MutableMap<String, Any?> ?: return project

        val hexStr = String.format(Locale.US, "0xFF%06X", primaryColor and 0xFFFFFF)
        item["fgcolor"] = hexStr

        val widgetKind = item["widget"]?.toString().orEmpty()
        val fontName = item["font"]?.toString().orEmpty()
        val nextRoots = project.rootImages.toMutableMap()
        val nextSubs = project.subFolderImages.mapValues { it.value.toMutableMap() }.toMutableMap()
        var nextFontJson = project.fontJsonRaw
        val nextBpp = project.fontBppByName.toMutableMap()

        if (widgetKind == "watch") {
            listOf("hour", "minute", "second").forEach { hk ->
                val fn = item[hk]?.toString() ?: return@forEach
                val matchKey = nextRoots.keys.firstOrNull {
                    it.equals(fn, ignoreCase = true) ||
                        IwfContainerCodec.stripCloudDialSuffix(it).equals(IwfContainerCodec.stripCloudDialSuffix(fn), ignoreCase = true)
                } ?: return@forEach
                nextRoots[matchKey] = recolorPngBytes(nextRoots[matchKey]!!, primaryColor, secondaryColor, preserveLuminance = true, glow = glow)
            }
        } else if (fontName.isNotBlank()) {
            val matchFolder = nextSubs.keys.firstOrNull { it.equals(fontName, ignoreCase = true) }
            if (matchFolder != null) {
                val srcGlyphs = nextSubs[matchFolder]!!
                // Count how many widgets share this font folder so we copy-on-write safely
                val refCount = items.count { ((it as? Map<*, *>)?.get("font")?.toString().orEmpty()).equals(matchFolder, ignoreCase = true) }
                val targetFolder = if (refCount > 1) {
                    val base = "${matchFolder.take(10)}_${String.format(Locale.US, "%06x", primaryColor and 0xFFFFFF).take(4)}"
                    var candidate = base
                    var suffix = 1
                    while (nextSubs.keys.any { it.equals(candidate, ignoreCase = true) }) {
                        candidate = "${base}_$suffix"
                        suffix++
                    }
                    candidate
                } else {
                    matchFolder
                }
                val recolored = linkedMapOf<String, ByteArray>()
                srcGlyphs.forEach { (stem, png) ->
                    recolored[stem] = recolorPngBytes(png, primaryColor, secondaryColor, preserveLuminance = true, glow = glow)
                }
                nextSubs[targetFolder] = recolored
                nextBpp[targetFolder] = 16
                item["font"] = targetFolder
                item["fgrender"] = "0x0"
                nextFontJson = upsertFontJsonEntry(nextFontJson, targetFolder, bpp = 16)
            }
        }

        val nextJson = IwfContainerCodec.stringifyJson(root)
        return pruneUnusedAssets(
            project.copy(
                iwfJsonRaw = nextJson,
                fontJsonRaw = nextFontJson,
                rootImages = nextRoots,
                subFolderImages = nextSubs,
                fontBppByName = nextBpp,
                widgetSummaries = summarizeItems(items)
            )
        )
    }

    fun recolorAllFontsAndHands(
        project: ImportedWatchProject,
        primaryColor: Int,
        secondaryColor: Int = primaryColor,
        glow: Boolean = false
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as? MutableList<Any?> ?: return project
        val hexStr = String.format(Locale.US, "0xFF%06X", primaryColor and 0xFFFFFF)

        val nextSubs = linkedMapOf<String, MutableMap<String, ByteArray>>()
        project.subFolderImages.forEach { (folder, glyphs) ->
            // Skip animation frames so sprites don't get flattened to 1 color
            val isAnima = items.any {
                val m = it as? Map<*, *>
                m?.get("type")?.toString() == "anima" &&
                    m["animaicon"]?.toString().equals(folder, ignoreCase = true)
            }
            if (isAnima) {
                nextSubs[folder] = glyphs.toMutableMap()
            } else {
                val map = linkedMapOf<String, ByteArray>()
                glyphs.forEach { (stem, png) ->
                    map[stem] = recolorPngBytes(png, primaryColor, secondaryColor, preserveLuminance = true, glow = glow)
                }
                nextSubs[folder] = map
            }
        }

        val nextRoots = project.rootImages.toMutableMap()
        val handFiles = items
            .filter { (it as? Map<*, *>)?.get("widget")?.toString() == "watch" }
            .flatMap {
                val m = it as Map<*, *>
                listOfNotNull(m["hour"] as? String, m["minute"] as? String, m["second"] as? String)
            }
            .map { IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US) }
            .toSet()
        for (k in nextRoots.keys.toList()) {
            if (IwfContainerCodec.stripCloudDialSuffix(k).lowercase(Locale.US) in handFiles) {
                nextRoots[k] = recolorPngBytes(nextRoots[k]!!, primaryColor, secondaryColor, preserveLuminance = true, glow = glow)
            }
        }

        items.forEach {
            val m = it as? MutableMap<String, Any?> ?: return@forEach
            val t = m["type"]?.toString().orEmpty()
            if (t != "icon" && t != "anima") {
                m["fgcolor"] = hexStr
                if (m.containsKey("font")) m["fgrender"] = "0x0"
            }
        }

        return project.copy(
            iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
            rootImages = nextRoots,
            subFolderImages = nextSubs,
            widgetSummaries = summarizeItems(items)
        )
    }

    // -------------------------------------------------------------------------
    // Background pattern generator (Solid, Gradient, Radial, Grid, Stars, Carbon)
    // -------------------------------------------------------------------------

    fun generateBackgroundPng(
        width: Int = ID206_W,
        height: Int = ID206_H,
        style: BgPatternStyle,
        colorTop: Int,
        colorBottom: Int,
        accent: Int = colorTop
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        when (style) {
            BgPatternStyle.SOLID -> c.drawColor(colorTop)
            BgPatternStyle.LINEAR_GRADIENT, BgPatternStyle.CYBER_GRID, BgPatternStyle.STARFIELD, BgPatternStyle.CARBON -> {
                c.drawRect(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    Paint().apply {
                        shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colorTop, colorBottom, Shader.TileMode.CLAMP)
                    }
                )
            }
            BgPatternStyle.RADIAL_GLOW -> {
                c.drawColor(colorBottom)
                c.drawCircle(
                    width / 2f, height * 0.48f, maxOf(width, height) * 0.65f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(
                            width / 2f, height * 0.48f, maxOf(width, height) * 0.65f,
                            colorTop, colorBottom, Shader.TileMode.CLAMP
                        )
                    }
                )
            }
        }

        when (style) {
            BgPatternStyle.CYBER_GRID -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent))
                    strokeWidth = 1f
                }
                var x = 0f
                while (x <= width) {
                    c.drawLine(x, 0f, x, height.toFloat(), p)
                    x += 20f
                }
                var y = 0f
                while (y <= height) {
                    c.drawLine(0f, y, width.toFloat(), y, p)
                    y += 20f
                }
                p.strokeWidth = 2f
                p.alpha = 110
                c.drawRoundRect(RectF(6f, 6f, width - 6f, height - 6f), 26f, 26f, p.apply { this.style = Paint.Style.STROKE })
            }
            BgPatternStyle.STARFIELD -> {
                val rng = Random(42)
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(75) {
                    val sx = rng.nextFloat() * width
                    val sy = rng.nextFloat() * height
                    val r = 0.7f + rng.nextFloat() * 1.9f
                    p.color = if (rng.nextInt(5) == 0) {
                        Color.argb(200, Color.red(accent), Color.green(accent), Color.blue(accent))
                    } else {
                        Color.argb(120 + rng.nextInt(135), 255, 255, 255)
                    }
                    c.drawCircle(sx, sy, r, p)
                }
            }
            BgPatternStyle.CARBON -> {
                val p = Paint().apply {
                    color = Color.argb(38, 255, 255, 255)
                }
                val step = 12
                for (yy in 0 until height step step) {
                    for (xx in 0 until width step step) {
                        if (((xx / step) + (yy / step)) % 2 == 0) {
                            c.drawRect(xx.toFloat(), yy.toFloat(), (xx + step / 2).toFloat(), (yy + step).toFloat(), p)
                        }
                    }
                }
            }
            else -> Unit
        }
        val bytes = bitmapToPng(bmp)
        bmp.recycle()
        return bytes
    }

    // -------------------------------------------------------------------------
    // Font Studio (18 crisp styles + custom TTF/OTF + rich formatting)
    // -------------------------------------------------------------------------

    private fun makeGradientShader(
        w: Float,
        h: Float,
        primaryColor: Int,
        secondaryColor: Int,
        dir: FontGradientDir
    ): Shader? = when (dir) {
        FontGradientDir.SOLID -> null
        FontGradientDir.HORIZONTAL -> LinearGradient(0f, 0f, w, 0f, primaryColor, secondaryColor, Shader.TileMode.CLAMP)
        FontGradientDir.DIAGONAL -> LinearGradient(0f, 0f, w, h, primaryColor, secondaryColor, Shader.TileMode.CLAMP)
        FontGradientDir.VERTICAL -> LinearGradient(0f, 0f, 0f, h, primaryColor, secondaryColor, Shader.TileMode.CLAMP)
    }

    private fun applyGlyphDecorations(
        bmp: Bitmap,
        badgeStyle: FontBadgeStyle,
        primaryColor: Int,
        secondaryColor: Int,
        dropShadow: Boolean,
        shadowOffsetPx: Float
    ): Bitmap {
        if (badgeStyle == FontBadgeStyle.NONE && !dropShadow) return bmp
        val pad = if (dropShadow) shadowOffsetPx.roundToInt().coerceAtLeast(1) else 0
        val w = bmp.width + pad
        val h = bmp.height + pad + (if (badgeStyle == FontBadgeStyle.UNDERLINE) 4 else 0)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val rect = RectF(1f, 1f, bmp.width - 1f, bmp.height - 1f)
        when (badgeStyle) {
            FontBadgeStyle.ROUNDED_PILL -> {
                c.drawRoundRect(rect, min(rect.width(), rect.height()) * 0.25f, min(rect.width(), rect.height()) * 0.25f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(145, 10, 16, 28)
                })
            }
            FontBadgeStyle.HUD_BORDER -> {
                c.drawRoundRect(rect, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(85, 8, 14, 26)
                })
                c.drawRoundRect(rect, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                    style = Paint.Style.STROKE
                    strokeWidth = 1.6f
                    alpha = 200
                })
            }
            FontBadgeStyle.UNDERLINE -> {
                c.drawRoundRect(RectF(2f, bmp.height.toFloat(), (bmp.width - 2).toFloat(), (bmp.height + 2.5f)), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                })
            }
            FontBadgeStyle.NONE -> Unit
        }
        if (dropShadow) {
            val sp = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = android.graphics.PorterDuffColorFilter(Color.argb(190, 0, 0, 0), android.graphics.PorterDuff.Mode.SRC_IN)
            }
            c.drawBitmap(bmp, shadowOffsetPx, shadowOffsetPx, sp)
        }
        c.drawBitmap(bmp, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
        return out
    }

    fun renderFontPreviewBitmap(
        style: StudioFontStyle,
        primaryColor: Int,
        secondaryColor: Int = primaryColor,
        glow: Boolean = false,
        customTypeface: Typeface? = null,
        sampleText: String = "23:45",
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
        italicSkew: Float = 0f,
        strokeColor: Int = Color.rgb(8, 10, 16),
        dropShadow: Boolean = false,
        badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE
    ): Bitmap {
        val w = 132
        val h = 44
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(12, 16, 24))
        val glyphs = mutableListOf<Bitmap>()
        for (ch in sampleText) {
            val g = renderSingleGlyph(
                ch = ch.toString(),
                style = style,
                height = 30,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                strokeWidth = 0f,
                glow = glow,
                customTypeface = customTypeface,
                gradientDir = gradientDir,
                italicSkew = italicSkew,
                strokeColor = strokeColor,
                dropShadow = dropShadow,
                shadowOffsetPx = 2f,
                badgeStyle = badgeStyle
            )
            glyphs.add(trimAndPadHorizontal(g, 1))
        }
        val totalW = glyphs.sumOf { it.width }
        var curX = ((w - totalW) / 2f).coerceAtLeast(2f)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        for (g in glyphs) {
            c.drawBitmap(g, curX, (h - g.height) / 2f, p)
            curX += g.width
            g.recycle()
        }
        return bmp
    }

    fun trimAndPadHorizontal(bmp: Bitmap, gapPx: Int = 1): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w <= 2 || h <= 2) return bmp
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var maxX = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (Color.alpha(pixels[row + x]) > 20) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
        }
        if (maxX < minX) return bmp
        val contentW = (maxX - minX + 1).coerceAtLeast(1)
        val sidePad = (gapPx.coerceAtLeast(0) / 2f).roundToInt()
        val extraRight = if (gapPx > 0 && gapPx % 2 == 1) 1 else 0
        val outW = (contentW + sidePad * 2 + extraRight).coerceAtLeast(2)
        val out = Bitmap.createBitmap(outW, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(bmp, android.graphics.Rect(minX, 0, maxX + 1, h), RectF(sidePad.toFloat(), 0f, (sidePad + contentW).toFloat(), h.toFloat()), null)
        bmp.recycle()
        return out
    }

    /**
     * Trims excess transparent horizontal whitespace from an existing widget's font folder
     * so imported/preset digits sit tightly together (fixes wide `8   6   %` gaps!).
     */
    fun tightenWidgetFontSpacing(
        project: ImportedWatchProject,
        widgetIndex: Int,
        gapPx: Int = 1
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as? MutableList<Any?> ?: return project
        if (widgetIndex !in items.indices) return project
        @Suppress("UNCHECKED_CAST")
        val item = items[widgetIndex] as? MutableMap<String, Any?> ?: return project
        val fontName = item["font"]?.toString().orEmpty()
        if (fontName.isBlank()) return project
        val folderKey = project.subFolderImages.keys.firstOrNull { it.equals(fontName, ignoreCase = true) } ?: return project
        val srcGlyphs = project.subFolderImages[folderKey] ?: return project

        val nextSubs = project.subFolderImages.mapValues { it.value.toMutableMap() }.toMutableMap()
        val updatedGlyphs = linkedMapOf<String, ByteArray>()
        val widths = mutableMapOf<String, Int>()
        srcGlyphs.forEach { (stem, png) ->
            val bmp = decodePng(png)
            if (bmp != null) {
                val tight = trimAndPadHorizontal(bmp, gapPx)
                widths[stem] = tight.width
                updatedGlyphs[stem] = bitmapToPng(tight)
                tight.recycle()
            } else {
                updatedGlyphs[stem] = png
            }
        }
        nextSubs[folderKey] = updatedGlyphs
        // Recompute widget box width around its center
        val sampleChars = when (item["type"]?.toString()) {
            "time", "date" -> 5
            "step" -> 5
            "year" -> 4
            "week", "month", "apm" -> 1
            else -> 3
        }
        val avgW = widths["0"] ?: widths.values.firstOrNull() ?: 12
        val newW = if (sampleChars == 1) (widths.values.maxOrNull() ?: avgW) else (avgW * sampleChars + 6).coerceIn(16, 236)
        val oldX = (item["x"] as? Number)?.toInt() ?: 0
        val oldW = (item["w"] as? Number)?.toInt() ?: newW
        item["x"] = (oldX + (oldW - newW) / 2).coerceIn(-20, 236)
        item["w"] = newW
        return project.copy(
            iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
            subFolderImages = nextSubs,
            widgetSummaries = summarizeItems(items)
        )
    }

    fun applyFontToWidgets(
        project: ImportedWatchProject,
        widgetIndices: List<Int>,
        style: StudioFontStyle,
        primaryColor: Int,
        secondaryColor: Int = primaryColor,
        glyphHeight: Int = 46,
        strokeWidth: Float = 0f,
        glow: Boolean = false,
        customTypeface: Typeface? = null,
        folderPrefix: String = "f_${style.id.take(4)}",
        digitSpacingPx: Int = 1,
        useExactHeight: Boolean = false,
        keepCenter: Boolean = true,
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
        italicSkew: Float = 0f,
        strokeColor: Int = Color.rgb(8, 10, 16),
        dropShadow: Boolean = false,
        shadowOffsetPx: Float = 2f,
        badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE,
        wordCase: WordCaseStyle = WordCaseStyle.UPPER,
        dateSeparator: String = "/"
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = root["item"] as? MutableList<Any?> ?: return project
        val nextSubs = project.subFolderImages.mapValues { it.value.toMutableMap() }.toMutableMap()
        val nextBpp = project.fontBppByName.toMutableMap()
        var nextFontJson = project.fontJsonRaw

        for (idx in widgetIndices) {
            if (idx !in items.indices) continue
            @Suppress("UNCHECKED_CAST")
            val item = items[idx] as? MutableMap<String, Any?> ?: continue
            val type = item["type"]?.toString().orEmpty()
            if (item["widget"]?.toString() != "custom") continue
            if (type in setOf("icon", "anima", "content", "shortcut", "bluetooth", "sleep", "multimeter", "redpoint")) continue

            val baseHeight = if (useExactHeight) {
                glyphHeight.coerceIn(10, 110)
            } else {
                when (type) {
                    "time", "hour", "hourhi", "hourlo", "min", "minhi", "minlo" -> glyphHeight.coerceIn(18, 96)
                    "second" -> (glyphHeight * 0.56f).roundToInt().coerceIn(12, 48)
                    else -> (glyphHeight * 0.42f).roundToInt().coerceIn(12, 34)
                }
            }
            val rawPack = generateGlyphPackForType(
                type = type,
                style = style,
                glyphHeight = baseHeight,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                strokeWidth = strokeWidth,
                glow = glow,
                customTypeface = customTypeface,
                gradientDir = gradientDir,
                italicSkew = italicSkew,
                strokeColor = strokeColor,
                dropShadow = dropShadow,
                shadowOffsetPx = shadowOffsetPx,
                badgeStyle = badgeStyle,
                wordCase = wordCase,
                dateSeparator = dateSeparator
            )
            if (rawPack.isEmpty()) continue

            // Trim excessive side padding cleanly & apply user's digitSpacingPx!
            val pack = linkedMapOf<String, Bitmap>()
            rawPack.forEach { (k, bmp) ->
                pack[k] = trimAndPadHorizontal(bmp, digitSpacingPx)
            }

            val fName = "${folderPrefix}_${type.take(5)}_${idx}"
            nextSubs[fName] = pack.mapValues { bitmapToPng(it.value) }.toMutableMap()
            val realH = pack.values.maxOfOrNull { it.height } ?: baseHeight
            val sampleWidth = when (type) {
                "week", "month", "apm" -> (pack.values.maxOfOrNull { it.width } ?: 38) + 2
                "battery" -> (pack["8"]?.width ?: 10) * 3 + (pack["10"]?.width ?: 10) + 4
                "weather" -> (pack["2"]?.width ?: 10) * 2 + (pack["11"]?.width ?: 16) + 4
                "date" -> (pack["2"]?.width ?: 10) * 4 + (pack["10"]?.width ?: 6) + 4
                "time" -> (pack["0"]?.width ?: 16) * 4 + (pack["10"]?.width ?: 8) + 4
                "step" -> (pack["0"]?.width ?: 10) * 5 + 4
                "year" -> (pack["0"]?.width ?: 10) * 4 + 4
                "hour", "min", "second", "day", "heartrate" -> (pack["0"]?.width ?: 14) * 2 + 6
                else -> (pack["0"]?.width ?: 10) * 3 + 4
            }
            pack.values.forEach { it.recycle() }

            val newW = sampleWidth.coerceIn(16, 236)
            if (keepCenter) {
                val oldX = (item["x"] as? Number)?.toInt() ?: 0
                val oldY = (item["y"] as? Number)?.toInt() ?: 0
                val oldW = (item["w"] as? Number)?.toInt() ?: newW
                val oldH = (item["h"] as? Number)?.toInt() ?: realH
                item["x"] = (oldX + (oldW - newW) / 2).coerceIn(-30, 236)
                item["y"] = (oldY + (oldH - realH) / 2).coerceIn(-30, 276)
            }

            item["font"] = fName
            item["fontnum"] = when (type) {
                "week" -> 7
                "month" -> 12
                "apm" -> 2
                "weather" -> 13
                "date", "distance", "battery", "time" -> 11
                else -> 10
            }
            // Required ID206 fw 15 style flags (matches verified NativeIwfBuilder.kt!)
            when (type) {
                "week" -> item["style"] = 0
                "date" -> if (!item.containsKey("style")) item["style"] = 1
                "weather" -> {
                    val cur = (item["style"] as? Number)?.toInt() ?: 0
                    if (cur != 2 && cur != 3) item["style"] = 2
                }
            }
            item["h"] = realH
            item["w"] = newW
            item["fgcolor"] = String.format(Locale.US, "0xFF%06X", primaryColor and 0xFFFFFF)
            item["fgrender"] = "0x0"
            nextBpp[fName] = 16
            nextFontJson = upsertFontJsonEntry(nextFontJson, fName, bpp = 16)
        }

        return pruneUnusedAssets(
            project.copy(
                iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
                fontJsonRaw = nextFontJson,
                subFolderImages = nextSubs,
                fontBppByName = nextBpp,
                widgetSummaries = summarizeItems(items)
            )
        )
    }

    private fun formatWordCase(raw: String, mode: WordCaseStyle): String = when (mode) {
        WordCaseStyle.UPPER -> raw.uppercase(Locale.US)
        WordCaseStyle.LOWER -> raw.lowercase(Locale.US)
        WordCaseStyle.TITLE -> raw.lowercase(Locale.US).replaceFirstChar { it.uppercaseChar() }
    }

    private fun generateGlyphPackForType(
        type: String,
        style: StudioFontStyle,
        glyphHeight: Int,
        primaryColor: Int,
        secondaryColor: Int,
        strokeWidth: Float,
        glow: Boolean,
        customTypeface: Typeface?,
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
        italicSkew: Float = 0f,
        strokeColor: Int = Color.rgb(8, 10, 16),
        dropShadow: Boolean = false,
        shadowOffsetPx: Float = 2f,
        badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE,
        wordCase: WordCaseStyle = WordCaseStyle.UPPER,
        dateSeparator: String = "/"
    ): LinkedHashMap<String, Bitmap> {
        val out = linkedMapOf<String, Bitmap>()
        when (type) {
            "week" -> {
                // Exact ID206 fw 15 day stems (matches verified NativeIwfBuilder.kt: en_tue, NOT en_tues!)
                val days = listOf(
                    "en_sun" to "SUN", "en_mon" to "MON", "en_tue" to "TUE",
                    "en_wed" to "WED", "en_thur" to "THU", "en_fri" to "FRI", "en_sat" to "SAT"
                )
                days.forEach { (k, label) ->
                    out[k] = renderWordGlyph(
                        formatWordCase(label, wordCase), style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface,
                        gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle
                    )
                }
            }
            "month" -> {
                val months = listOf(
                    "en_jan" to "JAN", "en_feb" to "FEB", "en_mar" to "MAR", "en_apr" to "APR",
                    "en_may" to "MAY", "en_jun" to "JUN", "en_jul" to "JUL", "en_aug" to "AUG",
                    "en_sept" to "SEP", "en_oct" to "OCT", "en_nov" to "NOV", "en_dec" to "DEC"
                )
                months.forEach { (k, label) ->
                    out[k] = renderWordGlyph(
                        formatWordCase(label, wordCase), style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface,
                        gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle
                    )
                }
            }
            "apm" -> {
                // Exact ID206 fw 15 stems (matches verified NativeIwfBuilder.kt: 2 files only — am & pm!)
                out["am"] = renderWordGlyph(
                    formatWordCase("AM", wordCase), style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface,
                    gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle
                )
                out["pm"] = renderWordGlyph(
                    formatWordCase("PM", wordCase), style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface,
                    gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle
                )
            }
            else -> {
                for (d in 0..9) {
                    out[d.toString()] = renderSingleGlyph(
                        d.toString(), style, glyphHeight, primaryColor, secondaryColor, strokeWidth, glow, customTypeface,
                        gradientDir, italicSkew, strokeColor, dropShadow, shadowOffsetPx, badgeStyle
                    )
                }
                val sep = when (type) {
                    "time" -> ":"
                    "date" -> dateSeparator.ifBlank { "/" }
                    "battery" -> "%"
                    "distance" -> "."
                    "weather" -> "-"
                    else -> ":"
                }
                out["10"] = renderSingleGlyph(
                    sep, style, glyphHeight, primaryColor, secondaryColor, strokeWidth, glow, customTypeface,
                    gradientDir, italicSkew, strokeColor, dropShadow, shadowOffsetPx, badgeStyle
                )
                if (type == "weather") {
                    out["11"] = renderWordGlyph("°C", style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface, gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle)
                    out["12"] = renderWordGlyph("°F", style, glyphHeight, primaryColor, secondaryColor, glow, customTypeface, gradientDir, italicSkew, dropShadow, shadowOffsetPx, badgeStyle)
                }
            }
        }
        return out
    }

    private fun typefaceFor(style: StudioFontStyle, custom: Typeface?): Typeface {
        if (custom != null) return Typeface.create(custom, Typeface.BOLD)
        return when (style) {
            StudioFontStyle.BOLD_SANS,
            StudioFontStyle.NEON_OUTLINE,
            StudioFontStyle.DOUBLE_OUTLINE,
            StudioFontStyle.STENCIL_TECH -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            StudioFontStyle.HUD_MICRO_DOT,
            StudioFontStyle.MICRO_BLOCK,
            StudioFontStyle.WIDE_SCIFI -> Typeface.create("sans-serif-black", Typeface.BOLD)
            StudioFontStyle.CONDENSED_TALL -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            StudioFontStyle.SPORT_ITALIC -> Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
            StudioFontStyle.ROUNDED_MODERN,
            StudioFontStyle.CUTE_ROUND -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            StudioFontStyle.MINIMAL_THIN -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            StudioFontStyle.SERIF_CLASSIC,
            StudioFontStyle.GOTHIC_SLAB -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            StudioFontStyle.LCD_DIGITAL,
            StudioFontStyle.HUD_BEVEL_LCD,
            StudioFontStyle.RETRO_PIXEL,
            StudioFontStyle.DOT_MATRIX -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    /**
     * Renders any glyph (`0-9`, `°C`, `WED`, etc.) as a high-density Stark HUD micro-dot
     * or halftone square-block matrix (directly inspired by `1619678444_dd4d499530.png`).
     */
    private fun renderMicroMatrixMask(
        src: Bitmap,
        height: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean,
        asCircles: Boolean,
        gradientDir: FontGradientDir
    ): Bitmap {
        val rows = 11
        val cell = (height.toFloat() / rows).coerceAtLeast(2.2f)
        val cols = (src.width.toFloat() / src.height.toFloat() * rows).roundToInt().coerceIn(2, 42)
        val pad = if (glow) 4 else 1
        val w = (cols * cell).roundToInt() + pad * 2
        val h = (rows * cell).roundToInt() + pad * 2
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val shader = makeGradientShader(w.toFloat(), h.toFloat(), primaryColor, secondaryColor, gradientDir)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            if (shader != null) this.shader = shader else this.color = primaryColor
        }
        val gap = (cell * (if (asCircles) 0.16f else 0.19f)).coerceAtLeast(0.55f)
        val gp = if (glow) Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            maskFilter = BlurMaskFilter(2.2f, BlurMaskFilter.Blur.NORMAL)
            alpha = 165
        } else null
        val sampled = Bitmap.createScaledBitmap(src, cols, rows, true)
        for (ry in 0 until rows) {
            for (rx in 0 until cols) {
                val a = Color.alpha(sampled.getPixel(rx, ry))
                if (a > 90) {
                    val l = pad + rx * cell + gap / 2f
                    val t = pad + ry * cell + gap / 2f
                    val r = l + cell - gap
                    val b = t + cell - gap
                    if (asCircles) {
                        val cr = min(r - l, b - t) / 2f
                        gp?.let { c.drawCircle((l + r) / 2f, (t + b) / 2f, cr * 1.08f, it) }
                        c.drawCircle((l + r) / 2f, (t + b) / 2f, cr, p)
                    } else {
                        val rect = RectF(l, t, r, b)
                        gp?.let { c.drawRect(rect, it) }
                        c.drawRect(rect, p)
                    }
                }
            }
        }
        sampled.recycle()
        return out
    }

    private fun renderWordGlyph(
        text: String,
        style: StudioFontStyle,
        height: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean,
        customTypeface: Typeface?,
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
        italicSkew: Float = 0f,
        dropShadow: Boolean = false,
        shadowOffsetPx: Float = 2f,
        badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE
    ): Bitmap {
        val tf = typefaceFor(style, customTypeface)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = height * 0.78f
            textAlign = Paint.Align.CENTER
            letterSpacing = if (style == StudioFontStyle.WIDE_SCIFI) 0.14f else 0.04f
            textScaleX = if (style == StudioFontStyle.WIDE_SCIFI) 1.24f else if (style == StudioFontStyle.CONDENSED_TALL) 0.85f else 1f
            textSkewX = if (style == StudioFontStyle.SPORT_ITALIC && italicSkew == 0f) -0.22f else -italicSkew
        }
        val tw = p.measureText(text).roundToInt().coerceAtLeast(10)
        val pad = if (glow) 6 else 2
        val w = tw + pad * 2
        val h = height + pad
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fm = p.fontMetrics
        val baseline = (h - fm.bottom - fm.top) / 2f
        if (style == StudioFontStyle.HUD_MICRO_DOT || style == StudioFontStyle.MICRO_BLOCK) {
            p.color = Color.WHITE
            c.drawText(text, w / 2f, baseline, p)
            val mat = renderMicroMatrixMask(bmp, height, primaryColor, secondaryColor, glow, style == StudioFontStyle.HUD_MICRO_DOT, gradientDir)
            bmp.recycle()
            return applyGlyphDecorations(mat, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
        }
        val shader = makeGradientShader(w.toFloat(), h.toFloat(), primaryColor, secondaryColor, gradientDir)
        if (glow) {
            val gp = Paint(p).apply {
                color = primaryColor
                maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL)
                alpha = 180
            }
            c.drawText(text, w / 2f, baseline, gp)
        }
        if (shader != null) p.shader = shader else p.color = primaryColor
        c.drawText(text, w / 2f, baseline, p)
        return applyGlyphDecorations(bmp, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
    }

    private fun renderSingleGlyph(
        ch: String,
        style: StudioFontStyle,
        height: Int,
        primaryColor: Int,
        secondaryColor: Int,
        strokeWidth: Float,
        glow: Boolean,
        customTypeface: Typeface?,
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
        italicSkew: Float = 0f,
        strokeColor: Int = Color.rgb(8, 10, 16),
        dropShadow: Boolean = false,
        shadowOffsetPx: Float = 2f,
        badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE
    ): Bitmap {
        if ((style == StudioFontStyle.LCD_DIGITAL || style == StudioFontStyle.HUD_BEVEL_LCD) &&
            (ch.length == 1 && (ch[0] in '0'..'9' || ch in setOf(":", "/", "-", ".", "%")))
        ) {
            val raw = renderSevenSegmentGlyph(ch[0], height, primaryColor, secondaryColor, glow, beveled = (style == StudioFontStyle.HUD_BEVEL_LCD), gradientDir = gradientDir)
            return applyGlyphDecorations(raw, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
        }
        if (style == StudioFontStyle.RETRO_PIXEL && (ch.length == 1 && ch[0] in PIXEL_5X7)) {
            val raw = renderPixelGlyph(ch[0], height, primaryColor, secondaryColor, glow, asDots = false)
            return applyGlyphDecorations(raw, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
        }
        if (style == StudioFontStyle.DOT_MATRIX && (ch.length == 1 && ch[0] in PIXEL_5X7)) {
            val raw = renderPixelGlyph(ch[0], height, primaryColor, secondaryColor, glow, asDots = true)
            return applyGlyphDecorations(raw, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
        }

        val isNarrow = ch in setOf(":", ".", "/", "-")
        val pad = if (glow) 5 else 2
        val tf = typefaceFor(style, customTypeface)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = height * (if (style == StudioFontStyle.CONDENSED_TALL) 1.05f else 0.94f)
            textAlign = Paint.Align.CENTER
            textScaleX = when (style) {
                StudioFontStyle.WIDE_SCIFI -> 1.24f
                StudioFontStyle.HUD_MICRO_DOT, StudioFontStyle.MICRO_BLOCK -> 1.06f
                else -> 1f
            }
            textSkewX = if (style == StudioFontStyle.SPORT_ITALIC && italicSkew == 0f) -0.22f else -italicSkew
        }
        val measured = p.measureText(ch).roundToInt()
        val extraSkew = (kotlin.math.abs(p.textSkewX) * height * 0.35f).roundToInt()
        val w = (if (isNarrow) maxOf(measured + 4, (height * 0.28f).roundToInt()) else maxOf(measured + 4, (height * 0.58f).roundToInt())) + pad * 2 + extraSkew
        val h = height + pad
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fm = p.fontMetrics
        val baseline = (h - fm.bottom - fm.top) / 2f

        // HD Micro-Dot / Micro-Block matrix sampled from bold glyph!
        if (style == StudioFontStyle.HUD_MICRO_DOT || style == StudioFontStyle.MICRO_BLOCK) {
            p.color = Color.WHITE
            c.drawText(ch, w / 2f, baseline, p)
            val mat = renderMicroMatrixMask(bmp, height, primaryColor, secondaryColor, glow, style == StudioFontStyle.HUD_MICRO_DOT, gradientDir)
            bmp.recycle()
            return applyGlyphDecorations(mat, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
        }

        val shader = makeGradientShader(w.toFloat(), h.toFloat(), primaryColor, secondaryColor, gradientDir)
        if (glow) {
            val gp = Paint(p).apply {
                color = primaryColor
                maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL)
                alpha = 185
            }
            c.drawText(ch, w / 2f, baseline, gp)
        }
        when (style) {
            StudioFontStyle.NEON_OUTLINE -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = maxOf(1.8f, height * 0.06f)
                p.strokeJoin = Paint.Join.ROUND
                if (shader != null) p.shader = shader else p.color = primaryColor
                c.drawText(ch, w / 2f, baseline, p)
            }
            StudioFontStyle.DOUBLE_OUTLINE -> {
                val outerP = Paint(p).apply {
                    this.style = Paint.Style.STROKE
                    this.strokeWidth = maxOf(3.4f, height * 0.11f)
                    this.strokeJoin = Paint.Join.ROUND
                    if (shader != null) this.shader = shader else this.color = primaryColor
                }
                c.drawText(ch, w / 2f, baseline, outerP)
                val innerCut = Paint(p).apply {
                    this.style = Paint.Style.STROKE
                    this.strokeWidth = maxOf(1.4f, height * 0.045f)
                    this.strokeJoin = Paint.Join.ROUND
                    this.color = Color.rgb(8, 12, 20)
                }
                c.drawText(ch, w / 2f, baseline, innerCut)
            }
            StudioFontStyle.STENCIL_TECH -> {
                if (strokeWidth > 0f) {
                    val sp = Paint(p).apply {
                        this.style = Paint.Style.STROKE
                        this.strokeWidth = strokeWidth
                        this.color = strokeColor
                    }
                    c.drawText(ch, w / 2f, baseline, sp)
                }
                if (shader != null) p.shader = shader else p.color = primaryColor
                c.drawText(ch, w / 2f, baseline, p)
                // Clean tactical horizontal stencil cut
                val cutH = (height * 0.055f).coerceAtLeast(1.8f)
                c.drawRect(0f, h / 2f - cutH / 2f, w.toFloat(), h / 2f + cutH / 2f, Paint().apply {
                    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
                })
            }
            StudioFontStyle.GOTHIC_SLAB -> {
                val sp = Paint(p).apply {
                    this.style = Paint.Style.FILL_AND_STROKE
                    this.strokeWidth = maxOf(1.4f, height * 0.045f)
                    this.strokeJoin = Paint.Join.MITER
                    if (shader != null) this.shader = shader else this.color = primaryColor
                }
                c.drawText(ch, w / 2f, baseline, sp)
            }
            StudioFontStyle.CUTE_ROUND -> {
                val sp = Paint(p).apply {
                    this.style = Paint.Style.STROKE
                    this.strokeWidth = maxOf(3.0f, height * 0.095f)
                    this.strokeJoin = Paint.Join.ROUND
                    this.color = strokeColor
                }
                c.drawText(ch, w / 2f, baseline, sp)
                if (shader != null) p.shader = shader else p.color = primaryColor
                c.drawText(ch, w / 2f, baseline, p)
            }
            else -> {
                if (strokeWidth > 0f) {
                    val sp = Paint(p).apply {
                        this.style = Paint.Style.STROKE
                        this.strokeWidth = strokeWidth
                        this.strokeJoin = Paint.Join.ROUND
                        color = strokeColor
                    }
                    c.drawText(ch, w / 2f, baseline, sp)
                }
                if (shader != null) p.shader = shader else p.color = primaryColor
                c.drawText(ch, w / 2f, baseline, p)
            }
        }
        return applyGlyphDecorations(bmp, badgeStyle, primaryColor, secondaryColor, dropShadow, shadowOffsetPx)
    }

    private fun renderSevenSegmentGlyph(
        ch: Char,
        height: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean,
        beveled: Boolean = false,
        gradientDir: FontGradientDir = FontGradientDir.VERTICAL
    ): Bitmap {
        val pad = if (glow) 5 else 2
        val isSep = ch == ':' || ch == '.'
        val w = (if (isSep) (height * 0.28f) else (height * 0.62f)).roundToInt().coerceAtLeast(8) + pad * 2
        val h = height + pad
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val shader = makeGradientShader(w.toFloat(), h.toFloat(), primaryColor, secondaryColor, gradientDir)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            if (shader != null) this.shader = shader else this.color = primaryColor
            style = Paint.Style.FILL
        }
        val gp = if (glow) Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL)
            alpha = 180
        } else null

        if (ch == ':') {
            val r = (height * 0.075f).coerceAtLeast(2f)
            val cx = w / 2f
            listOf(h * 0.34f, h * 0.66f).forEach { cy ->
                gp?.let { c.drawCircle(cx, cy, r, it) }
                c.drawCircle(cx, cy, r, p)
            }
            return bmp
        }
        if (ch == '.') {
            val r = (height * 0.08f).coerceAtLeast(2f)
            gp?.let { c.drawCircle(w / 2f, h - pad - r * 1.4f, r, it) }
            c.drawCircle(w / 2f, h - pad - r * 1.4f, r, p)
            return bmp
        }
        if (ch == '/' || ch == '%') {
            val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if (shader != null) this.shader = shader else this.color = primaryColor
                strokeWidth = (height * 0.09f).coerceAtLeast(2f)
                strokeCap = Paint.Cap.ROUND
            }
            c.drawLine(w - pad - 2f, pad + 3f, pad + 2f, h - pad - 3f, lineP)
            return bmp
        }

        // Segments: a(top), b(tr), c(br), d(bot), e(bl), f(tl), g(mid)
        val mask = when (ch) {
            '0' -> 0b1111110
            '1' -> 0b0110000
            '2' -> 0b1101101
            '3' -> 0b1111001
            '4' -> 0b0110011
            '5' -> 0b1011011
            '6' -> 0b1011111
            '7' -> 0b1110000
            '8' -> 0b1111111
            '9' -> 0b1111011
            '-' -> 0b0000001
            else -> 0
        }
        val t = (height * 0.135f).coerceAtLeast(2.5f)
        val x0 = pad.toFloat()
        val x1 = (w - pad).toFloat()
        val y0 = pad.toFloat()
        val y1 = (h - pad).toFloat()
        val ym = (y0 + y1) / 2f
        val gap = if (beveled) 1.9f else 1.6f
        val segs = listOf(
            RectF(x0 + t * 0.6f, y0, x1 - t * 0.6f, y0 + t),                // a
            RectF(x1 - t, y0 + t * 0.6f, x1, ym - gap),                     // b
            RectF(x1 - t, ym + gap, x1, y1 - t * 0.6f),                     // c
            RectF(x0 + t * 0.6f, y1 - t, x1 - t * 0.6f, y1),                // d
            RectF(x0, ym + gap, x0 + t, y1 - t * 0.6f),                     // e
            RectF(x0, y0 + t * 0.6f, x0 + t, ym - gap),                     // f
            RectF(x0 + t * 0.7f, ym - t / 2f, x1 - t * 0.7f, ym + t / 2f)   // g
        )
        segs.forEachIndexed { idx, rect ->
            val on = (mask and (1 shl (6 - idx))) != 0
            if (on) {
                if (beveled) {
                    val chm = min(rect.width(), rect.height()) * 0.42f
                    val path = Path().apply {
                        if (rect.width() > rect.height()) {
                            moveTo(rect.left + chm, rect.top); lineTo(rect.right - chm, rect.top)
                            lineTo(rect.right, rect.centerY()); lineTo(rect.right - chm, rect.bottom)
                            lineTo(rect.left + chm, rect.bottom); lineTo(rect.left, rect.centerY()); close()
                        } else {
                            moveTo(rect.centerX(), rect.top); lineTo(rect.right, rect.top + chm)
                            lineTo(rect.right, rect.bottom - chm); lineTo(rect.centerX(), rect.bottom)
                            lineTo(rect.left, rect.bottom - chm); lineTo(rect.left, rect.top + chm); close()
                        }
                    }
                    gp?.let { c.drawPath(path, it) }
                    c.drawPath(path, p)
                } else {
                    gp?.let { c.drawRoundRect(rect, t / 2f, t / 2f, it) }
                    c.drawRoundRect(rect, t / 2f, t / 2f, p)
                }
            }
        }
        return bmp
    }

    private fun renderPixelGlyph(
        ch: Char,
        height: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean,
        asDots: Boolean = false
    ): Bitmap {
        val rows = PIXEL_5X7[ch] ?: return Bitmap.createBitmap(8, height, Bitmap.Config.ARGB_8888)
        val cols = rows[0].length
        val cell = (height / 7f).coerceAtLeast(2f)
        val pad = if (glow) 4 else 1
        val w = (cols * cell).roundToInt() + pad * 2
        val h = (7 * cell).roundToInt() + pad * 2
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val grad = LinearGradient(0f, pad.toFloat(), 0f, (h - pad).toFloat(), primaryColor, secondaryColor, Shader.TileMode.CLAMP)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = grad }
        val gap = (cell * 0.16f).coerceAtLeast(0.5f)
        for (ry in 0 until 7) {
            for (rx in 0 until cols) {
                if (rows[ry][rx] == '#') {
                    val left = pad + rx * cell + gap / 2f
                    val top = pad + ry * cell + gap / 2f
                    val rect = RectF(left, top, left + cell - gap, top + cell - gap)
                    if (asDots) {
                        val r = min(rect.width(), rect.height()) / 2f
                        if (glow) {
                            c.drawCircle(rect.centerX(), rect.centerY(), r * 1.1f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = primaryColor
                                maskFilter = BlurMaskFilter(2.5f, BlurMaskFilter.Blur.NORMAL)
                                alpha = 180
                            })
                        }
                        c.drawCircle(rect.centerX(), rect.centerY(), r, p)
                    } else {
                        if (glow) {
                            c.drawRect(rect, Paint().apply {
                                color = primaryColor
                                maskFilter = BlurMaskFilter(2.5f, BlurMaskFilter.Blur.NORMAL)
                                alpha = 170
                            })
                        }
                        c.drawRect(rect, p)
                    }
                }
            }
        }
        return bmp
    }

    // -------------------------------------------------------------------------
    // Analog Dial Background & 7 Needle/Hand Styles
    // -------------------------------------------------------------------------

    fun renderAnalogDialOverlay(
        canvas: Canvas,
        width: Int,
        height: Int,
        style: AnalogDialStyle,
        primary: Int,
        secondary: Int
    ) {
        if (style == AnalogDialStyle.NONE) return
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * 0.44f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        when (style) {
            AnalogDialStyle.ARABIC_12 -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.argb(120, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r, p)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    setShadowLayer(3f, 0f, 0f, Color.BLACK)
                }
                for (i in 1..12) {
                    val a = (i * 30.0 - 90.0) * PI / 180.0
                    val rr = r - 18f
                    val tx = (cx + cos(a) * rr).toFloat()
                    val ty = (cy + sin(a) * rr).toFloat() + 6f
                    val isQ = i % 3 == 0
                    tp.color = if (isQ) primary else secondary
                    tp.textSize = if (isQ) 19f else 15f
                    canvas.drawText(i.toString(), tx, ty, tp)
                }
            }
            AnalogDialStyle.ARC_REACTOR -> {
                val gold = Color.rgb(255, 213, 79)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2f
                p.color = Color.argb(190, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r, p)
                canvas.drawCircle(cx, cy, r * 0.68f, p)
                val arcRect = RectF(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)
                p.strokeWidth = 5f
                for (i in 0 until 10) {
                    p.color = if (i % 2 == 0) primary else Color.argb(145, Color.red(gold), Color.green(gold), Color.blue(gold))
                    canvas.drawArc(arcRect, i * 36f + 4f, 26f, false, p)
                }
                val triR = r * 0.36f
                val tri = Path().apply {
                    moveTo(cx, cy - triR)
                    lineTo(cx + triR * 0.88f, cy + triR * 0.62f)
                    lineTo(cx - triR * 0.88f, cy + triR * 0.62f)
                    close()
                }
                p.strokeWidth = 2.4f
                p.color = primary
                canvas.drawPath(tri, p)
                p.strokeWidth = 1.2f
                for (i in 0 until 36) {
                    val a = (i * 10.0 - 90.0) * PI / 180.0
                    val rIn = if (i % 3 == 0) r - 12f else r - 6f
                    p.color = if (i % 9 == 0) gold else primary
                    canvas.drawLine((cx + cos(a) * rIn).toFloat(), (cy + sin(a) * rIn).toFloat(), (cx + cos(a) * (r - 2f)).toFloat(), (cy + sin(a) * (r - 2f)).toFloat(), p)
                }
            }
            AnalogDialStyle.RADAR_COMPASS -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f
                p.color = Color.argb(100, Color.red(primary), Color.green(primary), Color.blue(primary))
                listOf(1f, 0.7f, 0.4f).forEach { f -> canvas.drawCircle(cx, cy, r * f, p) }
                canvas.drawLine(cx - r, cy, cx + r, cy, p)
                canvas.drawLine(cx, cy - r, cx, cy + r, p)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 13f
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                }
                listOf("N" to (cx to cy - r + 15f), "E" to (cx + r - 14f to cy + 5f), "S" to (cx to cy + r - 6f), "W" to (cx - r + 14f to cy + 5f)).forEach { (l, pos) ->
                    tp.color = if (l == "N") Color.rgb(251, 113, 133) else primary
                    canvas.drawText(l, pos.first, pos.second, tp)
                }
            }
            AnalogDialStyle.SOLAR_BURST -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.4f
                for (i in 0 until 48) {
                    val a = (i * 7.5 - 90.0) * PI / 180.0
                    val hr = i % 4 == 0
                    p.color = if (hr) primary else Color.argb(70, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                    p.strokeWidth = if (hr) 2.5f else 1f
                    canvas.drawLine((cx + cos(a) * (if (hr) r * 0.25f else r * 0.42f)).toFloat(), (cy + sin(a) * (if (hr) r * 0.25f else r * 0.42f)).toFloat(), (cx + cos(a) * r).toFloat(), (cy + sin(a) * r).toFloat(), p)
                }
            }
            AnalogDialStyle.MINIMAL_TICKS -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.argb(95, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r, p)
                for (i in 0 until 60) {
                    val a = (i * 6.0 - 90.0) * PI / 180.0
                    val isHour = i % 5 == 0
                    val isQ = i % 15 == 0
                    val rIn = when { isQ -> r - 18f; isHour -> r - 12f; else -> r - 5f }
                    p.strokeWidth = when { isQ -> 3.5f; isHour -> 2.2f; else -> 1f }
                    p.color = if (isQ) primary else if (isHour) secondary else Color.argb(110, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                    canvas.drawLine((cx + cos(a) * rIn).toFloat(), (cy + sin(a) * rIn).toFloat(), (cx + cos(a) * (r - 2f)).toFloat(), (cy + sin(a) * (r - 2f)).toFloat(), p)
                }
            }
            AnalogDialStyle.CLASSIC_ROMAN -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2f
                p.color = primary
                canvas.drawCircle(cx, cy, r, p)
                p.strokeWidth = 1f
                p.color = Color.argb(120, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                canvas.drawCircle(cx, cy, r - 6f, p)
                val labels = listOf("XII", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI")
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondary
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    textSize = 15f
                    textAlign = Paint.Align.CENTER
                }
                for (i in 0 until 12) {
                    val a = (i * 30.0 - 90.0) * PI / 180.0
                    val rr = r - 22f
                    val tx = (cx + cos(a) * rr).toFloat()
                    val ty = (cy + sin(a) * rr).toFloat() + 5f
                    tp.color = if (i % 3 == 0) primary else secondary
                    tp.textSize = if (i % 3 == 0) 17f else 12.5f
                    canvas.drawText(labels[i], tx, ty, tp)
                }
            }
            AnalogDialStyle.CHRONOGRAPH -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 6f
                p.color = Color.argb(70, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r + 4f, p)
                p.strokeWidth = 1.6f
                p.color = primary
                canvas.drawCircle(cx, cy, r - 2f, p)
                // 3 subdials
                val subCenters = listOf(cx - 42f to cy + 2f, cx + 42f to cy + 2f, cx to cy + 44f)
                subCenters.forEach { (sx, sy) ->
                    p.strokeWidth = 1.2f
                    p.color = Color.argb(125, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                    canvas.drawCircle(sx, sy, 22f, p)
                    for (t in 0 until 12) {
                        val ta = (t * 30.0 - 90.0) * PI / 180.0
                        canvas.drawLine((sx + cos(ta) * 17f).toFloat(), (sy + sin(ta) * 17f).toFloat(), (sx + cos(ta) * 21f).toFloat(), (sy + sin(ta) * 21f).toFloat(), p)
                    }
                }
                for (i in 0 until 60) {
                    val a = (i * 6.0 - 90.0) * PI / 180.0
                    val hr = i % 5 == 0
                    p.strokeWidth = if (hr) 2.8f else 1f
                    p.color = if (hr) primary else secondary
                    canvas.drawLine((cx + cos(a) * (r - if (hr) 13f else 6f)).toFloat(), (cy + sin(a) * (r - if (hr) 13f else 6f)).toFloat(), (cx + cos(a) * (r - 2f)).toFloat(), (cy + sin(a) * (r - 2f)).toFloat(), p)
                }
            }
            AnalogDialStyle.DIVER_BEZEL -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 12f
                p.color = Color.argb(95, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r - 2f, p)
                p.style = Paint.Style.FILL
                for (i in 0 until 12) {
                    val a = (i * 30.0 - 90.0) * PI / 180.0
                    val rx = (cx + cos(a) * (r - 22f)).toFloat()
                    val ry = (cy + sin(a) * (r - 22f)).toFloat()
                    p.color = if (i == 0) primary else secondary
                    if (i == 0) {
                        val tri = Path().apply {
                            moveTo(cx, cy - r + 14f)
                            lineTo(cx - 8f, cy - r + 30f)
                            lineTo(cx + 8f, cy - r + 30f)
                            close()
                        }
                        canvas.drawPath(tri, p)
                    } else if (i % 3 == 0) {
                        canvas.drawCircle(rx, ry, 5.5f, p)
                    } else {
                        canvas.drawCircle(rx, ry, 3.8f, p)
                    }
                }
            }
            AnalogDialStyle.BAUHAUS_DOTS -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f
                p.color = Color.argb(110, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                canvas.drawCircle(cx, cy, r - 4f, p)
                p.style = Paint.Style.FILL
                for (i in 0 until 12) {
                    val a = (i * 30.0 - 90.0) * PI / 180.0
                    p.color = if (i % 3 == 0) primary else secondary
                    val dotR = if (i % 3 == 0) 5f else 2.5f
                    canvas.drawCircle((cx + cos(a) * (r - 16f)).toFloat(), (cy + sin(a) * (r - 16f)).toFloat(), dotR, p)
                }
            }
            AnalogDialStyle.NEON_CYBER -> {
                val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 3f
                    color = primary
                    maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
                }
                val rect = RectF(cx - r, cy - r, cx + r, cy + r)
                for (seg in 0 until 12) {
                    val sa = seg * 30f + 4f
                    canvas.drawArc(rect, sa, 22f, false, glowP)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 2f
                    p.color = if (seg % 3 == 0) primary else secondary
                    canvas.drawArc(rect, sa, 22f, false, p)
                }
                val inner = RectF(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f)
                p.strokeWidth = 1.2f
                p.color = Color.argb(95, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                canvas.drawOval(inner, p)
            }
            AnalogDialStyle.SKELETON_TECH -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2f
                p.color = Color.argb(110, Color.red(primary), Color.green(primary), Color.blue(primary))
                canvas.drawCircle(cx, cy, r, p)
                // Decorative exposed gear rings
                val gears = listOf(Triple(cx - 28f, cy - 28f, 28f), Triple(cx + 30f, cy + 26f, 34f))
                gears.forEach { (gx, gy, gr) ->
                    p.strokeWidth = 2.5f
                    p.color = Color.argb(85, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                    canvas.drawCircle(gx, gy, gr, p)
                    canvas.drawCircle(gx, gy, gr * 0.45f, p)
                    for (t in 0 until 12) {
                        val ta = t * 30.0 * PI / 180.0
                        canvas.drawLine((gx + cos(ta) * (gr - 3f)).toFloat(), (gy + sin(ta) * (gr - 3f)).toFloat(), (gx + cos(ta) * (gr + 5f)).toFloat(), (gy + sin(ta) * (gr + 5f)).toFloat(), p)
                    }
                }
                for (i in 0 until 12) {
                    val a = (i * 30.0 - 90.0) * PI / 180.0
                    p.strokeWidth = if (i % 3 == 0) 3.2f else 1.8f
                    p.color = if (i % 3 == 0) primary else secondary
                    canvas.drawLine((cx + cos(a) * (r - 14f)).toFloat(), (cy + sin(a) * (r - 14f)).toFloat(), (cx + cos(a) * (r - 2f)).toFloat(), (cy + sin(a) * (r - 2f)).toFloat(), p)
                }
            }
            AnalogDialStyle.NONE -> Unit
        }
    }

    /**
     * Generates a vertical pointing-UP hand bitmap with exact pivot coordinates for CloudDialMake `watch/time`.
     */
    fun renderAnalogHand(
        isSecond: Boolean,
        style: AnalogHandStyle,
        lengthUp: Int,
        tailDown: Int,
        thickness: Float,
        color: Int,
        accentColor: Int = Color.WHITE,
        capColor: Int = color
    ): HandAsset {
        val pad = if (style == AnalogHandStyle.NEON_GLOW) 8 else 4
        val halfW = maxOf((thickness * 1.9f).roundToInt(), if (style == AnalogHandStyle.DIVER_ARROW) 12 else 9) + pad
        val w = halfW * 2
        val h = lengthUp + tailDown + pad * 2
        val px = w / 2
        val py = pad + lengthUp
        val cx = px.toFloat()
        val cy = py.toFloat()
        val topY = pad.toFloat()
        val botY = (py + tailDown).toFloat()

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.style = Paint.Style.FILL; strokeCap = Paint.Cap.ROUND }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.style = Paint.Style.STROKE; strokeWidth = maxOf(1.6f, thickness * 0.45f); strokeCap = Paint.Cap.ROUND }

        // FIX: Crisp high-alpha double-stroke replaces BlurMaskFilter to prevent RTL8762D rotation speckles
        if (style == AnalogHandStyle.NEON_GLOW) {
            c.drawLine(cx, botY, cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.argb(215, Color.red(color), Color.green(color), Color.blue(color))
                strokeWidth = thickness + 3.5f
                strokeCap = Paint.Cap.ROUND
            })
        }

        when (style) {
            AnalogHandStyle.BATON -> {
                val rect = RectF(cx - thickness / 2f, topY, cx + thickness / 2f, botY)
                c.drawRoundRect(rect, thickness / 2f, thickness / 2f, fill)
                if (!isSecond && thickness >= 5f) {
                    val lume = RectF(cx - thickness * 0.22f, topY + 6f, cx + thickness * 0.22f, cy - 12f)
                    c.drawRoundRect(lume, 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = accentColor })
                }
            }
            AnalogHandStyle.DAUPHINE -> {
                val path = Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx + thickness * 0.85f, cy - 4f)
                    lineTo(cx, botY)
                    lineTo(cx - thickness * 0.85f, cy - 4f)
                    close()
                }
                c.drawPath(path, fill)
                // Subtle facet highlight on left half
                val leftFacet = Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx, botY)
                    lineTo(cx - thickness * 0.85f, cy - 4f)
                    close()
                }
                c.drawPath(leftFacet, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(65, 255, 255, 255) })
            }
            AnalogHandStyle.SKELETON -> {
                val outer = Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx + thickness * 0.72f, cy - 10f)
                    lineTo(cx + thickness * 0.4f, botY)
                    lineTo(cx - thickness * 0.4f, botY)
                    lineTo(cx - thickness * 0.72f, cy - 10f)
                    close()
                }
                c.drawPath(outer, stroke)
                c.drawLine(cx, topY, cx, topY + 12f, stroke)
            }
            AnalogHandStyle.DIVER_ARROW -> {
                c.drawRect(cx - thickness * 0.48f, topY + 16f, cx + thickness * 0.48f, botY, fill)
                val arrow = Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx + thickness * 1.45f, topY + 18f)
                    lineTo(cx - thickness * 1.45f, topY + 18f)
                    close()
                }
                c.drawPath(arrow, fill)
                c.drawRect(cx - thickness * 0.24f, topY + 18f, cx + thickness * 0.24f, cy - 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = accentColor })
            }
            AnalogHandStyle.NEEDLE_THIN -> {
                val sw = if (isSecond) 1.8f else maxOf(2.2f, thickness * 0.45f)
                c.drawLine(cx, botY, cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    strokeWidth = sw
                    strokeCap = Paint.Cap.ROUND
                })
            }
            AnalogHandStyle.NEON_GLOW -> {
                c.drawLine(cx, botY, cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = accentColor
                    strokeWidth = maxOf(2f, thickness * 0.55f)
                    strokeCap = Paint.Cap.ROUND
                })
            }
            AnalogHandStyle.LOLLIPOP -> {
                c.drawLine(cx, botY, cx, topY + 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    strokeWidth = maxOf(2.2f, thickness * 0.5f)
                    strokeCap = Paint.Cap.ROUND
                })
                val dotR = maxOf(5f, thickness * 0.85f)
                c.drawCircle(cx, topY + 14f, dotR, fill)
                c.drawCircle(cx, topY + 14f, dotR * 0.55f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = accentColor })
            }
            AnalogHandStyle.BREGUET_MOON -> {
                c.drawLine(cx, botY, cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; strokeWidth = maxOf(2.4f, thickness * 0.45f); strokeCap = Paint.Cap.ROUND
                })
                c.drawCircle(cx, topY + 16f, maxOf(5.5f, thickness * 0.85f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; this.style = Paint.Style.STROKE; strokeWidth = 2.4f
                })
            }
            AnalogHandStyle.CATHEDRAL -> {
                val path = Path().apply {
                    moveTo(cx, topY); lineTo(cx + thickness * 0.9f, cy - 22f)
                    lineTo(cx + thickness * 0.55f, botY); lineTo(cx - thickness * 0.55f, botY)
                    lineTo(cx - thickness * 0.9f, cy - 22f); close()
                }
                c.drawPath(path, fill)
                c.drawCircle(cx, cy - 24f, thickness * 0.42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = accentColor })
            }
            AnalogHandStyle.MERCEDES -> {
                c.drawRect(cx - thickness * 0.36f, topY + 12f, cx + thickness * 0.36f, botY, fill)
                val mr = maxOf(6.5f, thickness * 0.95f)
                c.drawCircle(cx, topY + 20f, mr, fill)
                c.drawCircle(cx, topY + 20f, mr * 0.62f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = accentColor })
                c.drawLine(cx, topY + 20f, cx, topY + 20f - mr, stroke)
                c.drawLine(cx, topY + 20f, cx - mr * 0.7f, topY + 20f + mr * 0.5f, stroke)
                c.drawLine(cx, topY + 20f, cx + mr * 0.7f, topY + 20f + mr * 0.5f, stroke)
            }
            AnalogHandStyle.SYRINGE -> {
                c.drawRect(cx - thickness * 0.55f, topY + 18f, cx + thickness * 0.55f, botY, fill)
                c.drawLine(cx, topY, cx, topY + 19f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = accentColor; strokeWidth = 2.2f; strokeCap = Paint.Cap.ROUND
                })
            }
            AnalogHandStyle.ARC_BLADE -> {
                val blade = Path().apply {
                    moveTo(cx, topY); lineTo(cx + thickness * 0.72f, topY + 22f)
                    lineTo(cx + thickness * 0.45f, botY); lineTo(cx - thickness * 0.45f, botY)
                    lineTo(cx - thickness * 0.72f, topY + 22f); close()
                }
                c.drawPath(blade, fill)
                c.drawLine(cx, topY + 6f, cx, cy - 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = accentColor; strokeWidth = maxOf(1.8f, thickness * 0.28f); strokeCap = Paint.Cap.ROUND
                })
            }
        }

        // Center hub cap
        val capR = if (isSecond) 4.2f else 5.8f
        c.drawCircle(cx, cy, capR, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = capColor })
        c.drawCircle(cx, cy, capR * 0.42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.rgb(18, 22, 30) })

        // Clean faint alpha pixels (< 32 -> 0) to eliminate RTL8762D rotated-sprite speckles
        val cleanPx = IntArray(w * h)
        bmp.getPixels(cleanPx, 0, w, 0, 0, w, h)
        for (i in cleanPx.indices) {
            if (Color.alpha(cleanPx[i]) < 32) cleanPx[i] = 0
        }
        bmp.setPixels(cleanPx, 0, w, 0, 0, w, h)

        val bytes = bitmapToPng(bmp)
        bmp.recycle()
        return HandAsset(bytes, w, h, px, py)
    }

    fun renderAnalogPreviewComposite(
        dialStyle: AnalogDialStyle,
        hourStyle: AnalogHandStyle,
        minStyle: AnalogHandStyle,
        secStyle: AnalogHandStyle,
        dialColor: Int,
        hourColor: Int,
        minColor: Int,
        secColor: Int,
        capColor: Int,
        includeSecond: Boolean,
        bgTop: Int,
        bgBottom: Int
    ): Bitmap {
        val w = 240
        val h = 280
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgBytes = generateBackgroundPng(w, h, BgPatternStyle.RADIAL_GLOW, bgTop, bgBottom, dialColor)
        decodePng(bgBytes)?.let { c.drawBitmap(it, 0f, 0f, null); it.recycle() }
        renderAnalogDialOverlay(c, w, h, dialStyle, dialColor, Color.WHITE)

        val hHand = renderAnalogHand(false, hourStyle, 58, 12, 7.5f, hourColor, Color.WHITE, capColor)
        val mHand = renderAnalogHand(false, minStyle, 84, 14, 5.5f, minColor, Color.WHITE, capColor)
        drawHandOnCanvas(c, hHand, w / 2f, h / 2f, 304f) // 10:08
        drawHandOnCanvas(c, mHand, w / 2f, h / 2f, 48f)
        if (includeSecond) {
            val sHand = renderAnalogHand(true, secStyle, 94, 22, 2.5f, secColor, Color.WHITE, capColor)
            drawHandOnCanvas(c, sHand, w / 2f, h / 2f, 210f)
        }
        return bmp
    }

    private fun drawHandOnCanvas(c: Canvas, hand: HandAsset, ax: Float, ay: Float, angle: Float) {
        val bmp = decodePng(hand.pngBytes) ?: return
        val m = Matrix().apply {
            postTranslate(-hand.pivotX.toFloat(), -hand.pivotY.toFloat())
            postRotate(angle)
            postTranslate(ax, ay)
        }
        c.drawBitmap(bmp, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
    }

    fun applyAnalogKitToProject(
        project: ImportedWatchProject,
        dialStyle: AnalogDialStyle,
        hourStyle: AnalogHandStyle,
        minStyle: AnalogHandStyle,
        secStyle: AnalogHandStyle,
        dialColor: Int,
        hourColor: Int,
        minColor: Int,
        secColor: Int,
        capColor: Int,
        includeSecond: Boolean,
        stampOnExistingBg: Boolean,
        bgTop: Int,
        bgBottom: Int,
        bgDimAlpha: Float = 0.25f,
        anchorX: Int = ID206_W / 2,
        anchorY: Int = ID206_H / 2,
        handLengthScale: Float = 1f,
        handThicknessScale: Float = 1f,
        clearDigitalLayers: Boolean = false
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }
        if (clearDigitalLayers) {
            items.removeAll { (it as? Map<*, *>)?.get("widget")?.toString() != "watch" }
        }
        val nextRoots = project.rootImages.toMutableMap()

        // 1. Background + dim scrim + dial ticks
        val bgName = (root["bkground"] as? String).orEmpty().ifBlank { "bg.png" }
        val bgBaseBmp = if (stampOnExistingBg) {
            nextRoots.entries.firstOrNull {
                it.key.equals(bgName, ignoreCase = true) ||
                    IwfContainerCodec.stripCloudDialSuffix(it.key).equals(IwfContainerCodec.stripCloudDialSuffix(bgName), ignoreCase = true)
            }?.value?.let { decodePng(it) }?.let { raw ->
                val s = Bitmap.createScaledBitmap(raw, ID206_W, ID206_H, true)
                val mut = s.copy(Bitmap.Config.ARGB_8888, true)
                if (s !== raw) s.recycle()
                raw.recycle()
                mut
            }
        } else null

        val bgBmp = bgBaseBmp ?: run {
            val bytes = generateBackgroundPng(ID206_W, ID206_H, BgPatternStyle.RADIAL_GLOW, bgTop, bgBottom, dialColor)
            decodePng(bytes)!!.copy(Bitmap.Config.ARGB_8888, true)
        }
        val bgCanvas = Canvas(bgBmp)
        if (stampOnExistingBg && bgDimAlpha > 0f) {
            bgCanvas.drawColor(Color.argb((bgDimAlpha.coerceIn(0f, 0.85f) * 255).roundToInt(), 0, 0, 0))
        }
        renderAnalogDialOverlay(bgCanvas, ID206_W, ID206_H, dialStyle, dialColor, Color.WHITE)
        val cleanBgKey = IwfContainerCodec.stripCloudDialSuffix(bgName)
        nextRoots[cleanBgKey] = bitmapToPng(bgBmp)
        root["bkground"] = cleanBgKey
        bgBmp.recycle()

        // 2. Render & store hands
        val ls = handLengthScale.coerceIn(0.5f, 1.25f)
        val ts = handThicknessScale.coerceIn(0.55f, 1.6f)
        val hAsset = renderAnalogHand(false, hourStyle, (58 * ls).roundToInt(), (12 * ls).roundToInt(), 7.5f * ts, hourColor, Color.WHITE, capColor)
        val mAsset = renderAnalogHand(false, minStyle, (84 * ls).roundToInt(), (14 * ls).roundToInt(), 5.5f * ts, minColor, Color.WHITE, capColor)
        nextRoots["hour_hand.png"] = hAsset.pngBytes
        nextRoots["min_hand.png"] = mAsset.pngBytes

        val ax = anchorX.coerceIn(20, ID206_W - 20)
        val ay = anchorY.coerceIn(20, ID206_H - 20)
        val watchItem = linkedMapOf<String, Any?>(
            "widget" to "watch",
            "type" to "time",
            "x" to 0,
            "y" to 0,
            "w" to ID206_W,
            "h" to ID206_H,
            "hour" to "hour_hand.png",
            "hourcenterx" to hAsset.pivotX,
            "hourcentery" to hAsset.pivotY,
            "houranchorx" to ax,
            "houranchory" to ay,
            "minute" to "min_hand.png",
            "mincenterx" to mAsset.pivotX,
            "mincentery" to mAsset.pivotY,
            "minanchorx" to ax,
            "minanchory" to ay
        )
        if (includeSecond) {
            val sAsset = renderAnalogHand(true, secStyle, (94 * ls).roundToInt(), (22 * ls).roundToInt(), 2.5f * ts, secColor, Color.WHITE, capColor)
            nextRoots["sec_hand.png"] = sAsset.pngBytes
            watchItem["second"] = "sec_hand.png"
            watchItem["seccenterx"] = sAsset.pivotX
            watchItem["seccentery"] = sAsset.pivotY
            watchItem["secanchorx"] = ax
            watchItem["secanchory"] = ay
        }

        // Replace existing watch item if present, else append on top
        val existingIdx = items.indexOfFirst { (it as? Map<*, *>)?.get("widget")?.toString() == "watch" }
        if (existingIdx >= 0) {
            items[existingIdx] = watchItem
        } else {
            items.add(watchItem)
        }

        return pruneUnusedAssets(
            project.copy(
                iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
                rootImages = nextRoots,
                widgetSummaries = summarizeItems(items)
            )
        )
    }

    // -------------------------------------------------------------------------
    // Sticker / Shape Generator
    // -------------------------------------------------------------------------

    fun generateStickerPng(
        shape: StickerShape,
        width: Int,
        height: Int,
        color: Int,
        alpha: Int = 210
    ): ByteArray {
        val w = width.coerceIn(12, 240)
        val h = height.coerceIn(12, 280)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val col = Color.argb(alpha.coerceIn(20, 255), Color.red(color), Color.green(color), Color.blue(color))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = col }
        when (shape) {
            StickerShape.CIRCLE -> c.drawOval(RectF(2f, 2f, w - 2f, h - 2f), p)
            StickerShape.ROUNDED_CARD -> c.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 16f, 16f, p)
            StickerShape.PILL_BAR -> c.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), min(w, h) / 2f, min(w, h) / 2f, p)
            StickerShape.BORDER_FRAME -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3f
                c.drawRoundRect(RectF(3f, 3f, w - 3f, h - 3f), 18f, 18f, p)
            }
            StickerShape.HEART -> {
                val path = Path().apply {
                    moveTo(w / 2f, h * 0.85f)
                    cubicTo(w * 0.08f, h * 0.58f, w * 0.05f, h * 0.14f, w * 0.34f, h * 0.22f)
                    cubicTo(w * 0.44f, h * 0.25f, w * 0.5f, h * 0.36f, w * 0.5f, h * 0.36f)
                    cubicTo(w * 0.5f, h * 0.36f, w * 0.56f, h * 0.25f, w * 0.66f, h * 0.22f)
                    cubicTo(w * 0.95f, h * 0.14f, w * 0.92f, h * 0.58f, w / 2f, h * 0.85f)
                    close()
                }
                c.drawPath(path, p)
            }
            StickerShape.STAR -> {
                val path = Path(); val cx = w / 2f; val cy = h / 2f
                val rOut = min(w, h) * 0.45f; val rIn = rOut * 0.42f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) rOut else rIn
                    val a = (i * 36.0 - 90.0) * PI / 180.0
                    val x = (cx + cos(a) * r).toFloat(); val y = (cy + sin(a) * r).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); c.drawPath(path, p)
            }
            StickerShape.ARC_CORE -> {
                val cx = w / 2f; val cy = h / 2f; val r = min(w, h) * 0.42f
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f
                c.drawCircle(cx, cy, r, p); c.drawCircle(cx, cy, r * 0.62f, p)
                val rect = RectF(cx - r * 0.8f, cy - r * 0.8f, cx + r * 0.8f, cy + r * 0.8f)
                p.strokeWidth = 5f
                for (i in 0 until 8) c.drawArc(rect, i * 45f + 5f, 30f, false, p)
            }
            StickerShape.RETICLE -> {
                val cx = w / 2f; val cy = h / 2f; val r = min(w, h) * 0.4f
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f
                c.drawCircle(cx, cy, r, p)
                c.drawLine(cx - r - 6f, cy, cx - r * 0.35f, cy, p); c.drawLine(cx + r * 0.35f, cy, cx + r + 6f, cy, p)
                c.drawLine(cx, cy - r - 6f, cx, cy - r * 0.35f, p); c.drawLine(cx, cy + r * 0.35f, cx, cy + r + 6f, p)
            }
            StickerShape.HEX_FRAME -> {
                val path = Path(); val cx = w / 2f; val cy = h / 2f; val r = min(w, h) * 0.44f
                for (i in 0 until 6) {
                    val a = (i * 60.0 - 30.0) * PI / 180.0
                    val x = (cx + cos(a) * r).toFloat(); val y = (cy + sin(a) * r).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); p.style = Paint.Style.STROKE; p.strokeWidth = 3f; c.drawPath(path, p)
            }
            StickerShape.HUD_BRACKETS -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f; val l = min(w, h) * 0.25f
                c.drawLine(4f, 4f, 4f + l, 4f, p); c.drawLine(4f, 4f, 4f, 4f + l, p)
                c.drawLine(w - 4f, 4f, w - 4f - l, 4f, p); c.drawLine(w - 4f, 4f, w - 4f, 4f + l, p)
                c.drawLine(4f, h - 4f, 4f + l, h - 4f, p); c.drawLine(4f, h - 4f, 4f, h - 4f - l, p)
                c.drawLine(w - 4f, h - 4f, w - 4f - l, h - 4f, p); c.drawLine(w - 4f, h - 4f, w - 4f, h - 4f - l, p)
            }
            StickerShape.LIGHTNING -> {
                val path = Path().apply {
                    moveTo(w * 0.58f, h * 0.06f); lineTo(w * 0.2f, h * 0.54f); lineTo(w * 0.48f, h * 0.54f)
                    lineTo(w * 0.40f, h * 0.94f); lineTo(w * 0.80f, h * 0.42f); lineTo(w * 0.52f, h * 0.42f); close()
                }
                c.drawPath(path, p)
            }
            StickerShape.CROWN -> {
                val path = Path().apply {
                    moveTo(w * 0.1f, h * 0.82f); lineTo(w * 0.1f, h * 0.3f); lineTo(w * 0.34f, h * 0.54f)
                    lineTo(w * 0.5f, h * 0.2f); lineTo(w * 0.66f, h * 0.54f); lineTo(w * 0.9f, h * 0.3f); lineTo(w * 0.9f, h * 0.82f); close()
                }
                c.drawPath(path, p)
            }
            StickerShape.MOON -> {
                val cx = w / 2f; val cy = h / 2f; val r = min(w, h) * 0.4f
                c.drawCircle(cx, cy, r, p)
                c.drawCircle(cx + r * 0.38f, cy - r * 0.14f, r * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
                })
            }
            StickerShape.SHIELD -> {
                val path = Path().apply {
                    moveTo(w / 2f, h * 0.08f); lineTo(w * 0.88f, h * 0.24f)
                    cubicTo(w * 0.88f, h * 0.62f, w * 0.72f, h * 0.82f, w / 2f, h * 0.94f)
                    cubicTo(w * 0.28f, h * 0.82f, w * 0.12f, h * 0.62f, w * 0.12f, h * 0.24f); close()
                }
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f; c.drawPath(path, p)
            }
        }
        val bytes = bitmapToPng(bmp)
        bmp.recycle()
        return bytes
    }

    // -------------------------------------------------------------------------
    // Auto-Prune Unused Assets (Fixes 238 KB / 159-asset font bloat bug!)
    // -------------------------------------------------------------------------

    fun countUnusedAssets(project: ImportedWatchProject): Pair<Int, Int> {
        val (usedFolders, usedRoots) = collectReferencedAssets(project.iwfJsonRaw)
        val unusedFolders = project.subFolderImages.keys.count { it.lowercase(Locale.US) !in usedFolders }
        val unusedRoots = project.rootImages.keys.count { IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US) !in usedRoots }
        return unusedFolders to unusedRoots
    }

    fun pruneUnusedAssets(project: ImportedWatchProject): ImportedWatchProject {
        val (usedFolders, usedRoots) = collectReferencedAssets(project.iwfJsonRaw)
        val nextSubs = project.subFolderImages.filterKeys { it.lowercase(Locale.US) in usedFolders }
        val nextRoots = project.rootImages.filterKeys { IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US) in usedRoots }
        val nextBpp = project.fontBppByName.filterKeys { it.lowercase(Locale.US) in usedFolders }

        // Rebuild font.json with only active folders
        val fontItems = nextSubs.keys.map { fn ->
            linkedMapOf<String, Any?>("name" to fn, "bpp" to (nextBpp[fn] ?: 16), "format" to "png")
        }
        val nextFontJson = IwfContainerCodec.stringifyJson(linkedMapOf<String, Any?>("item" to fontItems))
        return project.copy(
            fontJsonRaw = nextFontJson,
            rootImages = nextRoots,
            subFolderImages = nextSubs,
            fontBppByName = nextBpp
        )
    }

    private fun collectReferencedAssets(iwfJsonRaw: String): Pair<Set<String>, Set<String>> {
        val usedFolders = mutableSetOf<String>()
        val usedRoots = mutableSetOf<String>()
        val root = runCatching { IwfContainerCodec.parseJson(iwfJsonRaw) as? Map<*, *> }.getOrNull() ?: return usedFolders to usedRoots
        (root["bkground"] as? String)?.takeIf { it.isNotBlank() }?.let {
            usedRoots.add(IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US))
        }
        (root["preview"] as? String)?.takeIf { it.isNotBlank() }?.let {
            usedRoots.add(IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US))
        }
        (root["item"] as? List<*>)?.forEach { elem ->
            val m = elem as? Map<*, *> ?: return@forEach
            listOf("font", "animaicon").forEach { k ->
                (m[k] as? String)?.takeIf { it.isNotBlank() }?.let { usedFolders.add(it.lowercase(Locale.US)) }
            }
            listOf("bg", "fg", "hour", "minute", "second").forEach { k ->
                (m[k] as? String)?.takeIf { it.isNotBlank() }?.let {
                    usedRoots.add(IwfContainerCodec.stripCloudDialSuffix(it).lowercase(Locale.US))
                }
            }
        }
        return usedFolders to usedRoots
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    fun upsertFontJsonEntry(fontJsonRaw: String?, fontName: String, bpp: Int = 16): String {
        @Suppress("UNCHECKED_CAST")
        val root: LinkedHashMap<String, Any?> = fontJsonRaw?.let {
            runCatching { IwfContainerCodec.parseJson(it) as? LinkedHashMap<String, Any?> }.getOrNull()
        } ?: linkedMapOf<String, Any?>("item" to mutableListOf<Any?>())
        @Suppress("UNCHECKED_CAST")
        val list = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }
        val existing = list.indexOfFirst { (it as? Map<*, *>)?.get("name")?.toString().equals(fontName, ignoreCase = true) }
        val entry = linkedMapOf<String, Any?>("name" to fontName, "bpp" to bpp, "format" to "png")
        if (existing >= 0) list[existing] = entry else list.add(entry)
        return IwfContainerCodec.stringifyJson(root)
    }

    private fun summarizeItems(items: List<*>): List<String> = items.mapNotNull { it as? Map<*, *> }.map { m ->
        "${m["widget"]}/${m["type"]} @ (${(m["x"] as? Number)?.toInt() ?: 0},${(m["y"] as? Number)?.toInt() ?: 0})"
    }

    // Crisp 5x7 pixel-art font definitions
    private val PIXEL_5X7: Map<Char, List<String>> = mapOf(
        '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
        '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to listOf(".###.", "#...#", "....#", "..##.", ".#...", "#....", "#####"),
        '3' to listOf("####.", "....#", "....#", ".###.", "....#", "....#", "####."),
        '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to listOf(".###.", "#....", "####.", "#...#", "#...#", "#...#", ".###."),
        '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."),
        ':' to listOf(".....", "..#..", "..#..", ".....", "..#..", "..#..", "....."),
        '/' to listOf("....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."),
        '-' to listOf(".....", ".....", ".....", ".###.", ".....", ".....", "....."),
        '.' to listOf(".....", ".....", ".....", ".....", ".....", ".##..", ".##.."),
        '%' to listOf("##..#", "##.#.", "...#.", "..#..", ".#...", ".#.##", "#..##")
    )
}
