package org.openxtend.watchface

enum class WatchFacePreset(val displayName: String, val subtitle: String) {
    NEKO_PEEK("Neko Peek", "Designer cat"),
    SAIYAN_POWER("Saiyan Aura", "Animated ki HUD"),
    BEAM_PLUSHIE("Mochi Beam", "Kawaii spotlight"),
    PHOTO_STUDIO("Photo Dial", "wallpaper.z"),
    CYBER_OLED("Cyber OLED", "Neon stacked"),
    MINIMAL_ANALOG("Minimal Analog", "Precision dial"),
    FITNESS_HUD("Fitness HUD", "Telemetry grid"),
    SOLAR_AMBER("Solar Amber", "Warm tactical")
}

enum class WatchFaceStyle(val displayName: String) {
    DESIGNER_SHOWCASE("Neko Designer"),
    SAIYAN_AURA("Saiyan Aura"),
    KAWAII_BEAM("Mochi Beam"),
    PHOTO_WALLPAPER("Photo Wallpaper"),
    DIGITAL_STACKED("Digital Stacked"),
    DIGITAL_CENTER("Digital Center"),
    ANALOG_CLASSIC("Analog Classic"),
    HUD_TACTICAL("HUD Tactical")
}

enum class WatchFaceWidget(val displayName: String, val shortLabel: String) {
    DATE("Date", "DATE"),
    STEPS("Steps", "STP"),
    HEART_RATE("Heart Rate", "HR"),
    BATTERY("Battery", "BAT"),
    WEATHER("Weather", "WX"),
    CALORIES("Calories", "CAL"),
    DISTANCE("Distance", "DST")
}

data class WatchFaceConfig(
    val name: String,
    val preset: WatchFacePreset,
    val style: WatchFaceStyle,
    val primaryColorHex: String,
    val secondaryColorHex: String,
    val bgTopHex: String,
    val bgBottomHex: String,
    val showSeconds: Boolean,
    val is24Hour: Boolean,
    val enabledWidgets: Set<WatchFaceWidget>,
    val customLabel: String,
    val sizePx: Int = 240,
    val animateArtwork: Boolean = false,
    val photoPosition: Int = 0, // Legacy 0=Top, 1=Center, 2=Bottom
    val wallpaperGridLocation: Int = 8, // V3 0x0032: 1..9 (3x3 grid), 55 (center vertical); 0 is invalid
    val wallpaperWidgetType: Int = 1,   // 1=Week/Date, 2=Steps, 3=Distance, 4=Calories, 5=HR, 6=Battery
    val wallpaperHideWidget: Boolean = false,
    val analogDialStyleId: String = "minimal",
    val analogHandStyleId: String = "dauphine",
    val analogBgDim: Float = 0.25f
)

/**
 * Returns the 8 built-in, high-contrast 240x240 OLED watch face presets.
 */
fun presetConfigs(): List<WatchFaceConfig> = listOf(
    WatchFaceConfig(
        name = "Neko Peek",
        preset = WatchFacePreset.NEKO_PEEK,
        style = WatchFaceStyle.DESIGNER_SHOWCASE,
        primaryColorHex = "#FFD54F",
        secondaryColorHex = "#FF8A80",
        bgTopHex = "#1E1028",
        bgBottomHex = "#07040E",
        showSeconds = true,
        is24Hour = true,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY,
            WatchFaceWidget.CALORIES
        ),
        customLabel = "NEKO",
        sizePx = 240,
        animateArtwork = false
    ),
    WatchFaceConfig(
        name = "Saiyan Aura",
        preset = WatchFacePreset.SAIYAN_POWER,
        style = WatchFaceStyle.SAIYAN_AURA,
        primaryColorHex = "#76FF03",
        secondaryColorHex = "#FFB300",
        bgTopHex = "#040F05",
        bgBottomHex = "#000000",
        showSeconds = true,
        is24Hour = false,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY,
            WatchFaceWidget.WEATHER,
            WatchFaceWidget.CALORIES,
            WatchFaceWidget.DISTANCE
        ),
        customLabel = "Z POWER",
        sizePx = 240,
        animateArtwork = false
    ),
    WatchFaceConfig(
        name = "Mochi Beam",
        preset = WatchFacePreset.BEAM_PLUSHIE,
        style = WatchFaceStyle.KAWAII_BEAM,
        primaryColorHex = "#FF9EBB",
        secondaryColorHex = "#FFF3F7",
        bgTopHex = "#0D0E14",
        bgBottomHex = "#040508",
        showSeconds = false,
        is24Hour = true,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY,
            WatchFaceWidget.WEATHER
        ),
        customLabel = "MOCHI",
        sizePx = 240
    ),
    WatchFaceConfig(
        name = "Photo Dial",
        preset = WatchFacePreset.PHOTO_STUDIO,
        style = WatchFaceStyle.PHOTO_WALLPAPER,
        primaryColorHex = "#00E5FF",
        secondaryColorHex = "#F0F4F8",
        bgTopHex = "#10203A",
        bgBottomHex = "#070912",
        showSeconds = true,
        is24Hour = false,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY
        ),
        customLabel = "MOMENT",
        sizePx = 240,
        photoPosition = 2
    ),
    WatchFaceConfig(
        name = "Cyber OLED",
        preset = WatchFacePreset.CYBER_OLED,
        style = WatchFaceStyle.DIGITAL_STACKED,
        primaryColorHex = "#00E5FF",
        secondaryColorHex = "#F0F4F8",
        bgTopHex = "#04080F",
        bgBottomHex = "#000000",
        showSeconds = true,
        is24Hour = true,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY
        ),
        customLabel = "OPENXTEND",
        sizePx = 240
    ),
    WatchFaceConfig(
        name = "Minimal Analog",
        preset = WatchFacePreset.MINIMAL_ANALOG,
        style = WatchFaceStyle.ANALOG_CLASSIC,
        primaryColorHex = "#F0F4F8",
        secondaryColorHex = "#00E5FF",
        bgTopHex = "#0A0D12",
        bgBottomHex = "#020305",
        showSeconds = true,
        is24Hour = true,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.BATTERY
        ),
        customLabel = "XTEND",
        sizePx = 240
    ),
    WatchFaceConfig(
        name = "Fitness HUD",
        preset = WatchFacePreset.FITNESS_HUD,
        style = WatchFaceStyle.HUD_TACTICAL,
        primaryColorHex = "#00E676",
        secondaryColorHex = "#00E5FF",
        bgTopHex = "#050F0B",
        bgBottomHex = "#000000",
        showSeconds = true,
        is24Hour = false,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.HEART_RATE,
            WatchFaceWidget.BATTERY,
            WatchFaceWidget.WEATHER
        ),
        customLabel = "PULSE OS",
        sizePx = 240
    ),
    WatchFaceConfig(
        name = "Solar Amber",
        preset = WatchFacePreset.SOLAR_AMBER,
        style = WatchFaceStyle.DIGITAL_CENTER,
        primaryColorHex = "#FFB300",
        secondaryColorHex = "#FFE082",
        bgTopHex = "#140D02",
        bgBottomHex = "#000000",
        showSeconds = false,
        is24Hour = true,
        enabledWidgets = setOf(
            WatchFaceWidget.DATE,
            WatchFaceWidget.STEPS,
            WatchFaceWidget.BATTERY,
            WatchFaceWidget.WEATHER
        ),
        customLabel = "SOLAR",
        sizePx = 240
    )
)

fun presetConfig(preset: WatchFacePreset): WatchFaceConfig =
    presetConfigs().first { it.preset == preset }
