package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import kotlin.math.*

class EmpiricalChallengerTest {

    companion object {
        fun thighReference(peak: Double = 60.0): Map<String, Any?> {
            return mapOf(
                "exercise_id" to "squat",
                "measurement_version" to "thigh_tilt_v1",
                "reference_peak_deg" to peak,
                "bend_threshold_deg" to peak * 0.6,
                "upright_band_deg" to 10.0,
                "placement" to "front_thigh",
                "recorded_at" to "2026-10-06T00:00:00Z"
            )
        }

        fun gaitConfig(): Map<String, Any?> {
            return mapOf(
                "ranges_confirmed" to true,
                "mounting_confirmed" to true,
                "forefoot_mapping_confirmed" to true,
                "thigh_axis" to mapOf("index" to 1, "sign" to 1),
                "shin_axis" to mapOf("index" to 1, "sign" to 1)
            )
        }

        fun doubleToRatio(v: Double): Pair<BigInteger, BigInteger> {
            val bits = java.lang.Double.doubleToRawLongBits(v)
            val sign = if (bits < 0) -1 else 1
            val exponent = ((bits ushr 52) and 0x7FFL).toInt()
            val mantissa = bits and 0xFFFFFFFFFFFFFL
            return if (exponent == 0) {
                val num = BigInteger.valueOf(sign * mantissa)
                val den = BigInteger.ONE.shiftLeft(1074)
                val gcd = num.gcd(den)
                Pair(num.divide(gcd), den.divide(gcd))
            } else {
                val fullMantissa = mantissa or 0x10000000000000L
                val shift = exponent - 1023 - 52
                if (shift >= 0) {
                    Pair(BigInteger.valueOf(sign * fullMantissa).shiftLeft(shift), BigInteger.ONE)
                } else {
                    val num = BigInteger.valueOf(sign * fullMantissa)
                    val den = BigInteger.ONE.shiftLeft(-shift)
                    val gcd = num.gcd(den)
                    Pair(num.divide(gcd), den.divide(gcd))
                }
            }
        }

        fun pythonDisplayTenthsReference(angle: Double): Long {
            val (num, den) = doubleToRatio(angle)
            val numerator = num.multiply(BigInteger.valueOf(20)).add(den)
            val denominator = den.multiply(BigInteger.valueOf(2))
            return numerator.divide(denominator).toLong()
        }
    }

    class ThighRig {
        val processor = ThighKinematicsEngine()
        var t = 0L
        var previous = 0.0

        fun sample(angle: Double = 0.0): Map<String, Any?> {
            val radians = Math.toRadians(angle)
            val s = mapOf(
                "time_us" to t,
                "scaled" to true,
                "fsr" to 100,
                "fsr_left" to 100,
                "thigh_accel" to listOf(sin(radians), 0.0, cos(radians)),
                "thigh_gyro" to listOf(0.0, -(angle - previous) / 0.05, 0.0),
                "shin_accel" to null,
                "shin_gyro" to null
            )
            t += 50000L
            previous = angle
            return s
        }

        fun feed(angle: Double = 0.0, seconds: Double = 0.5): Map<String, Any?> {
            var result = processor.snapshot()
            val count = (seconds / 0.05).roundToInt()
            for (i in 0 until count) {
                result = processor.process(sample(angle))
            }
            return result
        }

        fun ramp(angle: Double, seconds: Double = 1.0): Map<String, Any?> {
            val start = previous
            var result = processor.snapshot()
            val count = (seconds / 0.05).roundToInt()
            for (i in 1..count) {
                result = processor.process(sample(start + (angle - start) * i / count))
            }
            return result
        }

        fun begin(recording: Boolean = false, peak: Double = 60.0): Map<String, Any?> {
            val action = if (recording) "thigh_reference_begin" else "thigh_session_begin"
            processor.command(action, mapOf("exercise_id" to "squat", "reference" to thighReference(peak)))
            return feed(seconds = 3.1)
        }
    }

    class GaitRig {
        val processor = GaitSessionEngine()
        var t = 0L

