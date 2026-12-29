package com.example.rehab_monitor.ui

import androidx.compose.ui.geometry.Offset
import com.example.rehab_monitor.ui.components.AxisPainterGeometry
import com.example.rehab_monitor.ui.components.GrainSurfaceDefaults
import com.example.rehab_monitor.ui.components.HeelGraphGeometry
import com.example.rehab_monitor.ui.components.ProceduralNoiseGenerator
import com.example.rehab_monitor.ui.components.REHAB_AGSL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sqrt

/**
 * Adversarial stress test suite for Phase 3 Jetpack Compose components and geometries.
 *
 * Subject under test:
 * - HeelGraphGeometry: empty buffers, 1 sample, 1,000 samples, negative ADC values, values > 1.0,
 *   extreme saturation thresholds (0.0, 1.0, negative, > 1.0), zero and negative canvas dimensions.
 * - AxisPainterGeometry: negative angles (-180°), angles exceeding 360°, inverted ROM ranges
 *   (minRom > maxRom), 0-width arcs, polar projection boundary cases (0°, 90°, 180°, 270°, 360°).
 * - GrainSurface & ProceduralNoiseGenerator: zero/negative width/height, Shannon byte entropy
 *   analysis across 65,536 bytes, multi-threaded concurrency stress.
 */
class Phase3AdversarialStressTest {

    private val eps = 0.001f

    // =========================================================================
    // 1. HeelGraphGeometry Adversarial Tests
    // =========================================================================

    @Test
    fun testHeelGraphEmptyListAndSinglePointDegenerateBuffers() {
        val width = 300f
        val height = 150f

        // Case 1: Empty list (totalPoints = 0)
        // Must gracefully fall back to totalPoints <= 1 branch without throwing ArithmeticException (division by zero)
        val emptyPt = HeelGraphGeometry.mapPoint(
            index = 0,
            totalPoints = 0,
            value = 0.4f,
            width = width,
            height = height
        )
        assertFalse("X must not be NaN", emptyPt.x.isNaN())
        assertFalse("Y must not be NaN", emptyPt.y.isNaN())
        assertEquals("Empty list maps to right edge width", width, emptyPt.x, eps)
        assertEquals("Y coordinate should reflect value (1 - 0.4) * height", 0.6f * height, emptyPt.y, eps)

        // Case 2: Exactly 1 point (totalPoints = 1)
        val singlePt = HeelGraphGeometry.mapPoint(
            index = 0,
            totalPoints = 1,
            value = 0.75f,
            width = width,
            height = height
        )
        assertFalse("Single point X must not be NaN", singlePt.x.isNaN())
        assertEquals("Single point X maps to right edge", width, singlePt.x, eps)
        assertEquals("Single point Y maps to (1 - 0.75) * height", 0.25f * height, singlePt.y, eps)
    }

    @Test
    fun testHeelGraphOneThousandPointsHeavyBuffer() {
        val width = 800f
        val height = 400f
        val totalPoints = 1000
        val capacity = 100 // Default capacity is 100

        // Test oldest point (index 0) - far beyond default 100-sample capacity
        val oldest = HeelGraphGeometry.mapPoint(
            index = 0,
            totalPoints = totalPoints,
            value = 0.5f,
            width = width,
            height = height,
            capacity = capacity
        )
        // Points older than capacity must clamp to x = 0f
        assertEquals("Points older than capacity must clamp to x = 0f", 0f, oldest.x, eps)
        assertEquals(200f, oldest.y, eps)

        // Test boundary point (index 900) - exactly at the oldest edge of the 100-sample window
        val windowEdge = HeelGraphGeometry.mapPoint(
            index = 900,
            totalPoints = totalPoints,
            value = 0.5f,
            width = width,
            height = height,
            capacity = capacity
        )
        assertEquals("Point at offset 99 from end should map to x = 0f", 0f, windowEdge.x, eps)

        // Test midpoint of visible window (index 950)
        val midWindow = HeelGraphGeometry.mapPoint(
            index = 950,
            totalPoints = totalPoints,
            value = 0.5f,
            width = width,
            height = height,
            capacity = capacity
        )
        // offsetFromEnd = 999 - 950 = 49. fractionX = 1 - 49/99 ~ 50.5%
        val expectedMidX = (1.0f - (49f / 99f)) * width
        assertEquals(expectedMidX, midWindow.x, 0.1f)

        // Test newest point (index 999)
        val newest = HeelGraphGeometry.mapPoint(
            index = 999,
            totalPoints = totalPoints,
            value = 0.5f,
            width = width,
            height = height,
            capacity = capacity
        )
        assertEquals("Newest point must map to right edge x = width", width, newest.x, eps)

        // Also test with custom expanded capacity = 1000: entire history visible
        var prevX = -1f
        for (i in 0 until totalPoints step 50) {
            val pt = HeelGraphGeometry.mapPoint(
                index = i,
                totalPoints = totalPoints,
                value = (i % 100) / 100f,
                width = width,
                height = height,
                capacity = 1000
            )
            assertTrue("X coordinate must be monotonically increasing ($prevX -> ${pt.x})", pt.x >= prevX)
            assertTrue("X coordinate must be within [0, width]", pt.x in 0f..width)
            assertTrue("Y coordinate must be within [0, height]", pt.y in 0f..height)
            prevX = pt.x
        }
    }

