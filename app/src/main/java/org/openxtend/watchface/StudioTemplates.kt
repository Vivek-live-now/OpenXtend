package org.openxtend.watchface

import android.graphics.Bitmap
import android.graphics.Color
import java.util.Locale

data class StudioTemplateSpec(
    val id: String,
    val name: String,
    val subtitle: String,
    val accentHex: String,
    val secondaryHex: String
)

/**
 * 8 additional ready-to-edit Ultimate Cloud-Dial templates (16 total with the 8 Studio presets).
 * Every template compiles directly into a clean, lean `ImportedWatchProject` ready for
 * drag-editing, photo swapping, font/color changes, or instant flashing to `boAt Xtend (ID206)`.
 */
object StudioTemplates {

    val TEMPLATES: List<StudioTemplateSpec> = listOf(
        StudioTemplateSpec("jarvis_hud", "J.A.R.V.I.S.", "Arc Reactor HUD", "#22D3EE", "#FFD54F"),
        StudioTemplateSpec("arabic_photo", "Arabic 1–12", "Photo + Crisp Nums", "#FFFFFF", "#FB7185"),
        StudioTemplateSpec("neon_hybrid", "Neon Hybrid", "Glow hands + Pixel", "#22D3EE", "#FB7185"),
        StudioTemplateSpec("led_matrix", "LED Matrix Pro", "Dots + Cyber Grid", "#10B981", "#22D3EE"),
        StudioTemplateSpec("luxury_roman", "Roman Gold", "Classic Sword hands", "#FFD54F", "#F8FAFC"),
        StudioTemplateSpec("diver_photo", "Diver Night", "Arrow hands + Lume", "#38BDF8", "#FDE047"),
        StudioTemplateSpec("chrono_sport", "Chrono Sport", "Subdials + Fitness", "#F97316", "#F8FAFC"),
        StudioTemplateSpec("lcd_casio", "LCD Retro", "7-Segment Classic", "#A3E635", "#22C55E"),
        StudioTemplateSpec("bauhaus_clean", "Bauhaus Dots", "Minimal Thin needle", "#F8FAFC", "#FB7185"),
        StudioTemplateSpec("hollow_neon", "Hollow Neon", "Outline Glow Digits", "#A78BFA", "#38BDF8"),
        StudioTemplateSpec("clean_blank", "Clean Blank", "Start from scratch", "#22D3EE", "#F8FAFC")
    )

