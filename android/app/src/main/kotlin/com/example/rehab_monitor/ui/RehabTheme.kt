package com.example.rehab_monitor.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

val Ink = Color(0xFF252B29)
val Muted = Color(0xFF656C68)
val Sage = Color(0xFF47664F)
val PaleSage = Color(0xFFEAF1EB)
val Border = Color(0xFFE8EBE8)
private val defaults = Typography()
private val typography = Typography(
    displayLarge = defaults.displayLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    displayMedium = defaults.displayMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    displaySmall = defaults.displaySmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    headlineLarge = defaults.headlineLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    headlineMedium = defaults.headlineMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    headlineSmall = defaults.headlineSmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleLarge = defaults.titleLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleMedium = defaults.titleMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleSmall = defaults.titleSmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    bodyLarge = defaults.bodyLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    bodyMedium = defaults.bodyMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    bodySmall = defaults.bodySmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    labelLarge = defaults.labelLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    labelMedium = defaults.labelMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    labelSmall = defaults.labelSmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
)
@Composable fun RehabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Sage, onPrimary = Color.White,
        primaryContainer = PaleSage, onPrimaryContainer = Ink, secondary = Sage, secondaryContainer = PaleSage,
        onSecondaryContainer = Ink, background = Color.White, onBackground = Ink, surface = Color.White,
        onSurface = Ink, onSurfaceVariant = Muted, outline = Border), typography = typography, content = content)
}