    @Test
    fun testHeelGraphNegativeAndOvershootAdcValues() {
        val width = 500f
        val height = 200f

        // Negative ADC values (e.g. sensor offset noise, floating input)
        val negativeValues = listOf(-0.0001f, -0.5f, -100.0f, Float.NEGATIVE_INFINITY)
        for (neg in negativeValues) {
            val pt = HeelGraphGeometry.mapPoint(
                index = 5,
                totalPoints = 10,
                value = neg,
                width = width,
                height = height
            )
            // Coerced to 0f, so y = (1.0 - 0.0) * height = height (bottom of canvas)
            assertEquals("Negative value $neg must clamp to bottom of canvas (y = height)", height, pt.y, eps)
            assertFalse("Y must not be NaN for $neg", pt.y.isNaN())
        }

        // Overshoot ADC values > 1.0 (e.g. pressure spike beyond calibrated range)
        val overshootValues = listOf(1.0001f, 1.5f, 1000.0f, Float.POSITIVE_INFINITY)
        for (pos in overshootValues) {
            val pt = HeelGraphGeometry.mapPoint(
                index = 5,
                totalPoints = 10,
                value = pos,
                width = width,
                height = height
            )
            // Coerced to 1f, so y = (1.0 - 1.0) * height = 0f (top of canvas)
            assertEquals("Overshoot value $pos must clamp to top of canvas (y = 0f)", 0f, pt.y, eps)
            assertFalse("Y must not be NaN for $pos", pt.y.isNaN())
        }
    }

    @Test
    fun testHeelGraphExtremeSaturationThresholds() {
        val height = 300f

        // Threshold = 0.0 (all positive values are saturated)
        assertTrue("0.0 value is saturated at 0.0 threshold", HeelGraphGeometry.isSaturated(0.0f, 0.0f))
        assertTrue("0.5 value is saturated at 0.0 threshold", HeelGraphGeometry.isSaturated(0.5f, 0.0f))
        assertFalse("-0.1 value is not saturated at 0.0 threshold", HeelGraphGeometry.isSaturated(-0.1f, 0.0f))
        assertEquals("Saturation line at 0.0 should be at canvas bottom", height, HeelGraphGeometry.saturationY(0.0f, height), eps)

        // Threshold = 1.0 (only max ADC or above is saturated)
        assertFalse("0.999 value is not saturated at 1.0 threshold", HeelGraphGeometry.isSaturated(0.999f, 1.0f))
        assertTrue("1.0 value is saturated at 1.0 threshold", HeelGraphGeometry.isSaturated(1.0f, 1.0f))
        assertTrue("1.5 overshoot is saturated at 1.0 threshold", HeelGraphGeometry.isSaturated(1.5f, 1.0f))
        assertEquals("Saturation line at 1.0 should be at canvas top", 0f, HeelGraphGeometry.saturationY(1.0f, height), eps)

        // Negative threshold clamping
        assertEquals("Negative threshold clamps to 0f (bottom)", height, HeelGraphGeometry.saturationY(-0.5f, height), eps)

        // Threshold > 1.0 clamping
        assertEquals("Threshold > 1.0 clamps to 1f (top)", 0f, HeelGraphGeometry.saturationY(2.0f, height), eps)
    }

