package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val NegarDarkColorScheme = darkColorScheme(
    primary = TextPrimaryDark,
    onPrimary = ObsidianBg,
    primaryContainer = ObsidianElevated,
    onPrimaryContainer = TextPrimaryDark,
    secondary = MinimalAccentDark,
    onSecondary = Color(0xFF04221E),
    secondaryContainer = Color(0xFF102825),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = MinimalWarning,
    onTertiary = Color(0xFF261700),
    tertiaryContainer = MinimalWarningBgDark,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = MinimalDanger,
    onError = Color(0xFFFFFFFF),
    errorContainer = MinimalDangerBgDark,
    onErrorContainer = Color(0xFFFECDD3),
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = ObsidianElevated,
    surfaceContainerHighest = Color(0xFF202630),
    outline = ObsidianBorder,
    outlineVariant = ObsidianHairline
)

private val NegarLightColorScheme = lightColorScheme(
    primary = TextPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = PaperElevated,
    onPrimaryContainer = TextPrimaryLight,
    secondary = MinimalAccentLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6F4F1),
    onSecondaryContainer = Color(0xFF0A3A35),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF4C0519),
    background = PaperBg,
    onBackground = TextPrimaryLight,
    surface = PaperSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = PaperElevated,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = PaperSurface,
    surfaceContainerLow = PaperSurface,
    surfaceContainer = PaperCard,
    surfaceContainerHigh = PaperElevated,
    surfaceContainerHighest = Color(0xFFE8E8EC),
    outline = PaperBorder,
    outlineVariant = PaperHairline
)

val NegarShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

@Composable
fun NegarTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NegarDarkColorScheme else NegarLightColorScheme
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NegarTypography,
            shapes = NegarShapes,
            content = content
        )
    }
}
