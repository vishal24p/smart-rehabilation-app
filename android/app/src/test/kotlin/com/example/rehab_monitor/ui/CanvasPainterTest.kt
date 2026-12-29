package com.example.rehab_monitor.ui

import androidx.compose.ui.geometry.Offset
import com.example.rehab_monitor.ui.components.AxisPainterGeometry
import com.example.rehab_monitor.ui.components.HeelGraphGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasPainterTest {

    private val eps = 0.001f

    // -------------------------------------------------------------
    // HeelGraphCanvas & HeelGraphGeometry Tests
    // -------------------------------------------------------------

    @Test
    fun testHeelGraphCoordinateNormalizationAndClamping() {
        val width = 200f
        val height = 100f

        // Bottom point (value = 0.0f -> y = height)
        val pt0 = HeelGraphGeometry.mapPoint(0, 10, 0.0f, width, height, 10)
        assertEquals(100f, pt0.y, eps)

        // Mid point (value = 0.5f -> y = height / 2)
        val ptMid = HeelGraphGeometry.mapPoint(5, 10, 0.5f, width, height, 10)
        assertEquals(50f, ptMid.y, eps)

        // Top point (value = 1.0f -> y = 0)
        val pt1 = HeelGraphGeometry.mapPoint(9, 10, 1.0f, width, height, 10)
        assertEquals(0f, pt1.y, eps)

        // Out-of-bounds negative value clamped to bottom
        val ptNeg = HeelGraphGeometry.mapPoint(0, 10, -0.2f, width, height, 10)
        assertEquals(100f, ptNeg.y, eps)

        // Out-of-bounds overshoot value clamped to top
        val ptOver = HeelGraphGeometry.mapPoint(9, 10, 1.5f, width, height, 10)
        assertEquals(0f, ptOver.y, eps)
    }

    @Test
    fun testHeelGraphTimelineXMappingAndCapacity() {
        val width = 1000f
        val height = 200f
        val capacity = 100

        // Single sample always maps to right edge
        val singlePt = HeelGraphGeometry.mapPoint(0, 1, 0.5f, width, height, capacity)
        assertEquals(width, singlePt.x, eps)

        // 100 samples: index 0 (oldest) maps to x = 0f
        val oldestPt = HeelGraphGeometry.mapPoint(0, 100, 0.5f, width, height, capacity)
        assertEquals(0f, oldestPt.x, eps)

        // Index 99 (newest) maps to x = width
        val newestPt = HeelGraphGeometry.mapPoint(99, 100, 0.5f, width, height, capacity)
        assertEquals(width, newestPt.x, eps)

        // Index 49 (midpoint of full buffer) maps to ~50% width
        val midPt = HeelGraphGeometry.mapPoint(49, 100, 0.5f, width, height, capacity)
        assertEquals(width * (49f / 99f), midPt.x, 0.1f)
    }

    @Test
    fun testHeelGraphSaturationDetectionAndWarningLine() {
        val threshold = 0.95f
        val height = 400f

        assertFalse(HeelGraphGeometry.isSaturated(0.94f, threshold))
        assertTrue(HeelGraphGeometry.isSaturated(0.95f, threshold))
        assertTrue(HeelGraphGeometry.isSaturated(0.99f, threshold))
        assertTrue(HeelGraphGeometry.isSaturated(1.0f, threshold))

        val expectedSatY = (1.0f - threshold) * height // 0.05 * 400 = 20f
        assertEquals(20f, HeelGraphGeometry.saturationY(threshold, height), eps)
    }

    @Test
    fun testHeelGraphNaNAndInfinitySanitizationInMapPoint() {
        val width = 400f
        val height = 200f
        val capacity = 100

        // 1. Float.NaN with totalPoints <= 1 (single-point buffer)
        val nanSingle = HeelGraphGeometry.mapPoint(0, 1, Float.NaN, width, height, capacity)
        assertFalse("Single point X must not be NaN", nanSingle.x.isNaN())
        assertFalse("Single point Y must not be NaN", nanSingle.y.isNaN())
        assertEquals("Single point X maps to width", width, nanSingle.x, eps)
        assertEquals("NaN value defaults to 0f, mapping to bottom of canvas (y = height)", height, nanSingle.y, eps)

        // 2. Float.NaN with full buffer
        val nanMid = HeelGraphGeometry.mapPoint(50, 100, Float.NaN, width, height, capacity)
        assertFalse("Buffer point X must not be NaN", nanMid.x.isNaN())
        assertFalse("Buffer point Y must not be NaN", nanMid.y.isNaN())
        assertEquals("NaN value defaults to 0f, mapping to bottom of canvas (y = height)", height, nanMid.y, eps)

        // 3. Float.POSITIVE_INFINITY with single point and buffer
        val posInfSingle = HeelGraphGeometry.mapPoint(0, 1, Float.POSITIVE_INFINITY, width, height, capacity)
        assertFalse("Y must not be NaN for +Infinity", posInfSingle.y.isNaN())
        assertEquals("+Infinity clamps to 1f, mapping to top of canvas (y = 0f)", 0f, posInfSingle.y, eps)

        val posInfMid = HeelGraphGeometry.mapPoint(50, 100, Float.POSITIVE_INFINITY, width, height, capacity)
        assertFalse("Y must not be NaN for +Infinity", posInfMid.y.isNaN())
        assertEquals("+Infinity clamps to 1f, mapping to top of canvas (y = 0f)", 0f, posInfMid.y, eps)

        // 4. Float.NEGATIVE_INFINITY with single point and buffer
        val negInfSingle = HeelGraphGeometry.mapPoint(0, 1, Float.NEGATIVE_INFINITY, width, height, capacity)
        assertFalse("Y must not be NaN for -Infinity", negInfSingle.y.isNaN())
        assertEquals("-Infinity clamps to 0f, mapping to bottom of canvas (y = height)", height, negInfSingle.y, eps)

        val negInfMid = HeelGraphGeometry.mapPoint(50, 100, Float.NEGATIVE_INFINITY, width, height, capacity)
        assertFalse("Y must not be NaN for -Infinity", negInfMid.y.isNaN())
        assertEquals("-Infinity clamps to 0f, mapping to bottom of canvas (y = height)", height, negInfMid.y, eps)
    }

    @Test
    fun testHeelGraphNaNAndInfinitySanitizationInSaturation() {
        val height = 300f
        val threshold = 0.95f

        // 1. isSaturated handles Float.NaN, +Infinity, -Infinity safely
        assertFalse("Float.NaN must default to 0f (not saturated)", HeelGraphGeometry.isSaturated(Float.NaN, threshold))
        assertTrue("Float.POSITIVE_INFINITY must clamp to 1f (saturated)", HeelGraphGeometry.isSaturated(Float.POSITIVE_INFINITY, threshold))
        assertFalse("Float.NEGATIVE_INFINITY must clamp to 0f (not saturated)", HeelGraphGeometry.isSaturated(Float.NEGATIVE_INFINITY, threshold))

        // 2. saturationY handles Float.NaN, +Infinity, -Infinity safely without producing NaN
        val satYNan = HeelGraphGeometry.saturationY(Float.NaN, height)
        assertFalse("saturationY with NaN must not be NaN", satYNan.isNaN())
        assertEquals("saturationY with NaN defaults to 0.95f threshold line", (1.0f - 0.95f) * height, satYNan, eps)

        val satYPosInf = HeelGraphGeometry.saturationY(Float.POSITIVE_INFINITY, height)
        assertFalse("saturationY with +Infinity must not be NaN", satYPosInf.isNaN())
        assertEquals("saturationY with +Infinity clamps to top (y = 0f)", 0f, satYPosInf, eps)

        val satYNegInf = HeelGraphGeometry.saturationY(Float.NEGATIVE_INFINITY, height)
        assertFalse("saturationY with -Infinity must not be NaN", satYNegInf.isNaN())
        assertEquals("saturationY with -Infinity clamps to bottom (y = height)", height, satYNegInf, eps)
    }

    @Test
    fun testHeelGraphSanitizeValueEdgeCases() {
        // Direct unit validation of sanitizeValue contract
        assertEquals("NaN defaults to 0f", 0f, HeelGraphGeometry.sanitizeValue(Float.NaN), eps)
        assertEquals("+Infinity clamps to 1f", 1f, HeelGraphGeometry.sanitizeValue(Float.POSITIVE_INFINITY), eps)
        assertEquals("-Infinity clamps to 0f", 0f, HeelGraphGeometry.sanitizeValue(Float.NEGATIVE_INFINITY), eps)
        assertEquals("Extreme negative clamps to 0f", 0f, HeelGraphGeometry.sanitizeValue(-1e6f), eps)
        assertEquals("Extreme positive clamps to 1f", 1f, HeelGraphGeometry.sanitizeValue(1e6f), eps)
        assertEquals("In-range float preserved", 0.725f, HeelGraphGeometry.sanitizeValue(0.725f), eps)
    }

    // -------------------------------------------------------------
    // AxisPainterCanvas & AxisPainterGeometry Tests
    // -------------------------------------------------------------

    @Test
    fun testAxisPainterAngleToFractionAndSweep() {
        // Range 0 to 140
        assertEquals(0.0f, AxisPainterGeometry.angleToFraction(0f, 0f, 140f), eps)
        assertEquals(0.5f, AxisPainterGeometry.angleToFraction(70f, 0f, 140f), eps)
        assertEquals(1.0f, AxisPainterGeometry.angleToFraction(140f, 0f, 140f), eps)

        // Clamping checks
        assertEquals(0.0f, AxisPainterGeometry.angleToFraction(-10f, 0f, 140f), eps)
        assertEquals(1.0f, AxisPainterGeometry.angleToFraction(180f, 0f, 140f), eps)

        // Arc angle checks (start 170, sweep 200)
        assertEquals(170f, AxisPainterGeometry.fractionToArcAngle(0.0f, 170f, 200f), eps)
        assertEquals(270f, AxisPainterGeometry.fractionToArcAngle(0.5f, 170f, 200f), eps)
        assertEquals(370f, AxisPainterGeometry.fractionToArcAngle(1.0f, 170f, 200f), eps)
    }

    @Test
    fun testAxisPainterTargetRomArcCalculation() {
        // Target ROM from 20 to 90 degrees out of 0..140
        val (romStart, romSweep) = AxisPainterGeometry.computeRomSweep(
            targetMin = 20f,
            targetMax = 90f,
            minAngle = 0f,
            maxAngle = 140f,
            startAngle = 170f,
            sweepAngle = 200f
        )

        val minFrac = 20f / 140f
        val maxFrac = 90f / 140f
        val expectedStart = 170f + minFrac * 200f
        val expectedSweep = (maxFrac - minFrac) * 200f

        assertEquals(expectedStart, romStart, eps)
        assertEquals(expectedSweep, romSweep, eps)
        assertTrue(romSweep > 0f)
    }

    @Test
    fun testAxisPainterPolarToCartesianProjection() {
        val center = Offset(100f, 100f)
        val radius = 50f

        // 0 degrees -> East: (center.x + radius, center.y)
        val ptEast = AxisPainterGeometry.polarToCartesian(center, radius, 0f)
        assertEquals(150f, ptEast.x, eps)
        assertEquals(100f, ptEast.y, eps)

        // 90 degrees -> South: (center.x, center.y + radius)
        val ptSouth = AxisPainterGeometry.polarToCartesian(center, radius, 90f)
        assertEquals(100f, ptSouth.x, eps)
        assertEquals(150f, ptSouth.y, eps)

        // 180 degrees -> West: (center.x - radius, center.y)
        val ptWest = AxisPainterGeometry.polarToCartesian(center, radius, 180f)
        assertEquals(50f, ptWest.x, eps)
        assertEquals(100f, ptWest.y, eps)

        // 270 degrees -> North: (center.x, center.y - radius)
        val ptNorth = AxisPainterGeometry.polarToCartesian(center, radius, 270f)
        assertEquals(100f, ptNorth.x, eps)
        assertEquals(50f, ptNorth.y, eps)
    }

    @Test
    fun testAxisPainterReferenceLimitsGeometry() {
        val center = Offset(200f, 200f)
        val radius = 100f
        val limits = Pair(15f, 120f)

        val fracMin = AxisPainterGeometry.angleToFraction(limits.first, 0f, 140f)
        val fracMax = AxisPainterGeometry.angleToFraction(limits.second, 0f, 140f)

        val degMin = AxisPainterGeometry.fractionToArcAngle(fracMin, 170f, 200f)
        val degMax = AxisPainterGeometry.fractionToArcAngle(fracMax, 170f, 200f)

        val innerMin = AxisPainterGeometry.polarToCartesian(center, radius - 16f, degMin)
        val outerMin = AxisPainterGeometry.polarToCartesian(center, radius + 16f, degMin)

        assertTrue(innerMin != outerMin)
        val dist = kotlin.math.sqrt(
            (outerMin.x - innerMin.x) * (outerMin.x - innerMin.x) +
            (outerMin.y - innerMin.y) * (outerMin.y - innerMin.y)
        )
        // Length of radial tick should be exactly 32 (16 inner + 16 outer)
        assertEquals(32f, dist, eps)
    }
}