    @Test
    fun testHeelGraphZeroAndNegativeCanvasDimensions() {
        // Zero dimensions
        val ptZero = HeelGraphGeometry.mapPoint(0, 10, 0.5f, 0f, 0f)
        assertEquals(0f, ptZero.x, eps)
        assertEquals(0f, ptZero.y, eps)
        assertEquals(0f, HeelGraphGeometry.saturationY(0.95f, 0f), eps)

        // Negative dimensions (must not throw or produce NaN/Infinite)
        val ptNegDim = HeelGraphGeometry.mapPoint(5, 10, 0.5f, -200f, -100f)
        assertFalse("X must be finite", ptNegDim.x.isNaN() || ptNegDim.x.isInfinite())
        assertFalse("Y must be finite", ptNegDim.y.isNaN() || ptNegDim.y.isInfinite())

        // Negative/Zero capacity guard
        val ptZeroCapacity = HeelGraphGeometry.mapPoint(
            index = 0,
            totalPoints = 10,
            value = 0.5f,
            width = 100f,
            height = 100f,
            capacity = 0 // span coerced to at least 1f
        )
        assertFalse("X must not divide by zero on 0 capacity", ptZeroCapacity.x.isNaN())
    }

    // =========================================================================
    // 2. AxisPainterGeometry Adversarial Tests
    // =========================================================================

    @Test
    fun testAxisPainterNegativeAndExceedingAngles() {
        // Negative angles: -180°, -360°, -720°
        assertEquals(
            "Angle -180° must clamp to 0.0 fraction",
            0.0f,
            AxisPainterGeometry.angleToFraction(-180f, 0f, 140f),
            eps
        )
        assertEquals(
            "Angle -360° must clamp to 0.0 fraction",
            0.0f,
            AxisPainterGeometry.angleToFraction(-360f, 0f, 140f),
            eps
        )

        // Angles exceeding 360°: 450°, 720°
        assertEquals(
            "Angle 450° must clamp to 1.0 fraction",
            1.0f,
            AxisPainterGeometry.angleToFraction(450f, 0f, 140f),
            eps
        )
        assertEquals(
            "Angle 720° must clamp to 1.0 fraction",
            1.0f,
            AxisPainterGeometry.angleToFraction(720f, 0f, 140f),
            eps
        )

        // Arc fraction clamping
        assertEquals(
            "Negative fraction clamps to startAngle",
            170f,
            AxisPainterGeometry.fractionToArcAngle(-0.5f, 170f, 200f),
            eps
        )
        assertEquals(
            "Fraction > 1.0 clamps to startAngle + sweepAngle",
            370f,
            AxisPainterGeometry.fractionToArcAngle(1.5f, 170f, 200f),
            eps
        )
    }

    @Test
    fun testAxisPainterInvertedRomRanges() {
        // Inverted ROM: targetMin (110°) > targetMax (40°)
        val (romStart, romSweep) = AxisPainterGeometry.computeRomSweep(
            targetMin = 110f,
            targetMax = 40f,
            minAngle = 0f,
            maxAngle = 140f,
            startAngle = 170f,
            sweepAngle = 200f
        )

        // Must defensively clamp sweep to 0f instead of producing a negative or backwards arc
        assertEquals("Inverted ROM arc sweep must coerce to 0f", 0f, romSweep, eps)
        assertTrue("Inverted ROM arc start must be a valid angle", romStart >= 170f)
    }

    @Test
    fun testAxisPainterZeroWidthArcsAndDegenerateBounds() {
        // Zero-width arc: targetMin == targetMax
        val (startEqual, sweepEqual) = AxisPainterGeometry.computeRomSweep(
            targetMin = 65f,
            targetMax = 65f,
            minAngle = 0f,
            maxAngle = 140f,
            startAngle = 170f,
            sweepAngle = 200f
        )
        assertEquals("Identical min and max ROM must yield 0 sweep", 0f, sweepEqual, eps)

        // Degenerate sweepAngle = 0f
        val (startZeroSweep, sweepZeroSweep) = AxisPainterGeometry.computeRomSweep(
            targetMin = 20f,
            targetMax = 80f,
            sweepAngle = 0f
        )
        assertEquals(0f, sweepZeroSweep, eps)

        // Degenerate gauge range: minAngle == maxAngle (prevent division by zero)
        val fracDegenerate = AxisPainterGeometry.angleToFraction(
            angle = 50f,
            minAngle = 50f,
            maxAngle = 50f // Range coerced to at least 0.001f
        )
        assertFalse("Must not produce NaN or Infinity", fracDegenerate.isNaN() || fracDegenerate.isInfinite())
        assertEquals(0f, fracDegenerate, eps)
    }