    fun buildTemplateProject(
        templateId: String,
        customPhoto: Bitmap? = null
    ): ImportedWatchProject {
        val spec = TEMPLATES.firstOrNull { it.id == templateId } ?: TEMPLATES.first()
        val pri = Color.parseColor(spec.accentHex)
        val sec = Color.parseColor(spec.secondaryHex)
        val bgPng = if (customPhoto != null) {
            WatchFaceAssetStudio.cropResizeToPng(customPhoto, 240, 280)
        } else {
            val pattern = when (templateId) {
                "led_matrix", "hollow_neon" -> BgPatternStyle.CYBER_GRID
                "lcd_casio" -> BgPatternStyle.SOLID
                "chrono_sport" -> BgPatternStyle.CARBON
                "bauhaus_clean" -> BgPatternStyle.SOLID
                else -> BgPatternStyle.RADIAL_GLOW
            }
            val top = when (templateId) {
                "lcd_casio" -> Color.rgb(18, 28, 16)
                "luxury_roman" -> Color.rgb(28, 22, 16)
                "bauhaus_clean" -> Color.rgb(16, 18, 22)
                "chrono_sport" -> Color.rgb(24, 18, 14)
                else -> Color.rgb(14, 22, 38)
            }
            val bot = if (templateId == "lcd_casio") Color.rgb(10, 18, 10) else Color.rgb(4, 6, 12)
            WatchFaceAssetStudio.generateBackgroundPng(240, 280, pattern, top, bot, pri)
        }

        val baseItems = mutableListOf<LinkedHashMap<String, Any?>>()
        fun addTextWidget(type: String, x: Int, y: Int, w: Int, h: Int, align: String = "center") {
            val map = linkedMapOf<String, Any?>(
                "widget" to "custom",
                "type" to type,
                "x" to x, "y" to y, "w" to w, "h" to h,
                "align" to align,
                "fgcolor" to String.format(Locale.US, "0xFF%06X", pri and 0xFFFFFF),
                "fgrender" to "0x0",
                "font" to "",
                "fontnum" to when (type) {
                    "week" -> 7
                    "month" -> 12
                    "apm" -> 2
                    "weather" -> 13
                    "date", "distance", "battery", "time" -> 11
                    else -> 10
                }
            )
            when (type) {
                "week" -> map["style"] = 0
                "date" -> map["style"] = 1
                "weather" -> map["style"] = 2
            }
            baseItems.add(map)
        }

        when (templateId) {
            "jarvis_hud" -> {
                addTextWidget("date", 10, 10, 70, 16, "left")
                addTextWidget("week", 90, 10, 60, 16, "center")
                addTextWidget("battery", 170, 10, 58, 16, "right")
                addTextWidget("time", 42, 198, 156, 36, "center")
                addTextWidget("step", 12, 248, 66, 16, "left")
                addTextWidget("heartrate", 96, 248, 48, 16, "center")
                addTextWidget("weather", 168, 248, 60, 16, "right")
            }
            "arabic_photo" -> {
                addTextWidget("date", 90, 206, 60, 18, "center")
            }
            "clean_blank" -> {
                addTextWidget("time", 24, 96, 192, 64, "center")
            }
            "neon_hybrid" -> {
                addTextWidget("date", 12, 12, 70, 18, "left")
                addTextWidget("week", 92, 12, 56, 18, "center")
                addTextWidget("battery", 172, 12, 56, 18, "right")
                addTextWidget("hour", 14, 46, 86, 44, "left")
                addTextWidget("min", 140, 166, 86, 44, "right")
                addTextWidget("second", 92, 206, 56, 26, "center")
                addTextWidget("step", 16, 246, 68, 18, "left")
                addTextWidget("heartrate", 96, 246, 48, 18, "center")
                addTextWidget("calorie", 162, 246, 62, 18, "right")
            }
            "led_matrix", "hollow_neon", "lcd_casio" -> {
                addTextWidget("date", 16, 18, 76, 20, "left")
                addTextWidget("week", 98, 18, 52, 20, "center")
                addTextWidget("battery", 172, 18, 52, 20, "right")
                addTextWidget("time", 12, 86, 216, 68, "center")
                addTextWidget("second", 156, 158, 60, 28, "right")
                addTextWidget("weather", 22, 162, 68, 22, "left")
                addTextWidget("step", 18, 236, 72, 20, "left")
                addTextWidget("heartrate", 98, 236, 50, 20, "center")
                addTextWidget("calorie", 162, 236, 60, 20, "right")
            }
            "luxury_roman", "diver_photo", "bauhaus_clean" -> {
                addTextWidget("date", 146, 130, 58, 18, "center")
                addTextWidget("battery", 92, 222, 56, 18, "center")
            }
            "chrono_sport" -> {
                addTextWidget("date", 90, 14, 60, 18, "center")
                addTextWidget("step", 18, 242, 68, 18, "left")
                addTextWidget("heartrate", 96, 242, 48, 18, "center")
                addTextWidget("battery", 174, 242, 50, 18, "right")
            }
        }

        val rootMap = linkedMapOf<String, Any?>(
            "version" to 1,
            "clouddialversion" to 3,
            "preview" to "preview.png",
            "name" to spec.name.lowercase(Locale.US).replace(' ', '_'),
            "author" to "OpenXtend",
            "description" to "ID206",
            "deviceId" to "ID206",
            "bkground" to "bg.png",
            "item" to baseItems
        )

        var proj = ImportedWatchProject(
            projectName = spec.name.lowercase(Locale.US).replace(' ', '_'),
            sourceDeviceId = "ID206",
            sourceWidth = 240,
            sourceHeight = 280,
            iwfJsonRaw = IwfContainerCodec.stringifyJson(rootMap),
            iwf1JsonRaw = null,
            fontJsonRaw = """{"item":[]}""",
            rootImages = mapOf("bg.png" to bgPng),
            subFolderImages = emptyMap(),
            fontBppByName = emptyMap(),
            widgetSummaries = baseItems.map { "${it["widget"]}/${it["type"]}" },
            warnings = emptyList()
        )

        // Apply crisp font pack
        val fontStyle = when (templateId) {
            "jarvis_hud" -> StudioFontStyle.CONDENSED_TALL
            "neon_hybrid" -> StudioFontStyle.RETRO_PIXEL
            "led_matrix" -> StudioFontStyle.DOT_MATRIX
            "luxury_roman", "arabic_photo" -> StudioFontStyle.SERIF_CLASSIC
            "diver_photo" -> StudioFontStyle.BOLD_SANS
            "chrono_sport" -> StudioFontStyle.CONDENSED_TALL
            "lcd_casio" -> StudioFontStyle.LCD_DIGITAL
            "bauhaus_clean" -> StudioFontStyle.MINIMAL_THIN
            "hollow_neon" -> StudioFontStyle.NEON_OUTLINE
            else -> StudioFontStyle.BOLD_SANS
        }
        val useGlow = templateId in setOf("jarvis_hud", "neon_hybrid", "led_matrix", "hollow_neon", "lcd_casio")
        val timeH = when (templateId) {
            "jarvis_hud" -> 34
            "neon_hybrid" -> 42
            "led_matrix", "hollow_neon", "lcd_casio", "clean_blank" -> 54
            else -> 36
        }
        proj = WatchFaceAssetStudio.applyFontToWidgets(
            project = proj,
            widgetIndices = baseItems.indices.toList(),
            style = fontStyle,
            primaryColor = pri,
            secondaryColor = sec,
            glyphHeight = timeH,
            glow = useGlow
        )

        // Add analog dial + hands for hybrid/analog templates
        val analogSpec: Triple<AnalogDialStyle, AnalogHandStyle, Int>? = when (templateId) {
            "jarvis_hud" -> Triple(AnalogDialStyle.ARC_REACTOR, AnalogHandStyle.ARC_BLADE, Color.rgb(255, 213, 79))
            "arabic_photo" -> Triple(AnalogDialStyle.ARABIC_12, AnalogHandStyle.DAUPHINE, Color.WHITE)
            "neon_hybrid" -> Triple(AnalogDialStyle.NONE, AnalogHandStyle.NEON_GLOW, Color.rgb(16, 185, 129))
            "luxury_roman" -> Triple(AnalogDialStyle.CLASSIC_ROMAN, AnalogHandStyle.DAUPHINE, pri)
            "diver_photo" -> Triple(AnalogDialStyle.DIVER_BEZEL, AnalogHandStyle.DIVER_ARROW, pri)
            "chrono_sport" -> Triple(AnalogDialStyle.CHRONOGRAPH, AnalogHandStyle.BATON, sec)
            "bauhaus_clean" -> Triple(AnalogDialStyle.BAUHAUS_DOTS, AnalogHandStyle.NEEDLE_THIN, pri)
            else -> null
        }
        if (analogSpec != null) {
            proj = WatchFaceAssetStudio.applyAnalogKitToProject(
                project = proj,
                dialStyle = analogSpec.first,
                hourStyle = analogSpec.second,
                minStyle = analogSpec.second,
                secStyle = if (templateId == "neon_hybrid") AnalogHandStyle.NEON_GLOW else AnalogHandStyle.LOLLIPOP,
                dialColor = pri,
                hourColor = if (templateId == "neon_hybrid") pri else Color.WHITE,
                minColor = analogSpec.third,
                secColor = sec,
                capColor = Color.rgb(255, 213, 79),
                includeSecond = true,
                stampOnExistingBg = true,
                bgTop = Color.rgb(14, 22, 38),
                bgBottom = Color.rgb(4, 6, 12),
                bgDimAlpha = if (customPhoto != null) 0.25f else 0f
            )
        }
        return WatchFaceAssetStudio.pruneUnusedAssets(proj)
    }
}
