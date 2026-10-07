package com.example.rehab_monitor.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.example.rehab_monitor.R

val Ink = Color(0xFF252B29)
val Muted = Color(0xFF656C68)
val Sage = Color(0xFF47664F)
val PaleSage = Color(0xFFEAF1EB)
val Border = Color(0xFFE8EBE8)
private val manrope = FontFamily(Font(R.font.manrope))
private val defaults = Typography()
private val typography = Typography(
    displayLarge = defaults.displayLarge.copy(fontFamily = manrope), displayMedium = defaults.displayMedium.copy(fontFamily = manrope),
    displaySmall = defaults.displaySmall.copy(fontFamily = manrope), headlineLarge = defaults.headlineLarge.copy(fontFamily = manrope),
    headlineMedium = defaults.headlineMedium.copy(fontFamily = manrope), headlineSmall = defaults.headlineSmall.copy(fontFamily = manrope),
    titleLarge = defaults.titleLarge.copy(fontFamily = manrope), titleMedium = defaults.titleMedium.copy(fontFamily = manrope),
    titleSmall = defaults.titleSmall.copy(fontFamily = manrope), bodyLarge = defaults.bodyLarge.copy(fontFamily = manrope),
    bodyMedium = defaults.bodyMedium.copy(fontFamily = manrope), bodySmall = defaults.bodySmall.copy(fontFamily = manrope),
    labelLarge = defaults.labelLarge.copy(fontFamily = manrope), labelMedium = defaults.labelMedium.copy(fontFamily = manrope),
    labelSmall = defaults.labelSmall.copy(fontFamily = manrope),
)
@Composable fun RehabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Sage, onPrimary = Color.White,
        primaryContainer = PaleSage, onPrimaryContainer = Ink, secondary = Sage, secondaryContainer = PaleSage,
        onSecondaryContainer = Ink, background = Color.White, onBackground = Ink, surface = Color.White,
        onSurface = Ink, onSurfaceVariant = Muted, outline = Border), typography = typography, content = content)
}
