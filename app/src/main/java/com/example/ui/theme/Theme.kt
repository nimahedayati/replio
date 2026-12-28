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
    primary = CyanElectric,
    onPrimary = Color(0xFF041A22),
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = CyanOnContainerDark,
    secondary = TealMint,
    onSecondary = Color(0xFF052420),
    secondaryContainer = TealContainerDark,
    onSecondaryContainer = TealOnContainerDark,
    tertiary = AmberWarm,
    onTertiary = Color(0xFF2B1C00),
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberOnContainerDark,
    error = CoralError,
    onError = Color(0xFF2C0610),
    errorContainer = CoralContainerDark,
    onErrorContainer = Color(0xFFFFD8DF),
    background = SlateVoid,
    onBackground = InkPrimaryDark,
    surface = SlateSurface,
    onSurface = InkPrimaryDark,
    surfaceVariant = SlateSurfaceContainer,
    onSurfaceVariant = InkSecondaryDark,
    surfaceContainerLowest = SlateVoid,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceContainer,
    surfaceContainerHigh = SlateSurfaceHigh,
    surfaceContainerHighest = Color(0xFF22364C),
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle
)

private val NegarLightColorScheme = lightColorScheme(
    primary = CyanPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = CyanContainerLight,
    onPrimaryContainer = Color(0xFF002F38),
    secondary = TealSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = TealContainerLight,
    onSecondaryContainer = Color(0xFF073632),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF4C0519),
    background = CloudBg,
    onBackground = InkPrimaryLight,
    surface = CloudSurface,
    onSurface = InkPrimaryLight,
    surfaceVariant = CloudContainer,
    onSurfaceVariant = InkSecondaryLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF9FCFE),
    surfaceContainer = CloudContainer,
    surfaceContainerHigh = CloudContainerHigh,
    surfaceContainerHighest = Color(0xFFD5E3EE),
    outline = CloudOutline,
    outlineVariant = Color(0xFFDBE7F0)
)

val NegarShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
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