    @Test
    fun testAxisPainterPolarProjectionBoundaryCases() {
        val center = Offset(300f, 300f)
        val radius = 100f

        // 1. 0° -> East: (center.x + radius, center.y)
        val pt0 = AxisPainterGeometry.polarToCartesian(center, radius, 0f)
        assertEquals(400f, pt0.x, eps)
        assertEquals(300f, pt0.y, eps)

        // 2. 90° -> South: (center.x, center.y + radius)
        val pt90 = AxisPainterGeometry.polarToCartesian(center, radius, 90f)
        assertEquals(300f, pt90.x, eps)
        assertEquals(400f, pt90.y, eps)

        // 3. 180° -> West: (center.x - radius, center.y)
        val pt180 = AxisPainterGeometry.polarToCartesian(center, radius, 180f)
        assertEquals(200f, pt180.x, eps)
        assertEquals(300f, pt180.y, eps)

        // 4. 270° -> North: (center.x, center.y - radius)
        val pt270 = AxisPainterGeometry.polarToCartesian(center, radius, 270f)
        assertEquals(300f, pt270.x, eps)
        assertEquals(200f, pt270.y, eps)

        // 5. 360° -> East (full cycle equivalence with 0°)
        val pt360 = AxisPainterGeometry.polarToCartesian(center, radius, 360f)
        assertEquals(pt0.x, pt360.x, eps)
        assertEquals(pt0.y, pt360.y, eps)

        // 6. -180° equivalence with 180°
        val ptNeg180 = AxisPainterGeometry.polarToCartesian(center, radius, -180f)
        assertEquals(pt180.x, ptNeg180.x, eps)
        assertEquals(pt180.y, ptNeg180.y, eps)

        // 7. Zero radius boundary
        val ptZeroRadius = AxisPainterGeometry.polarToCartesian(center, 0f, 137f)
        assertEquals(center.x, ptZeroRadius.x, eps)
        assertEquals(center.y, ptZeroRadius.y, eps)

        // 8. Negative radius (inverts vector direction)
        val ptNegRadius = AxisPainterGeometry.polarToCartesian(center, -radius, 0f)
        assertEquals(200f, ptNegRadius.x, eps) // Points West
        assertEquals(300f, ptNegRadius.y, eps)
    }

    // =========================================================================
    // 3. GrainSurface & ProceduralNoiseGenerator Adversarial Tests
    // =========================================================================

    @Test
    fun testProceduralNoiseGeneratorZeroAndNegativeDimensions() {
        val generator = ProceduralNoiseGenerator.DEFAULT_INSTANCE

        // Non-positive dimensions must return a valid base shader without throwing
        val zeroShader = generator.createFallbackShader(0f, 0f)
        assertNotNull("Shader for 0x0 must not be null", zeroShader)

        val negWidthShader = generator.createFallbackShader(-500f, 1000f)
        assertNotNull("Shader for negative width must not be null", negWidthShader)

        val negHeightShader = generator.createFallbackShader(1000f, -500f)
        assertNotNull("Shader for negative height must not be null", negHeightShader)

        val bothNegShader = generator.createFallbackShader(-1080f, -1920f)
        assertNotNull("Shader for negative dimensions must not be null", bothNegShader)
    }

