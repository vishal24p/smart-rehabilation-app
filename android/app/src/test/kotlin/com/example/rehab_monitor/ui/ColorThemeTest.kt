package com.example.rehab_monitor.ui

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rehab_monitor.ui.theme.BorderSubtle
import com.example.rehab_monitor.ui.theme.DarkGreen
import com.example.rehab_monitor.ui.theme.FallbackSurface
import com.example.rehab_monitor.ui.theme.Ink
import com.example.rehab_monitor.ui.theme.Line
import com.example.rehab_monitor.ui.theme.Muted
import com.example.rehab_monitor.ui.theme.PrimaryContainer
import com.example.rehab_monitor.ui.theme.RehabLightColorScheme
import com.example.rehab_monitor.ui.theme.RehabShapes
import com.example.rehab_monitor.ui.theme.RehabTypography
import com.example.rehab_monitor.ui.theme.Sage
import com.example.rehab_monitor.ui.theme.SaturationAlert
import com.example.rehab_monitor.ui.theme.SurfaceWhite
import com.example.rehab_monitor.ui.theme.TargetRomArc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class ColorThemeTest {

    private fun channelLuminance(value: Float): Double {
        val c = value.toDouble()
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(color: Color): Double {
        return 0.2126 * channelLuminance(color.red) +
               0.7152 * channelLuminance(color.green) +
               0.0722 * channelLuminance(color.blue)
    }

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun testExactColorTokenValues() {
        assertEquals(Color(0xFF47664F), Sage)
        assertEquals(Color(0xFF252B29), Ink)
        assertEquals(Color(0xFF656C68), Muted)
        assertEquals(Color(0xFFE8EBE8), Line)
        assertEquals(Color(0xFFFFFFFF), SurfaceWhite)
        assertEquals(Color(0xFFEAF1EB), PrimaryContainer)
        assertEquals(Color(0xFFE5E4DE), FallbackSurface)
        assertEquals(Color(0xFFCCD2CC), BorderSubtle)
        assertEquals(Color(0xFF263A32), DarkGreen)
        assertEquals(Color(0xFFE8EFEA), TargetRomArc)
        assertEquals(Color(0xFFD32F2F), SaturationAlert)

        // Also assert raw 32-bit ARGB hex values via (value shr 32)
        assertEquals(0xFF47664FUL, Sage.value shr 32)
        assertEquals(0xFF252B29UL, Ink.value shr 32)
        assertEquals(0xFF656C68UL, Muted.value shr 32)
        assertEquals(0xFFE8EBE8UL, Line.value shr 32)
        assertEquals(0xFFFFFFFFUL, SurfaceWhite.value shr 32)
        assertEquals(0xFFEAF1EBUL, PrimaryContainer.value shr 32)
        assertEquals(0xFFE5E4DEUL, FallbackSurface.value shr 32)
        assertEquals(0xFFCCD2CCUL, BorderSubtle.value shr 32)
        assertEquals(0xFF263A32UL, DarkGreen.value shr 32)
        assertEquals(0xFFE8EFEAUL, TargetRomArc.value shr 32)
        assertEquals(0xFFD32F2FUL, SaturationAlert.value shr 32)
    }

    @Test
    fun testWcagAaaContrastStandards() {
        val inkOnWhite = contrastRatio(Ink, SurfaceWhite)
        // Verify requirement: Ink on Surface meets WCAG AAA 13.5:1 standard (actual ~14.42:1)
        assertTrue("Ink on White contrast must exceed 13.5:1, was $inkOnWhite", inkOnWhite >= 13.5)

        val inkOnContainer = contrastRatio(Ink, PrimaryContainer)
        assertTrue("Ink on PrimaryContainer must exceed 7.0:1 (AAA), was $inkOnContainer", inkOnContainer >= 7.0)

        val sageOnWhite = contrastRatio(Sage, SurfaceWhite)
        assertTrue("Sage on White must exceed 4.5:1 (AA / AAA large), was $sageOnWhite", sageOnWhite >= 4.5)

        val whiteOnSage = contrastRatio(SurfaceWhite, Sage)
        assertTrue("White on Sage must exceed 4.5:1 (AA / AAA large), was $whiteOnSage", whiteOnSage >= 4.5)

        val mutedOnWhite = contrastRatio(Muted, SurfaceWhite)
        assertTrue("Muted on White must exceed 4.5:1 (AA), was $mutedOnWhite", mutedOnWhite >= 4.5)
    }

    @Test
    fun testMaterial3ColorSchemeMapping() {
        assertEquals(Sage, RehabLightColorScheme.primary)
        assertEquals(SurfaceWhite, RehabLightColorScheme.onPrimary)
        assertEquals(PrimaryContainer, RehabLightColorScheme.primaryContainer)
        assertEquals(Ink, RehabLightColorScheme.onPrimaryContainer)
        assertEquals(SurfaceWhite, RehabLightColorScheme.surface)
        assertEquals(Ink, RehabLightColorScheme.onSurface)
        assertEquals(Muted, RehabLightColorScheme.onSurfaceVariant)
        assertEquals(Muted, RehabLightColorScheme.outline)
        assertEquals(Line, RehabLightColorScheme.outlineVariant)
    }

    @Test
    fun testRehabShapes16dpButtonsAndCards() {
        val largeShape = RehabShapes.large as RoundedCornerShape
        val size = Size(100f, 100f)
        val density1 = Density(1f)
        val density2 = Density(2f)

        // 1. Verify 1x density: 16.dp evaluates to 16f pixels across all four corners
        assertEquals(16f, largeShape.topStart.toPx(size, density1), 0.001f)
        assertEquals(16f, largeShape.topEnd.toPx(size, density1), 0.001f)
        assertEquals(16f, largeShape.bottomStart.toPx(size, density1), 0.001f)
        assertEquals(16f, largeShape.bottomEnd.toPx(size, density1), 0.001f)

        // 2. Verify 2x density scaling: 16.dp evaluates to 32f pixels across all four corners
        assertEquals(32f, largeShape.topStart.toPx(size, density2), 0.001f)
        assertEquals(32f, largeShape.topEnd.toPx(size, density2), 0.001f)
        assertEquals(32f, largeShape.bottomStart.toPx(size, density2), 0.001f)
        assertEquals(32f, largeShape.bottomEnd.toPx(size, density2), 0.001f)

        // 3. Verify structural equality: All four corners are CornerSize(16.dp)
        val expectedCorner = CornerSize(16.dp)
        assertEquals(expectedCorner, largeShape.topStart)
        assertEquals(expectedCorner, largeShape.topEnd)
        assertEquals(expectedCorner, largeShape.bottomStart)
        assertEquals(expectedCorner, largeShape.bottomEnd)

        // 4. Verify complete RehabShapes scale consistency
        val smallShape = RehabShapes.small as RoundedCornerShape
        val mediumShape = RehabShapes.medium as RoundedCornerShape
        val extraLargeShape = RehabShapes.extraLarge as RoundedCornerShape

        assertEquals(8f, smallShape.topStart.toPx(size, density1), 0.001f)
        assertEquals(12f, mediumShape.topStart.toPx(size, density1), 0.001f)
        assertEquals(24f, extraLargeShape.topStart.toPx(size, density1), 0.001f)
    }

    @Test
    fun testTypographyScaleHierarchy() {
        assertEquals(57.sp, RehabTypography.displayLarge.fontSize)
        assertEquals(36.sp, RehabTypography.displaySmall.fontSize)
        assertEquals(32.sp, RehabTypography.headlineLarge.fontSize)
        assertEquals(28.sp, RehabTypography.headlineMedium.fontSize)
        assertEquals(24.sp, RehabTypography.headlineSmall.fontSize)
        assertEquals(22.sp, RehabTypography.titleLarge.fontSize)
        assertEquals(16.sp, RehabTypography.titleMedium.fontSize)
        assertEquals(16.sp, RehabTypography.bodyLarge.fontSize)
        assertEquals(14.sp, RehabTypography.bodyMedium.fontSize)
        assertEquals(14.sp, RehabTypography.labelLarge.fontSize)
    }
}