        fun feed(right: Int = 100, left: Int = 100, seconds: Double = 0.1, changes: Map<String, Any?> = emptyMap()): Map<String, Any?> {
            val count = (seconds * 50).roundToInt()
            for (i in 0 until count) {
                val sample = mutableMapOf<String, Any?>(
                    "time_us" to t,
                    "fsr" to right,
                    "fsr_left" to left,
                    "scaled" to true,
                    "thigh_accel" to listOf(0.0, 0.0, 1.0),
                    "thigh_gyro" to listOf(0.0, 0.0, 0.0),
                    "shin_accel" to listOf(0.0, 0.0, 1.0),
                    "shin_gyro" to listOf(0.0, 0.0, 0.0)
                )
                sample.putAll(changes)
                processor.process(sample)
                t += 20000L
            }
            return processor.snapshot()
        }

        fun calibrate() {
            processor.command("gait_configure", gaitConfig())
            processor.command("gait_forefoot_unloaded")
            feed(100, 100, seconds = 2.1)
            processor.command("gait_forefoot_loaded")
            feed(900, 900, seconds = 2.1)
            processor.command("gait_standing")
            feed(900, 900, seconds = 3.1)
            assertEquals("ready", processor.snapshot()["state"])
        }

        fun begin(reference: Map<*, *>? = null, distance: Double = 12.0) {
            val cfg = mutableMapOf<String, Any?>("distance_m" to distance, "tolerance_pct" to 20.0)
            if (reference != null) cfg["reference"] = reference
            processor.command(if (reference != null) "gait_session_begin" else "gait_reference_begin", cfg)
        }
    }

    // =========================================================================
    // SECTION 1: Thigh Kinematics Edge Cases
    // =========================================================================

    @Test
    fun test_thigh_gap_exactly_10s_triggers_interrupt() {
        val rig = ThighRig()
        rig.begin(recording = false)
        assertEquals("active", rig.processor.state)

        // Advance timestamp by exactly 10.0 seconds (10,000,000 us)
        rig.t += 10000000L - 50000L
        val res = rig.processor.process(rig.sample())
        assertEquals("interrupted", res["state"])
        assertTrue((res["reason"] as String).contains("10.0 seconds"))
    }

    @Test
    fun test_thigh_gap_sub_10s_recovers_gracefully() {
        val rig = ThighRig()
        rig.begin(recording = false)
        assertEquals("active", rig.processor.state)

        // Advance timestamp by 9.95 seconds (9,950,000 us) - strictly under 10.0s threshold
        rig.t += 9950000L - 50000L
        val res = rig.processor.process(rig.sample())
        assertEquals("active", res["state"])
        assertFalse(rig.processor.waitingForSensor)
        assertNotNull(res["tilt_deg"])
    }

    @Test
    fun test_thigh_gap_over_10s_triggers_interrupt() {
        val rig = ThighRig()
        rig.begin(recording = false)
        assertEquals("active", rig.processor.state)

        // Advance timestamp by 10.05 seconds (10,050,000 us)
        rig.t += 10050000L - 50000L
        val res = rig.processor.process(rig.sample())
        assertEquals("interrupted", res["state"])
        assertTrue((res["reason"] as String).contains("10.1 seconds") || (res["reason"] as String).contains("10.0 seconds"))
    }

    @Test
    fun test_thigh_inflight_cycle_at_depth_retained_across_gap() {
        val rig = ThighRig()
        rig.begin(recording = false, peak = 60.0)

        // Bend down past reference depth (65.0 deg > 60.0 deg)
        rig.ramp(65.0, seconds = 1.0)
        rig.feed(65.0, seconds = 0.2)
        assertEquals("depth_reached", rig.processor.snapshot()["rep_phase"])
        assertTrue(rig.processor.atReferenceDepth())
        val peakBeforeGap = rig.processor.cyclePeak
        assertTrue("Cycle peak should be >= 60.0", peakBeforeGap >= 60.0)

        // Sensor gap of 4.0 seconds (under 10.0s)
        rig.t += 4000000L
        val resAfterGap = rig.processor.process(rig.sample(65.0))
        assertEquals("active", resAfterGap["state"])
        assertEquals("depth_reached", resAfterGap["rep_phase"])
        // Verify cycle peak was NOT cleared
        assertEquals(peakBeforeGap, rig.processor.cyclePeak, 0.001)

        // Return to upright standing (0.0 deg <= upright_band 10.0 deg)
        rig.ramp(0.0, seconds = 1.0)
        rig.feed(0.0, seconds = 0.2)

        // Repetition MUST be counted!
        assertEquals(1, rig.processor.repetitions)
        assertEquals(peakBeforeGap, rig.processor.latestPeak!!, 0.05)
        assertEquals(peakBeforeGap, rig.processor.lastCompletedCyclePeak!!, 0.05)
    }