    @Test
    fun testProceduralNoiseGeneratorByteEntropyAnalysisAcross64KB() {
        val generator = ProceduralNoiseGenerator(seed = 1337L)
        val tile = generator.noiseTile

        assertEquals("Tile size must be exactly 65,536 bytes", 65536, tile.size)

        // 1. Frequency histogram across all 256 byte buckets (0..255)
        val counts = IntArray(256)
        var sum = 0.0
        for (b in tile) {
            val u = b.toInt() and 0xFF
            counts[u]++
            sum += u
        }

        // 2. Verify all 256 unique byte buckets are populated (no gaps in distribution)
        for (i in 0 until 256) {
            assertTrue("Every byte value 0..255 must appear in 64KB noise tile (bucket $i was 0)", counts[i] > 0)
        }

        // 3. Shannon entropy calculation: H = -sum(p * log2(p))
        // Max theoretical entropy for 8-bit uniform distribution is log2(256) = 8.0 bits.
        val totalBytes = tile.size.toDouble()
        var shannonEntropy = 0.0
        for (count in counts) {
            val p = count / totalBytes
            if (p > 0.0) {
                shannonEntropy -= p * log2(p)
            }
        }

        // Empirical assertion: High-quality pseudo-random noise must achieve H >= 7.99 bits/byte
        assertTrue(
            "Shannon entropy must be >= 7.99 bits/byte (actual: $shannonEntropy)",
            shannonEntropy >= 7.99
        )

        // 4. Mean value verification (expected 127.5 for uniform 0..255)
        val mean = sum / totalBytes
        assertTrue(
            "Empirical mean must be within [126.0, 129.0] (actual: $mean)",
            mean in 126.0..129.0
        )

        // 5. Standard deviation verification (theoretical std dev for U(0,255) is ~73.9)
        var varianceSum = 0.0
        for (b in tile) {
            val u = b.toInt() and 0xFF
            val diff = u - mean
            varianceSum += diff * diff
        }
        val stdDev = sqrt(varianceSum / totalBytes)
        assertTrue(
            "Empirical standard deviation must be within [71.0, 77.0] (actual: $stdDev)",
            stdDev in 71.0..77.0
        )
    }

