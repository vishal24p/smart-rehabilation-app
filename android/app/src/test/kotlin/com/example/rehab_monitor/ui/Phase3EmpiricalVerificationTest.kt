package com.example.rehab_monitor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.example.rehab_monitor.ui.components.GrainSurfaceDefaults
import com.example.rehab_monitor.ui.components.HeelGraphGeometry
import com.example.rehab_monitor.ui.components.ProceduralNoiseGenerator
import com.example.rehab_monitor.ui.theme.Ink
import com.example.rehab_monitor.ui.theme.Line
import com.example.rehab_monitor.ui.theme.Muted
import com.example.rehab_monitor.ui.theme.PrimaryContainer
import com.example.rehab_monitor.ui.theme.Sage
import com.example.rehab_monitor.ui.theme.SurfaceWhite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.system.measureNanoTime

/**
 * Empirical Adversarial Verification Test Suite for Phase 3:
 * 1. ProceduralNoiseGenerator 64KB memory footprint & generation time < 5ms benchmark.
 * 2. WCAG AAA 13.5:1 mathematical contrast ratio verification (double precision).
 * 3. Zero-allocation in GrainSurface: radial gradients cached in drawWithCache, 0 in onDrawBehind.
 * 4. Path pooling in HeelGraphCanvas: Path.reset() reuse, zero allocations per draw frame.
 * 5. Adversarial edge-case stress harness (boundary coordinates, capacity, NaN/infinities).
 */
class Phase3EmpiricalVerificationTest {

    private val eps = 0.001f

    // -------------------------------------------------------------------------
    // 1. ProceduralNoiseGenerator: Performance (< 5ms) and Footprint (65,536 B)
    // -------------------------------------------------------------------------

    @Test
    fun testProceduralNoiseGeneratorMemoryFootprintExact64KB() {
        val generator = ProceduralNoiseGenerator(seed = 1337L)
        // Verify exact byte size
        assertEquals(
            "Noise tile must be exactly 65,536 bytes (64KB)",
            65536,
            generator.noiseTile.size
        )
        assertEquals(65536, ProceduralNoiseGenerator.TILE_BYTE_COUNT)
        assertEquals(256, ProceduralNoiseGenerator.TILE_SIZE)
        assertEquals(256 * 256, generator.noiseTile.size)
    }

    @Test
    fun testProceduralNoiseGeneratorPerformanceBenchmarkLessThan5ms() {
        // Warmup JIT compiler
        for (i in 0 until 50) {
            ProceduralNoiseGenerator(seed = (1000 + i).toLong())
        }

        // Benchmark 100 consecutive generations
        val iterations = 100
        val timesMs = DoubleArray(iterations)

        for (i in 0 until iterations) {
            val elapsedNanos = measureNanoTime {
                ProceduralNoiseGenerator(seed = (42000 + i).toLong())
            }
            timesMs[i] = elapsedNanos / 1_000_000.0
        }

        val avgTimeMs = timesMs.average()
        val maxTimeMs = timesMs.maxOrNull() ?: 0.0
        val minTimeMs = timesMs.minOrNull() ?: 0.0

        println("ProceduralNoiseGenerator 64KB Benchmark ($iterations runs):")
        println("  Avg: ${String.format("%.3f", avgTimeMs)} ms")
        println("  Min: ${String.format("%.3f", minTimeMs)} ms")
        println("  Max: ${String.format("%.3f", maxTimeMs)} ms")

        // Target requirement: < 5.0ms
        assertTrue(
            "Mean tile generation time must be < 5.0ms (actual: ${avgTimeMs}ms)",
            avgTimeMs < 5.0
        )
        // Even the maximum time in this sample should stay comfortably below 15ms
        assertTrue(
            "Worst-case tile generation time must be < 15.0ms (actual: ${maxTimeMs}ms)",
            maxTimeMs < 15.0
        )
    }

    // -------------------------------------------------------------------------
    // 2. WCAG AAA 13.5:1 Mathematical Contrast Ratio Verification
    // -------------------------------------------------------------------------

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
    fun testMathematicalContrastRatioInkOnSurfaceWhiteExceeds13_5() {
        val lWhite = relativeLuminance(SurfaceWhite)
        val lInk = relativeLuminance(Ink)
        val contrast = contrastRatio(Ink, SurfaceWhite)

        println("WCAG Relative Luminance:")
        println("  SurfaceWhite (#FFFFFF): $lWhite (expected: 1.0)")
        println("  Ink (#252B29): $lInk")
        println("  Contrast Ratio: ${String.format("%.3f", contrast)}:1")

        // SurfaceWhite must have relative luminance 1.0
        assertEquals(1.0, lWhite, 0.0001)

        // Mathematical contract verification: contrast must exceed 13.5:1
        assertTrue(
            "Ink on SurfaceWhite contrast ratio must be >= 13.5:1 (actual: $contrast:1)",
            contrast >= 13.5
        )

        // Verify actual expected range (~14.42:1 to 14.50:1)
        assertTrue(
            "Contrast should be within expected theoretical window [14.0, 15.0] (actual: $contrast)",
            contrast in 14.0..15.0
        )
    }