    @Test
    fun test_thigh_inflight_cycle_below_depth_cleared_across_gap() {
        val rig = ThighRig()
        rig.begin(recording = false, peak = 60.0)

        // Bend partially (35.0 deg < 60.0 deg, not at reference depth)
        rig.ramp(35.0, seconds = 1.0)
        rig.feed(35.0, seconds = 0.2)
        assertEquals("moving", rig.processor.snapshot()["rep_phase"])
        assertFalse(rig.processor.atReferenceDepth())

        // Sensor gap of 4.0 seconds
        rig.t += 4000000L
        val resAfterGap = rig.processor.process(rig.sample(35.0))
        assertEquals("active", resAfterGap["state"])

        // In-flight cycle must be cleared because it never achieved reference depth
        assertEquals(0.0, rig.processor.cyclePeak, 0.001)
        assertNull(rig.processor.departure)

        // Return to upright
        rig.ramp(0.0, seconds = 1.0)
        rig.feed(0.0, seconds = 0.2)

        // Repetition must NOT be counted
        assertEquals(0, rig.processor.repetitions)
    }

    @Test
    fun test_thigh_zero_crossing_and_numerical_clamping() {
        val rig = ThighRig()
        rig.begin(recording = false)

        // Exactly aligned with zeroGravity (dot product ~ 1.0)
        val sampleZero = rig.sample(0.0)
        val resZero = rig.processor.process(sampleZero)
        assertEquals(0.0, (resZero["tilt_deg"] as Number).toDouble(), 0.05)

        // Feed tilt exactly on upright band boundary (10.0 deg)
        rig.ramp(10.0, seconds = 0.5)
        // At exactly 10.0, departure should not occur (condition is currentTilt > band)
        assertEquals(0, rig.processor.repetitions)

        // Cross boundary slightly: 10.01 deg
        rig.ramp(10.01, seconds = 0.1)
        assertNotNull(rig.processor.departure)

        // Return to 10.0 deg (condition is currentTilt <= band)
        rig.ramp(10.0, seconds = 0.1)
        // Completed cycle
        assertNull(rig.processor.departure)
    }

    @Test
    fun test_thigh_display_tenths_half_up_adversarial_oracle() {
        // Compare DspMath.displayTenths against exact Python integer ratio oracle
        val testAngles = mutableListOf(
            0.0, 0.04999999999999999, 0.05, 0.05000000000000001,
            0.14999999999999999, 0.15, 0.15000000000000002,
            0.24999999999999999, 0.25, 0.25000000000000006,
            0.35, 0.45, 0.55, 0.65, 0.75, 0.85, 0.95,
            1.05, 1.15, 1.25, 1.35, 1.45, 1.55, 1.65, 1.75, 1.85, 1.95,
            29.95, 30.05, 57.15, 57.25, 57.45, 57.51, 57.54,
            59.95, 60.05, 89.95, 90.05, 179.95, 180.0
        )
        // Generate systematic grid of 1,000 floats from 0.0 to 100.0 around tenths
        for (i in 0..1000) {
            val base = i * 0.1
            testAngles.add(base + 0.05)
            testAngles.add(base + 0.0499999)
            testAngles.add(base + 0.0500001)
        }

        for (angle in testAngles) {
            val expected = pythonDisplayTenthsReference(angle)
            val actual = DspMath.displayTenths(angle)
            assertEquals("Mismatch for angle $angle", expected, actual)
        }
    }

    // =========================================================================
    // SECTION 2: Gait Session Edge Cases
    // =========================================================================

    @Test
    fun test_gait_simultaneous_heel_strikes_triggers_immediate_interrupt() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.feed(seconds = 0.1)

        // Establish initial right strike
        rig.feed(900, 100, seconds = 0.2) // right contact loaded
        rig.feed(100, 100, seconds = 0.2) // swing