    @Test
    fun testProceduralNoiseGeneratorMultiThreadConcurrencyStress() {
        val threadCount = 16
        val iterationsPerThread = 100
        val executor = Executors.newFixedThreadPool(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())

        val generator = ProceduralNoiseGenerator.DEFAULT_INSTANCE

        for (t in 0 until threadCount) {
            executor.execute {
                try {
                    startLatch.await()
                    for (i in 0 until iterationsPerThread) {
                        // Concurrent call to lazy bitmap creation / cache retrieval
                        generator.getOrCreateBitmap()
                        // Concurrent call to composite shader creation
                        val shader = generator.createFallbackShader(
                            width = 100f + (i * 10f),
                            height = 200f + (i * 10f)
                        )
                        check(shader is android.graphics.Shader) { "Invalid shader instance" }
                    }
                } catch (e: Throwable) {
                    errors.add(e)
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        // Release all threads simultaneously for maximum race condition exposure
        startLatch.countDown()
        val completed = doneLatch.await(10, TimeUnit.SECONDS)
        executor.shutdown()

        assertTrue("Multi-thread concurrency test timed out", completed)
        assertTrue("Encountered ${errors.size} concurrency errors: $errors", errors.isEmpty())
    }

    @Test
    fun testIndependentNoiseGeneratorInstancesWithVaryingSeeds() {
        val seeds = listOf(1L, 42L, 1337L, 99999L, Long.MAX_VALUE)
        val generators = seeds.map { ProceduralNoiseGenerator(it) }

        for (i in generators.indices) {
            for (j in i + 1 until generators.size) {
                assertFalse(
                    "Generators with different seeds must produce distinct noise tiles",
                    generators[i].noiseTile.contentEquals(generators[j].noiseTile)
                )
            }
        }
    }

    // =========================================================================
    // 4. Phase 3 Iteration 2 Extended Adversarial Stress Suite
    // =========================================================================

    @Test
    fun testHeelGraphSubnormalFloatsAndExtremeSanitization() {
        // 1. IEEE 754 Subnormal / Denormal floating-point numbers
        val positiveSubnormal = Float.MIN_VALUE // ~1.4e-45f (smallest positive non-zero float)
        val negativeSubnormal = -Float.MIN_VALUE // ~ -1.4e-45f (smallest negative non-zero float)
        val minNormal = java.lang.Float.MIN_NORMAL // ~1.17549435e-38f
        val negativeMinNormal = -java.lang.Float.MIN_NORMAL

        // Positive subnormal is in [0f, 1f] range and should be preserved
        assertEquals(positiveSubnormal, HeelGraphGeometry.sanitizeValue(positiveSubnormal), 0.0f)
        // Negative subnormal is < 0f and must strictly clamp to 0f
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(negativeSubnormal), 0.0f)

        // Min normal floats
        assertEquals(minNormal, HeelGraphGeometry.sanitizeValue(minNormal), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(negativeMinNormal), 0.0f)

        // Signed zeroes (+0.0f vs -0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(0.0f), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(-0.0f), 0.0f)

        // Float boundaries
        assertEquals(1f, HeelGraphGeometry.sanitizeValue(Float.MAX_VALUE), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(-Float.MAX_VALUE), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(Float.NaN), 0.0f)
        assertEquals(1f, HeelGraphGeometry.sanitizeValue(Float.POSITIVE_INFINITY), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(Float.NEGATIVE_INFINITY), 0.0f)

        // Epsilon boundaries around 0.0 and 1.0
        assertEquals(1f, HeelGraphGeometry.sanitizeValue(1.000001f), 0.0f)
        assertEquals(0f, HeelGraphGeometry.sanitizeValue(-0.000001f), 0.0f)
        assertEquals(0.999999f, HeelGraphGeometry.sanitizeValue(0.999999f), 0.00001f)
        assertEquals(0.000001f, HeelGraphGeometry.sanitizeValue(0.000001f), 0.00001f)

        // Verify mapPoint with subnormals produces finite coordinates without NaN
        val ptSub = HeelGraphGeometry.mapPoint(0, 1, negativeSubnormal, 300f, 150f)
        assertFalse("X must not be NaN", ptSub.x.isNaN())
        assertFalse("Y must not be NaN", ptSub.y.isNaN())
        assertEquals(150f, ptSub.y, eps) // clamped to 0f -> y = height
    }

    @Test
    fun testHeelGraphMassiveBufferTenThousandPointsStress() {
        val width = 1000f
        val height = 500f
        val totalPoints = 10_000
        val capacity = 100

        val extremeValues = floatArrayOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            Float.MIN_VALUE,
            -Float.MIN_VALUE,
            0.0f,
            1.0f,
            -500f,
            500f,
            0.5f
        )

        // Stress run: map 10,000 points across the buffer
        val startTime = System.nanoTime()
        for (i in 0 until totalPoints) {
            val rawValue = extremeValues[i % extremeValues.size]
            val pt = HeelGraphGeometry.mapPoint(
                index = i,
                totalPoints = totalPoints,
                value = rawValue,
                width = width,
                height = height,
                capacity = capacity
            )

            // Empirical invariants:
            // 1. Coordinates must never be NaN or infinite
            assertFalse("X coordinate at index $i must not be NaN", pt.x.isNaN())
            assertFalse("Y coordinate at index $i must not be NaN", pt.y.isNaN())
            assertFalse("X coordinate at index $i must be finite", pt.x.isInfinite())
            assertFalse("Y coordinate at index $i must be finite", pt.y.isInfinite())

            // 2. Coordinates must strictly fall within [0, width] and [0, height]
            assertTrue("X must be in [0, width]", pt.x in 0f..width)
            assertTrue("Y must be in [0, height]", pt.y in 0f..height)

            // 3. Points older than capacity window must be clamped to x = 0f
            if (i < totalPoints - capacity) {
                assertEquals("Point $i older than capacity must map to x = 0f", 0f, pt.x, eps)
            }
        }
        val elapsedMs = (System.nanoTime() - startTime) / 1_000_000.0

        // Performance requirement: 10,000 point mappings must execute in < 50ms on host JVM
        assertTrue("10,000 point mapping must complete in < 50ms (took ${elapsedMs}ms)", elapsedMs < 50.0)

        // Newest point must always map to right edge x = width
        val newestPt = HeelGraphGeometry.mapPoint(
            index = totalPoints - 1,
            totalPoints = totalPoints,
            value = 0.5f,
            width = width,
            height = height,
            capacity = capacity
        )
        assertEquals(width, newestPt.x, eps)
        assertEquals(250f, newestPt.y, eps)
    }

    @Test
    fun testAxisPainterExtremeAnglesExtendedStress() {
        // Multi-rotation extreme angles: -720°, +720°, -1080°, +1080°
        assertEquals("Angle -720° clamps to 0f", 0.0f, AxisPainterGeometry.angleToFraction(-720f), eps)
        assertEquals("Angle +720° clamps to 1f", 1.0f, AxisPainterGeometry.angleToFraction(720f), eps)
        assertEquals("Angle -1080° clamps to 0f", 0.0f, AxisPainterGeometry.angleToFraction(-1080f), eps)
        assertEquals("Angle +1080° clamps to 1f", 1.0f, AxisPainterGeometry.angleToFraction(1080f), eps)

        // Infinities
        assertEquals("+Infinity clamps to 1f", 1.0f, AxisPainterGeometry.angleToFraction(Float.POSITIVE_INFINITY), eps)
        assertEquals("-Infinity clamps to 0f", 0.0f, AxisPainterGeometry.angleToFraction(Float.NEGATIVE_INFINITY), eps)

        // Inverted ROM sweep stress
        val (romStart1, romSweep1) = AxisPainterGeometry.computeRomSweep(targetMin = 140f, targetMax = 0f)
        assertEquals("Fully inverted ROM sweep (140 to 0) must be 0f", 0f, romSweep1, eps)

        val (romStart2, romSweep2) = AxisPainterGeometry.computeRomSweep(targetMin = 95f, targetMax = 35f)
        assertEquals("Partially inverted ROM sweep (95 to 35) must be 0f", 0f, romSweep2, eps)

        val (romStart3, romSweep3) = AxisPainterGeometry.computeRomSweep(targetMin = 360f, targetMax = -180f)
        assertEquals("Extremely inverted ROM sweep (360 to -180) must be 0f", 0f, romSweep3, eps)

        // 0-dimension canvas geometry
        val centerZero = Offset(0f, 0f)
        for (angle in listOf(0f, 45f, 90f, 180f, 270f, 360f, -720f, 720f)) {
            val pt = AxisPainterGeometry.polarToCartesian(centerZero, radius = 0f, angleDegrees = angle)
            assertEquals("Radius 0 at angle $angle must stay at origin (x)", 0f, pt.x, eps)
            assertEquals("Radius 0 at angle $angle must stay at origin (y)", 0f, pt.y, eps)
        }

        // NaN angle stress and downstream arc suppression safety
        val nanFraction = AxisPainterGeometry.angleToFraction(Float.NaN)
        assertTrue("NaN angle produces NaN fraction", nanFraction.isNaN())

        val nanActiveSweep = nanFraction * AxisPainterGeometry.ARC_SWEEP_ANGLE
        // Guarantee that invalid NaN angles safely bypass active sweep draw call (NaN > 0f evaluates to false)
        assertFalse("NaN sweep must safely fail > 0f check", nanActiveSweep > 0f)

        val (romStartNan, romSweepNan) = AxisPainterGeometry.computeRomSweep(Float.NaN, Float.NaN)
        // Guarantee that invalid NaN ROM ranges safely bypass target ROM arc draw call
        assertFalse("NaN ROM sweep must safely fail > 0f check", romSweepNan > 0f)

        val (romStartPartNan, romSweepPartNan) = AxisPainterGeometry.computeRomSweep(Float.NaN, 90f)
        assertFalse("Partially NaN ROM sweep must safely fail > 0f check", romSweepPartNan > 0f)
    }

    @Test
    fun testGrainSurfaceZeroDimensionAndRapidRecompositions() {
        val generator = ProceduralNoiseGenerator.DEFAULT_INSTANCE

        // 1. Test 0-dimension layouts
        val zeroZero = generator.createFallbackShader(0f, 0f)
        assertNotNull("Shader for 0x0 must not be null", zeroZero)

        val zeroWidth = generator.createFallbackShader(0f, 400f)
        assertNotNull("Shader for 0x400 must not be null", zeroWidth)

        val zeroHeight = generator.createFallbackShader(400f, 0f)
        assertNotNull("Shader for 400x0 must not be null", zeroHeight)

        // 2. Rapid recomposition stress: 1,000 rapid invocations with fluctuating layout sizes
        val dimensions = listOf(
            Pair(0f, 0f),
            Pair(100f, 100f),
            Pair(0f, 500f),
            Pair(360f, 640f),
            Pair(1080f, 1920f),
            Pair(-10f, -10f),
            Pair(412f, 915f)
        )

        // Warmup JIT
        for (i in 0 until 50) {
            val (w, h) = dimensions[i % dimensions.size]
            generator.createFallbackShader(w, h)
        }

        val startTime = System.nanoTime()
        for (i in 0 until 1000) {
            val (w, h) = dimensions[i % dimensions.size]
            val shader = generator.createFallbackShader(w, h)
            assertNotNull("Shader at iteration $i ($w x $h) must not be null", shader)
        }
        val elapsedMs = (System.nanoTime() - startTime) / 1_000_000.0

        // 1,000 shader generations must complete in < 500ms (average < 0.5ms per recomposition, well within 16.6ms 60 FPS frame budget)
        assertTrue("1,000 rapid recomposition shader creations must complete in < 500ms (took ${elapsedMs}ms)", elapsedMs < 500.0)
    }
}

