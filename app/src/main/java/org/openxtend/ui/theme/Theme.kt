package org.openxtend.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue

val LocalAppPalette = compositionLocalOf {
    val p = AppThemePreset.CYBER_OLED
    AppPalette(
        background = p.background,
        surface = p.surface,
        card = p.card,
        cardElevated = p.cardElevated,
        border = p.border,
        primary = p.primary,
        secondary = p.secondary,
        amber = p.amber,
        red = p.red,
        textPrimary = p.textPrimary,
        textSecondary = p.textSecondary
    )
}

val LocalAppThemePreset = compositionLocalOf { AppThemePreset.CYBER_OLED }

object AppTheme {
    val colors: AppPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalAppPalette.current

    val preset: AppThemePreset
        @Composable
        @ReadOnlyComposable
        get() = LocalAppThemePreset.current
}

@Composable
fun OpenXtendTheme(
    themePreset: AppThemePreset = AppThemePreset.CYBER_OLED,
    content: @Composable () -> Unit
) {
    val animSpec = tween<androidx.compose.ui.graphics.Color>(durationMillis = 360)
    val bg by animateColorAsState(themePreset.background, animSpec, label = "bg")
    val surface by animateColorAsState(themePreset.surface, animSpec, label = "surface")
    val card by animateColorAsState(themePreset.card, animSpec, label = "card")
    val cardElevated by animateColorAsState(themePreset.cardElevated, animSpec, label = "cardElev")
    val border by animateColorAsState(themePreset.border, animSpec, label = "border")
    val primary by animateColorAsState(themePreset.primary, animSpec, label = "primary")
    val secondary by animateColorAsState(themePreset.secondary, animSpec, label = "secondary")
    val amber by animateColorAsState(themePreset.amber, animSpec, label = "amber")
    val red by animateColorAsState(themePreset.red, animSpec, label = "red")
    val textPrimary by animateColorAsState(themePreset.textPrimary, animSpec, label = "textPri")
    val textSecondary by animateColorAsState(themePreset.textSecondary, animSpec, label = "textSec")

    val palette = AppPalette(
        background = bg,
        surface = surface,
        card = card,
        cardElevated = cardElevated,
        border = border,
        primary = primary,
        secondary = secondary,
        amber = amber,
        red = red,
        textPrimary = textPrimary,
        textSecondary = textSecondary
    )

    val colorScheme = darkColorScheme(
        primary = primary,
        secondary = secondary,
        tertiary = amber,
        error = red,
        background = bg,
        surface = surface,
        surfaceVariant = card,
        outline = border,
        onPrimary = bg,
        onSecondary = bg,
        onTertiary = bg,
        onBackground = textPrimary,
        onSurface = textPrimary,
        onSurfaceVariant = textSecondary
    )

    CompositionLocalProvider(
        LocalAppPalette provides palette,
        LocalAppThemePreset provides themePreset
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
