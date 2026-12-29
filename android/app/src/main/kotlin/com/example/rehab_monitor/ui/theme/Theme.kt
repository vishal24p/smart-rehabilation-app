package com.example.rehab_monitor.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Calm, white, high-contrast Material 3 ColorScheme matching Flutter ThemeData
val RehabLightColorScheme = lightColorScheme(
    primary = Sage,
    onPrimary = SurfaceWhite,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = Ink,
    secondary = Sage,
    onSecondary = SurfaceWhite,
    secondaryContainer = PrimaryContainer,
    onSecondaryContainer = Ink,
    tertiary = Sage,
    onTertiary = SurfaceWhite,
    background = SurfaceWhite,
    onBackground = Ink,
    surface = SurfaceWhite,
    onSurface = Ink,
    surfaceVariant = PrimaryContainer,
    onSurfaceVariant = Muted,
    outline = Muted,
    outlineVariant = Line,
    error = SaturationAlert,
    onError = SurfaceWhite
)

// 16dp rounded buttons & cards matching Flutter BorderRadius.circular(16)
val RehabShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun RehabTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // Retains calm white, high-contrast, accessible UI compliant with project guidelines
    MaterialTheme(
        colorScheme = RehabLightColorScheme,
        typography = RehabTypography,
        shapes = RehabShapes,
        content = content
    )
}