        // Now trigger simultaneous contact on both feet at the exact same timestamp
        // FSR switches to loaded for both feet simultaneously
        val snap = rig.feed(900, 900, seconds = 0.2)
        assertEquals("interrupted", snap["state"])
        val reason = snap["reason"] as String
        assertTrue(
            "Expected simultaneous or same-side event fault, got: $reason",
            reason.contains("Simultaneous forefoot events") || reason.contains("Repeated same-side forefoot event")
        )
    }

    @Test
    fun test_gait_debouncing_dwell_jitter_59ms_rejected_61ms_accepted() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.feed(seconds = 0.1)

        // Case A: 59ms dwell (< 60ms CONTACT_DWELL_S)
        // 50Hz = 20ms/sample. 2 samples = 40ms, 3 samples = 60ms.
        // Let's control microsecond timestamps directly!
        val t0 = rig.t
        // Send a candidate pulse that lasts 59,000 us (59ms)
        val sample1 = mutableMapOf<String, Any?>(
            "time_us" to t0,
            "fsr" to 900, "fsr_left" to 100, "scaled" to true,
            "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0),
            "shin_accel" to listOf(0.0, 0.0, 1.0), "shin_gyro" to listOf(0.0, 0.0, 0.0)
        )
        rig.processor.process(sample1)

        val sample2 = mutableMapOf<String, Any?>(
            "time_us" to t0 + 59000L,
            "fsr" to 900, "fsr_left" to 100, "scaled" to true,
            "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0),
            "shin_accel" to listOf(0.0, 0.0, 1.0), "shin_gyro" to listOf(0.0, 0.0, 0.0)
        )
        rig.processor.process(sample2)

        // At 59ms, dwell is 0.059 < 0.060. contacts["right"] must NOT yet be true!
        assertNotEquals(true, rig.processor.contacts["right"])
        assertEquals(0, rig.processor.steps["right"])

        // Drop back to unloaded (100) at 60,000 us - pulse was under 60ms!
        val sample3 = mutableMapOf<String, Any?>(
            "time_us" to t0 + 60000L,
            "fsr" to 100, "fsr_left" to 100, "scaled" to true,
            "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0),
            "shin_accel" to listOf(0.0, 0.0, 1.0), "shin_gyro" to listOf(0.0, 0.0, 0.0)
        )
        rig.processor.process(sample3)
        // Still no contact registered!
        assertNotEquals(true, rig.processor.contacts["right"])
        assertEquals(0, rig.processor.steps["right"])

        // Case B: 61ms dwell (>= 60ms CONTACT_DWELL_S)
        val t1 = t0 + 100000L
        val sample4 = mutableMapOf<String, Any?>(
            "time_us" to t1,
            "fsr" to 900, "fsr_left" to 100, "scaled" to true,
            "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0),
            "shin_accel" to listOf(0.0, 0.0, 1.0), "shin_gyro" to listOf(0.0, 0.0, 0.0)
        )
        rig.processor.process(sample4)

        val sample5 = mutableMapOf<String, Any?>(
            "time_us" to t1 + 61000L,
            "fsr" to 900, "fsr_left" to 100, "scaled" to true,
            "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0),
            "shin_accel" to listOf(0.0, 0.0, 1.0), "shin_gyro" to listOf(0.0, 0.0, 0.0)
        )
        rig.processor.process(sample5)
        // At 61ms, dwell is 0.061 >= 0.060. Contact MUST register!
        assertEquals(true, rig.processor.contacts["right"])
    }

    @Test
    fun test_gait_zero_strides_summary_output() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        // Feed standing still with no steps
        rig.feed(seconds = 2.0)
        val snap = rig.processor.command("gait_reference_finish")
        assertEquals("ended", snap["state"])
        assertEquals("insufficient_data", snap["comparison"])

        @Suppress("UNCHECKED_CAST")
        val summary = snap["summary"] as Map<String, Any?>
        assertEquals("insufficient_data", summary["comparison"])
        assertFalse(summary["interrupted"] as Boolean)

        @Suppress("UNCHECKED_CAST")
        val metrics = summary["metrics"] as Map<String, Any?>
        assertEquals(0, metrics["right_steps"])
        assertEquals(0, metrics["left_steps"])
        assertEquals(0, metrics["right_strides"])
        assertEquals(0, metrics["left_strides"])
        assertNull(metrics["cadence_spm"])
        assertNull(metrics["right_step_time_s"])
        assertNull(metrics["left_step_time_s"])
        assertNull(metrics["right_stride_time_s"])
        assertNull(metrics["left_stride_time_s"])
        assertNull(metrics["timing_asymmetry_pct"])
        assertNull(metrics["average_step_length_m"])
        assertNull(metrics["average_stride_length_m"])
        assertNull(metrics["right_forefoot_loaded_s"])
        assertNull(metrics["left_forefoot_loaded_s"])
    }

    @Test
    fun test_gait_bilateral_symmetry_calculations() {
        val engine = GaitSessionEngine()
        engine.state = "active"

        // Sub-test A: Identical step times (right = 0.5s, left = 0.5s)
        engine.stepTimes["right"] = mutableListOf(0.5, 0.5, 0.5)
        engine.stepTimes["left"] = mutableListOf(0.5, 0.5, 0.5)
        val metsIdentical = engine.metrics()
        assertEquals(0.0, (metsIdentical["timing_asymmetry_pct"] as Number).toDouble(), 1e-6)

        // Sub-test B: Known asymmetry (right = 0.6s, left = 0.4s)
        // mean = 0.5s, diff = 0.2s, asymmetry = 100 * 0.2 / 0.5 = 40.0%
        engine.stepTimes["right"] = mutableListOf(0.6, 0.6)
        engine.stepTimes["left"] = mutableListOf(0.4, 0.4)
        val metsAsym = engine.metrics()
        assertEquals(40.0, (metsAsym["timing_asymmetry_pct"] as Number).toDouble(), 1e-6)

        // Sub-test C: Single-sided only (left is empty) -> asymmetry must be null, no divide-by-zero
        engine.stepTimes["right"] = mutableListOf(0.6)
        engine.stepTimes["left"] = mutableListOf()
        val metsSingle = engine.metrics()
        assertNull(metsSingle["timing_asymmetry_pct"])

        // Sub-test D: Extreme skew (right = 1.98s, left = 0.02s)
        // mean = 1.0s, diff = 1.96s, asymmetry = 196.0%
        engine.stepTimes["right"] = mutableListOf(1.98)
        engine.stepTimes["left"] = mutableListOf(0.02)
        val metsExtreme = engine.metrics()
        assertEquals(196.0, (metsExtreme["timing_asymmetry_pct"] as Number).toDouble(), 1e-6)
    }

    // =========================================================================
    // SECTION 3: Chaquopy Decoupling Verification
    // =========================================================================

    @Test
    fun test_chaquopy_decoupling_zero_python_in_dsp_package() {
        // Inspect all classes in com.example.rehab_monitor.dsp
        val dspClasses = listOf(
            DspMath::class.java,
            DualHeelClassifier::class.java,
            KneeKinematicsEngine::class.java,
            ThighKinematicsEngine::class.java,
            GaitSessionEngine::class.java,
            RehabSessionEngine::class.java,
            SensorParser::class.java
        )

        for (cls in dspClasses) {
            // Verify class loader doesn't link Chaquopy
            for (field in cls.declaredFields) {
                assertFalse(
                    "Field ${field.name} in ${cls.simpleName} references Chaquopy",
                    field.type.name.contains("chaquo") || field.type.name.contains("python")
                )
            }
            for (method in cls.declaredMethods) {
                assertFalse(
                    "Method ${method.name} in ${cls.simpleName} return type references Chaquopy",
                    method.returnType.name.contains("chaquo") || method.returnType.name.contains("python")
                )
                for (param in method.parameterTypes) {
                    assertFalse(
                        "Method ${method.name} in ${cls.simpleName} parameter references Chaquopy",
                        param.name.contains("chaquo") || param.name.contains("python")
                    )
                }
            }
        }
    }

    @Test
    fun test_chaquopy_decoupling_streaming_pipeline_runs_pure_kotlin() {
        // Instantiate pure Kotlin RehabSessionEngine without Python runtime
        val engine = RehabSessionEngine(scaleConfirmed = true)
        val parser = SensorParser(scaleConfirmed = true, processor = engine)

        // Send header first
        val headerLine = SensorParser.HEADER.joinToString(",")
        assertNull(parser.processLine(headerLine))

        // Process a batch of valid CSV lines
        val lines = listOf(
            "1000,0,0,16384,0,0,0,0,0,16384,0,0,0,100",
            "30000,0,0,16384,0,0,0,0,0,16384,0,0,0,100",
            "50000,0,0,16384,0,0,0,0,0,16384,0,0,0,100"
        )

        for (line in lines) {
            val output = parser.processLine(line)
            assertNotNull("Output should not be null for line: $line", output)
            assertTrue(output!!.contains("\"analytics\""))
        }

        val snap = engine.snapshot()
        assertTrue(snap.contains("\"angle_deg\""))
        assertTrue(snap.contains("\"thigh\""))
        assertTrue(snap.contains("\"gait\""))
    }
}