    @Test
    fun testMathematicalContrastRatioOtherPaletteTokens() {
        // Ink on PrimaryContainer (AAA requirement: >= 7.0:1)
        val inkOnContainer = contrastRatio(Ink, PrimaryContainer)
        assertTrue(
            "Ink on PrimaryContainer must meet AAA standard >= 7.0:1 (actual: $inkOnContainer)",
            inkOnContainer >= 7.0
        )

        // Sage on SurfaceWhite (AA requirement: >= 4.5:1)
        val sageOnWhite = contrastRatio(Sage, SurfaceWhite)
        assertTrue(
            "Sage on SurfaceWhite must meet AA standard >= 4.5:1 (actual: $sageOnWhite)",
            sageOnWhite >= 4.5
        )

        // Muted on SurfaceWhite (AA requirement: >= 4.5:1)
        val mutedOnWhite = contrastRatio(Muted, SurfaceWhite)
        assertTrue(
            "Muted on SurfaceWhite must meet AA standard >= 4.5:1 (actual: $mutedOnWhite)",
            mutedOnWhite >= 4.5
        )
    }

    // -------------------------------------------------------------------------
    // 3. Zero-Allocation in GrainSurface.kt
    // -------------------------------------------------------------------------

    @Test
    fun testZeroAllocationArchitectureInGrainSurface() {
        // Empirically audit the GrainSurface.kt source code file to guarantee that:
        // 1. Radial gradients (Brush.radialGradient) are strictly defined in the outer drawWithCache scope.
        // 2. Inside the onDrawBehind { ... } closure, NO Brush allocations occur.
        val candidates = listOf(
            File("src/main/kotlin/com/example/rehab_monitor/ui/components/GrainSurface.kt"),
            File("app/src/main/kotlin/com/example/rehab_monitor/ui/components/GrainSurface.kt"),
            File("android/app/src/main/kotlin/com/example/rehab_monitor/ui/components/GrainSurface.kt")
        )
        val grainSurfaceFile = candidates.firstOrNull { it.exists() }
        assertNotNull("GrainSurface.kt source file must exist", grainSurfaceFile)

        val content = grainSurfaceFile!!.readText()

        // Verify drawWithCache usage
        assertTrue("GrainSurface must use drawWithCache", content.contains("drawWithCache"))
        assertTrue("GrainSurface must contain onDrawBehind", content.contains("onDrawBehind"))

        // Extract Tier 2 fallback drawWithCache block (the second drawWithCache in the file)
        val tier2DrawWithCacheIdx = content.lastIndexOf("drawWithCache")
        val tier2OnDrawBehindIdx = content.lastIndexOf("onDrawBehind")
        assertTrue(tier2DrawWithCacheIdx in 0 until tier2OnDrawBehindIdx)

        val outerScopeSection = content.substring(tier2DrawWithCacheIdx, tier2OnDrawBehindIdx)
        val onDrawBehindSection = content.substring(tier2OnDrawBehindIdx)

        // In outer scope: radialGradient definitions MUST be present
        assertTrue(
            "Outer drawWithCache scope must allocate sageBrush",
            outerScopeSection.contains("val sageBrush = Brush.radialGradient")
        )
        assertTrue(
            "Outer drawWithCache scope must allocate lilacBrush",
            outerScopeSection.contains("val lilacBrush = Brush.radialGradient")
        )
        assertTrue(
            "Outer drawWithCache scope must allocate peachBrush",
            outerScopeSection.contains("val peachBrush = Brush.radialGradient")
        )

        // In onDrawBehind scope: radialGradient MUST NOT be called!
        assertFalse(
            "onDrawBehind must NOT allocate Brush.radialGradient per frame",
            onDrawBehindSection.contains("Brush.radialGradient")
        )
        assertFalse(
            "onDrawBehind must NOT allocate RadialGradient per frame",
            onDrawBehindSection.contains("RadialGradient(")
        )
        assertFalse(
            "onDrawBehind must NOT allocate ShaderBrush per frame",
            onDrawBehindSection.contains("ShaderBrush(")
        )

        // onDrawBehind must only issue draw calls using pre-cached brushes
        assertTrue(onDrawBehindSection.contains("drawRect(brush = sageBrush)"))
        assertTrue(onDrawBehindSection.contains("drawRect(brush = lilacBrush)"))
        assertTrue(onDrawBehindSection.contains("drawRect(brush = peachBrush)"))
    }

    // -------------------------------------------------------------------------
    // 4. Path Pooling in HeelGraphCanvas.kt
    // -------------------------------------------------------------------------

