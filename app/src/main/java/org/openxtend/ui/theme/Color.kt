package org.openxtend.ui.theme

import androidx.compose.ui.graphics.Color

enum class AppThemePreset(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val background: Color,
    val surface: Color,
    val card: Color,
    val cardElevated: Color,
    val border: Color,
    val primary: Color,
    val secondary: Color,
    val amber: Color,
    val red: Color,
    val textPrimary: Color,
    val textSecondary: Color
) {
    CYBER_OLED(
        id = "cyber_oled",
        displayName = "Cyber",
        subtitle = "Obsidian & Cyan",
        background = Color(0xFF06090F),
        surface = Color(0xFF0E131D),
        card = Color(0xFF141B27),
        cardElevated = Color(0xFF1B2434),
        border = Color(0xFF232D40),
        primary = Color(0xFF22D3EE),
        secondary = Color(0xFF10B981),
        amber = Color(0xFFF59E0B),
        red = Color(0xFFFB7185),
        textPrimary = Color(0xFFF8FAFC),
        textSecondary = Color(0xFF94A3B8)
    ),
    MIDNIGHT_VIOLET(
        id = "midnight_violet",
        displayName = "Midnight",
        subtitle = "AMOLED & Violet",
        background = Color(0xFF000000),
        surface = Color(0xFF0B0A14),
        card = Color(0xFF131122),
        cardElevated = Color(0xFF1C1830),
        border = Color(0xFF2A2444),
        primary = Color(0xFFA78BFA),
        secondary = Color(0xFF38BDF8),
        amber = Color(0xFFFBBF24),
        red = Color(0xFFF472B6),
        textPrimary = Color(0xFFF5F3FF),
        textSecondary = Color(0xFFA1A1C2)
    ),
    SOLAR_EMBER(
        id = "solar_ember",
        displayName = "Solar",
        subtitle = "Carbon & Amber",
        background = Color(0xFF0B0806),
        surface = Color(0xFF140F0C),
        card = Color(0xFF1D1611),
        cardElevated = Color(0xFF271E17),
        border = Color(0xFF3A2C21),
        primary = Color(0xFFF59E0B),
        secondary = Color(0xFFFB7185),
        amber = Color(0xFFFDE047),
        red = Color(0xFFEF4444),
        textPrimary = Color(0xFFFFFBEB),
        textSecondary = Color(0xFFB8A392)
    ),
    TACTICAL_MINT(
        id = "tactical_mint",
        displayName = "Tactical",
        subtitle = "Stealth & Mint",
        background = Color(0xFF050B08),
        surface = Color(0xFF0B1510),
        card = Color(0xFF111F18),
        cardElevated = Color(0xFF182A21),
        border = Color(0xFF213B2E),
        primary = Color(0xFF34D399),
        secondary = Color(0xFF2DD4BF),
        amber = Color(0xFFFACC15),
        red = Color(0xFFFB7185),
        textPrimary = Color(0xFFECFDF5),
        textSecondary = Color(0xFF8FB3A2)
    ),
    CRIMSON_PULSE(
        id = "crimson_pulse",
        displayName = "Crimson",
        subtitle = "Graphite & Rose",
        background = Color(0xFF0B0608),
        surface = Color(0xFF140C10),
        card = Color(0xFF1E1218),
        cardElevated = Color(0xFF291921),
        border = Color(0xFF3C232F),
        primary = Color(0xFFF43F5E),
        secondary = Color(0xFFFBBF24),
        amber = Color(0xFFFB923C),
        red = Color(0xFFFF4D6D),
        textPrimary = Color(0xFFFFF1F2),
        textSecondary = Color(0xFFB899A2)
    );

    companion object {
        fun fromId(id: String?): AppThemePreset =
            entries.firstOrNull { it.id == id } ?: CYBER_OLED
    }
}

data class AppPalette(
    val background: Color,
    val surface: Color,
    val card: Color,
    val cardElevated: Color,
    val border: Color,
    val primary: Color,
    val secondary: Color,
    val amber: Color,
    val red: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

// Static default tokens kept for backward compatibility across existing composables
val DarkBackground = AppThemePreset.CYBER_OLED.background
val SurfaceDark = AppThemePreset.CYBER_OLED.surface
val SurfaceBorder = AppThemePreset.CYBER_OLED.border
val CardBackground = AppThemePreset.CYBER_OLED.card
val CardElevated = AppThemePreset.CYBER_OLED.cardElevated

val AccentCyan = AppThemePreset.CYBER_OLED.primary
val AccentGreen = AppThemePreset.CYBER_OLED.secondary
val AccentAmber = AppThemePreset.CYBER_OLED.amber
val AccentRed = AppThemePreset.CYBER_OLED.red
val TextPrimary = AppThemePreset.CYBER_OLED.textPrimary
val TextSecondary = AppThemePreset.CYBER_OLED.textSecondary