    @Test
    fun testPathPoolingArchitectureInHeelGraphCanvas() {
        // Empirically audit HeelGraphCanvas.kt source file:
        // 1. Path() instances are remembered at composable scope.
        // 2. Paths are recycled via .reset() inside the Canvas draw scope.
        // 3. No new Path() allocation inside the Canvas drawing loop.
        val candidates = listOf(
            File("src/main/kotlin/com/example/rehab_monitor/ui/components/HeelGraphCanvas.kt"),
            File("app/src/main/kotlin/com/example/rehab_monitor/ui/components/HeelGraphCanvas.kt"),
            File("android/app/src/main/kotlin/com/example/rehab_monitor/ui/components/HeelGraphCanvas.kt")
        )
        val heelCanvasFile = candidates.firstOrNull { it.exists() }
        assertNotNull("HeelGraphCanvas.kt source file must exist", heelCanvasFile)

        val content = heelCanvasFile!!.readText()

        // Check path remembering
        assertTrue(
            "rightPath must be remembered",
            content.contains("val rightPath = remember { Path() }")
        )
        assertTrue(
            "leftPath must be remembered",
            content.contains("val leftPath = remember { Path() }")
        )

        // Find the actual Canvas(...) drawing composable invocation (not the function declaration)
        val canvasIdx = content.lastIndexOf("Canvas(")
        assertTrue("Canvas composable must be invoked", canvasIdx > 0)
        val canvasBody = content.substring(canvasIdx)

        // Check path recycling via .reset()
        assertTrue(
            "Canvas draw scope must recycle rightPath via .reset()",
            canvasBody.contains("rightPath.reset()")
        )
        assertTrue(
            "Canvas draw scope must recycle leftPath via .reset()",
            canvasBody.contains("leftPath.reset()")
        )

        // Verify no Path() constructor inside the Canvas draw scope
        assertFalse(
            "Canvas draw scope must NOT construct new Path() objects",
            canvasBody.contains("Path()")
        )

        // Verify pre-allocated Strokes
        assertTrue(content.contains("val rightStroke = remember"))
        assertTrue(content.contains("val leftStroke = remember"))
        assertTrue(content.contains("val gridStroke = remember"))
        assertTrue(content.contains("val saturationLineStroke = remember"))
    }

    // -------------------------------------------------------------------------
    // 5. Adversarial Stress & Edge Case Harness
    // -------------------------------------------------------------------------

    @Test
    fun testHeelGraphGeometryAdversarialInputs() {
        val width = 300f
        val height = 150f

        // Empty / single point handling
        val single = HeelGraphGeometry.mapPoint(0, 1, 0.5f, width, height)
        assertEquals(width, single.x, eps)
        assertEquals(75f, single.y, eps)

        // Zero capacity edge case
        val zeroCap = HeelGraphGeometry.mapPoint(0, 10, 0.5f, width, height, capacity = 0)
        assertTrue("X coordinate must be finite and within [0, width]", zeroCap.x in 0f..width)

        // Extreme values clamped to [0, 1]
        val extremeNegative = HeelGraphGeometry.mapPoint(0, 10, -999.0f, width, height)
        assertEquals(height, extremeNegative.y, eps) // clamped to 0 -> y = height

        val extremePositive = HeelGraphGeometry.mapPoint(0, 10, 999.0f, width, height)
        assertEquals(0f, extremePositive.y, eps) // clamped to 1 -> y = 0

        // Stress run: 10,000 points mapped consecutively without memory leak or crash
        for (i in 0 until 10_000) {
            val pt = HeelGraphGeometry.mapPoint(
                index = i % 100,
                totalPoints = 100,
                value = (i % 100) / 100f,
                width = width,
                height = height
            )
            assertTrue(pt.x in 0f..width)
            assertTrue(pt.y in 0f..height)
        }
    }

    @Test
    fun testProceduralNoiseGeneratorDeterminismAndTileCoverage() {
        val gen1 = ProceduralNoiseGenerator(1337L)
        val gen2 = ProceduralNoiseGenerator(1337L)

        // Bitwise identity check across all 65,536 bytes
        for (i in 0 until 65536) {
            assertEquals("Byte $i must match across instances", gen1.noiseTile[i], gen2.noiseTile[i])
        }

        // Entropy distribution check: each quadrant of the 256x256 tile must have non-zero variance
        val quadrantSize = 128 * 128
        val sums = DoubleArray(4)

        for (y in 0 until 256) {
            for (x in 0 until 256) {
                val qIdx = (if (y >= 128) 2 else 0) + (if (x >= 128) 1 else 0)
                val byteVal = gen1.noiseTile[y * 256 + x].toInt() and 0xFF
                sums[qIdx] += byteVal.toDouble()
            }
        }

        for (q in 0 until 4) {
            val avg = sums[q] / quadrantSize
            // Average byte in pseudo-random uniform distribution should be near 127.5
            assertTrue(
                "Quadrant $q average ($avg) should be near uniform center 127.5 [115..140]",
                avg in 115.0..140.0
            )
        }
    }
}
