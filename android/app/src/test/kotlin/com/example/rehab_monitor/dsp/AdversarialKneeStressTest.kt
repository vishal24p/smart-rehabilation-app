package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import java.io.InputStreamReader
import kotlin.math.*

class AdversarialKneeStressTest {

    // =========================================================================
    // 1. Numerical Parity Against Python Reference Outputs (+/-0.05 deg)
    // =========================================================================

    @Test
    fun test_numerical_parity_against_python_reference_fixtures() {
        val stream = javaClass.classLoader?.getResourceAsStream("reference_trajectories.json")
            ?: javaClass.getResourceAsStream("/reference_trajectories.json")
            ?: throw IllegalStateException("reference_trajectories.json not found in test resources")

        val jsonText = InputStreamReader(stream, Charsets.UTF_8).use { it.readText() }
        @Suppress("UNCHECKED_CAST")
        val scenarios = DspMath.parseJson(jsonText) as List<Map<String, Any?>>

        var totalSamplesChecked = 0
        var maxAngleDelta = 0.0
        var maxRomDelta = 0.0

        for (scenario in scenarios) {
            val name = scenario["name"] as String
            @Suppress("UNCHECKED_CAST")
            val rawConfig = scenario["config"] as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val thighAxisRaw = rawConfig["thigh_axis"] as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val shinAxisRaw = rawConfig["shin_axis"] as Map<String, Any?>

            val config = mapOf(
                "ranges_confirmed" to (rawConfig["ranges_confirmed"] == true),
                "mounting_confirmed" to (rawConfig["mounting_confirmed"] == true),
                "thigh_axis" to mapOf(
                    "index" to (thighAxisRaw["index"] as Number).toInt(),
                    "sign" to (thighAxisRaw["sign"] as Number).toInt()
                ),
                "shin_axis" to mapOf(
                    "index" to (shinAxisRaw["index"] as Number).toInt(),
                    "sign" to (shinAxisRaw["sign"] as Number).toInt()
                )
            )

            @Suppress("UNCHECKED_CAST")
            val steps = scenario["steps"] as List<Map<String, Any?>>
            @Suppress("UNCHECKED_CAST")
            val expectedSummary = scenario["summary"] as? Map<String, Any?>

            val processor = RehabSessionEngine()
            val cfgRes = processor.commandMap("configure", config)
            assertEquals("configure in $name", "setup", cfgRes["state"])

            processor.commandMap("standing")

            var inMovement = false
            var inActive = false

            for ((stepIdx, step) in steps.withIndex()) {
                @Suppress("UNCHECKED_CAST")
                val sample = step["sample"] as Map<String, Any?>
                val expectedAngle = (step["expected_angle"] as? Number)?.toDouble()
                val expectedRom = (step["expected_rom"] as? Number)?.toDouble()
                val expectedState = step["expected_state"] as? String
                val expectedCycles = (step["expected_cycles"] as? Number)?.toInt()

                // If python transitioned state to movement/ready/active/ended, sync commands
                if (expectedState == "movement" && !inMovement) {
                    processor.commandMap("movement")
                    inMovement = true
                } else if (expectedState == "active" && !inActive) {
                    if (processor.state == "movement") {
                        val finishRes = processor.commandMap("finish_movement")
                        assertEquals("finish_movement in $name step $stepIdx", "ready", finishRes["state"])
                    }
                    val startRes = processor.commandMap("start")
                    assertEquals("start in $name step $stepIdx", "active", startRes["state"])
                    inActive = true
                }

                val actual = processor.process(sample)
                totalSamplesChecked++

                val actualAngle = actual["angle_deg"] as? Double
                val actualRom = actual["rom_deg"] as? Double
                val actualState = actual["state"] as? String
                val actualCycles = actual["cycles"] as? Int

                if (expectedAngle != null) {
                    assertNotNull("Angle should not be null in $name step $stepIdx", actualAngle)
                    val diff = abs(actualAngle!! - expectedAngle)
                    if (diff > maxAngleDelta) {
                        maxAngleDelta = diff
                    }
                    assertTrue(
                        "Angle delta $diff deg exceeds 0.05 deg tolerance in $name step $stepIdx (Kotlin: $actualAngle, Python: $expectedAngle)",
                        diff <= 0.05
                    )
                }

                if (expectedRom != null) {
                    assertNotNull("ROM should not be null in $name step $stepIdx", actualRom)
                    val diff = abs(actualRom!! - expectedRom)
                    if (diff > maxRomDelta) {
                        maxRomDelta = diff
                    }
                    assertTrue(
                        "ROM delta $diff deg exceeds 0.05 deg tolerance in $name step $stepIdx (Kotlin: $actualRom, Python: $expectedRom)",
                        diff <= 0.05
                    )
                }

                if (expectedCycles != null) {
                    assertEquals("Cycle count mismatch in $name step $stepIdx", expectedCycles, actualCycles)
                }

                if (expectedState != null && expectedState != "ready") {
                    assertEquals("State mismatch in $name step $stepIdx", expectedState, actualState)
                }
            }

            val endRes = processor.commandMap("end")
            assertEquals("end in $name", "ended", endRes["state"])

            if (expectedSummary != null) {
                @Suppress("UNCHECKED_CAST")
                val actualSummary = endRes["summary"] as Map<String, Any?>
                assertEquals(
                    "Summary cycles in $name",
                    (expectedSummary["cycles"] as Number).toInt(),
                    (actualSummary["cycles"] as Number).toInt()
                )
                val expRom = (expectedSummary["rom_deg"] as Number).toDouble()
                val actRom = (actualSummary["rom_deg"] as Number).toDouble()
                val romDiff = abs(actRom - expRom)
                assertTrue("Summary ROM diff $romDiff deg in $name", romDiff <= 0.05)
                assertEquals("Summary interrupted in $name", expectedSummary["interrupted"], actualSummary["interrupted"])
            }
        }

        println("==================================================================")
        println("NUMERICAL PARITY EMPIRICAL VERIFICATION COMPLETE:")
        println("  Total samples evaluated: $totalSamplesChecked")
        println("  Max angle delta observed: $maxAngleDelta deg (bound: +/-0.05 deg)")
        println("  Max ROM delta observed:   $maxRomDelta deg (bound: +/-0.05 deg)")
        println("==================================================================")
        assertTrue("Max angle delta must be within 0.05 deg", maxAngleDelta <= 0.05)
        assertTrue("Max ROM delta must be within 0.05 deg", maxRomDelta <= 0.05)
    }

    // =========================================================================
    // 2. Stress Test Boundary Conditions
    // =========================================================================

    // A. IMU Gyro Saturation & Clipping Bounds
    @Test
    fun test_imu_gyro_and_accel_saturation_boundaries() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")
        assertEquals("active", rig.processor.state)

        // 1. High gyro right below saturation (249.0 dps < 32767/131 = 250.13 dps)
        val subSatSample = rig.sample(30.0).toMutableMap()
        @Suppress("UNCHECKED_CAST")
        val gyroList = (subSatSample["thigh_gyro"] as List<Double>).toMutableList()
        gyroList[1] = 249.0
        subSatSample["thigh_gyro"] = gyroList
        val resSub = rig.processor.process(subSatSample)
        assertEquals("Sub-saturation gyro must remain active", "active", resSub["state"])
        assertNull("No clipping reason on sub-saturation", resSub["reason"])
        assertNotNull("Angle remains valid", resSub["angle_deg"])

        // 2. Gyro saturation above threshold (251.0 dps > 250.13 dps)
        val satSample = rig.sample(30.0).toMutableMap()
        @Suppress("UNCHECKED_CAST")
        val gyroSat = (satSample["thigh_gyro"] as List<Double>).toMutableList()
        gyroSat[1] = 251.0
        satSample["thigh_gyro"] = gyroSat
        val resSat = rig.processor.process(satSample)
        assertEquals("Saturated gyro must transition to interrupted", "interrupted", resSat["state"])
        assertTrue("Reason must mention IMU clipping", (resSat["reason"] as String).contains("IMU clipping"))

        // 3. Raw integer clipping boundaries (raw 32768, -32768)
        val rawRig = KneeKinematicsEngineTest.KneeRig()
        rawRig.calibration(60.0)
        rawRig.processor.commandMap("start")
        val rawSample = rawRig.sample(30.0).toMutableMap()
        rawSample["scaled"] = false
        rawSample["thigh_gyro"] = listOf(0, 32768, 0)
        rawSample["thigh_accel"] = listOf(0, 0, 16384)
        rawSample["shin_gyro"] = listOf(0, 0, 0)
        rawSample["shin_accel"] = listOf(0, 0, 16384)
        val rawRes = rawRig.processor.process(rawSample)
        assertEquals("Raw gyro clipping must interrupt", "interrupted", rawRes["state"])
        assertTrue((rawRes["reason"] as String).contains("IMU clipping"))

        // 4. Extreme raw acceleration clipping (raw -32769 or -2.5g)
        val accelRig = KneeKinematicsEngineTest.KneeRig()
        accelRig.calibration(60.0)
        accelRig.processor.commandMap("start")
        val accelSample = accelRig.sample(30.0).toMutableMap()
        accelSample["thigh_accel"] = listOf(-2.5, 0.0, 0.0)
        val accelRes = accelRig.processor.process(accelSample)
        assertEquals("Accel clipping must interrupt", "interrupted", accelRes["state"])
        assertTrue((accelRes["reason"] as String).contains("IMU clipping"))
    }

    // B. Extreme Angular Acceleration & High-Frequency Alternating Jerk
    @Test
    fun test_extreme_angular_acceleration_and_jerk_stability() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")
        assertEquals("active", rig.processor.state)

        // 1. Extreme angular step acceleration: 0 to 240 dps in 1 sample (dt = 0.05s -> 4800 deg/s^2)
        val stepSample = rig.sample(30.0).toMutableMap()
        stepSample["thigh_gyro"] = listOf(0.0, 240.0, 0.0)
        val stepRes = rig.processor.process(stepSample)
        assertEquals("active", stepRes["state"])
        val angle1 = stepRes["angle_deg"] as Double
        assertFalse("Angle must not be NaN", angle1.isNaN())
        assertFalse("Angle must not be infinite", angle1.isInfinite())

        // 2. High frequency alternating jerk (+200 dps, -200 dps) for 50 cycles
        for (i in 0 until 50) {
            val jerkGyro = if (i % 2 == 0) 200.0 else -200.0
            val jerkSample = rig.sample(30.0).toMutableMap()
            jerkSample["thigh_gyro"] = listOf(0.0, jerkGyro, 0.0)
            val jerkRes = rig.processor.process(jerkSample)
            assertEquals("active", jerkRes["state"])
            val curAngle = jerkRes["angle_deg"] as Double
            assertFalse("Angle must remain finite under extreme jerk", curAngle.isNaN() || curAngle.isInfinite())
            assertTrue("Angle must remain wrapped in [-180, 180]", curAngle in -180.0..180.0)
        }
    }

    // C. Rapid Movement Direction Changes & False Cycle Prevention
    @Test
    fun test_rapid_direction_changes_and_false_cycle_prevention() {
        // 1. Calibration phase: reverse bending past -10 deg triggers direction inconsistency
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.standing()
        rig.processor.commandMap("movement")
        rig.feed(seconds = 0.35)

        // First bend in positive direction
        rig.ramp(40.0)
        rig.feed(40.0)
        rig.ramp(0.0)
        rig.feed(seconds = 0.5)

        // Now reverse and bend in negative direction past -10 deg
        rig.ramp(-15.0)
        val negRes = rig.feed(-15.0)
        assertEquals("needs_calibration", negRes["state"])
        assertTrue(
            "Reason must report bend direction inconsistent",
            (negRes["reason"] as String).contains("Bend direction inconsistent")
        )

        // 2. Active session: rapid oscillating chatter around bend threshold (no hold)
        val activeRig = KneeKinematicsEngineTest.KneeRig()
        activeRig.calibration(60.0)
        activeRig.processor.commandMap("start")
        assertEquals("active", activeRig.processor.state)

        // Rapid chatter: 5 rapid excursions to 25 deg returning to 0 in 500ms each (below MIN_CYCLE_S 1.0s and HOLD_S 0.25s; velocity 100 dps < 250 dps clipping limit)
        for (i in 0 until 5) {
            activeRig.ramp(25.0, seconds = 0.25)
            activeRig.ramp(0.0, seconds = 0.25)
        }
        val chatterSnap = activeRig.processor.snapshotMap()
        assertEquals("Chatter must remain active", "active", activeRig.processor.state)
        assertEquals("Chatter must not count false cycles", 0, activeRig.processor.cycleTimes.size)
        assertEquals("ROM tracks instantaneous angular excursion", 25.0, chatterSnap["rom_deg"] as Double, 0.05)

        // 3. Legitimate cycle with required hold
        activeRig.ramp(60.0, seconds = 1.0)
        activeRig.feed(60.0, seconds = 0.5) // Hold > 0.250s
        activeRig.ramp(0.0, seconds = 1.0)
        activeRig.feed(0.0, seconds = 0.5) // Hold > 0.250s

        assertEquals("Legitimate cycle must be counted exactly once", 1, activeRig.processor.cycleTimes.size)
        assertEquals("ROM must equal 60.0 deg", 60.0, activeRig.processor.snapshotMap()["rom_deg"] as Double, 0.05)
    }

    // D. FSR Noise Fluctuations & Contact Dwell Gating
    @Test
    fun test_fsr_noise_fluctuations_and_dwell_filter() {
        val processor = RehabSessionEngine()
        var t = 0L
        fun feed(right: Int, left: Int = 100, count: Int = 1): Map<String, Any?> {
            var res = processor.snapshotMap()
            for (i in 0 until count) {
                res = processor.process(mapOf("time_us" to t, "fsr" to right, "fsr_left" to left))
                t += 50000L
            }
            return res
        }

        // Two-point calibration: unloaded 100, loaded 900
        processor.commandMap("heel_unloaded")
        feed(100, 100, count = 42)
        processor.commandMap("heel_loaded")
        feed(900, 900, count = 42)

        // Thresholds: on = 100 + 0.65*800 = 620, off = 100 + 0.35*800 = 380
        // Currently contact is null
        // 1. Send single spike of 800 for 50ms (< 100ms dwell time)
        feed(800, 100, count = 1)
        assertNull("Spike under 100ms dwell must not trigger contact", processor.heel.heelContact)

        // Immediately drop back to 100
        feed(100, 100, count = 2)
        assertNull("Contact candidate must clear without state flip", processor.heel.heelContact)

        // 2. Sustain 800 for 150ms (> 100ms dwell time)
        feed(800, 100, count = 3) // 3 * 50ms = 150ms
        assertEquals("Sustained load must confirm heel contact", true, processor.heel.heelContact)

        // 3. Noise below deadband during heel zero share:
        val zeroProcessor = RehabSessionEngine()
        zeroProcessor.commandMap("heel_restore", mapOf(
            "version" to 1, "adc_max" to 1023,
            "left" to mapOf("baseline" to 20.0, "deadband" to 10.0),
            "right" to mapOf("baseline" to 20.0, "deadband" to 10.0)
        ))

        var zt = 0L
        // Inject baseline noise between 20 and 28 ADC (delta <= deadband 10)
        for (i in 0 until 20) {
            val noiseR = 20 + (i % 8)
            val noiseL = 20 + ((i * 3) % 8)
            val res = zeroProcessor.process(mapOf("time_us" to zt, "fsr" to noiseR, "fsr_left" to noiseL))
            zt += 50000L
            assertNull("Sub-deadband noise must not produce false right share", res["heel_share_right"])
            assertNull("Sub-deadband noise must not produce false left share", res["heel_share_left"])
            assertEquals("No load detected", res["heel_share_reason"])
        }

        // 4. ADC saturation (0 or 1023)
        val satRes = zeroProcessor.process(mapOf("time_us" to zt, "fsr" to 1023, "fsr_left" to 50))
        assertTrue("FSR 1023 must flag saturation", zeroProcessor.heel.heelSaturated)
        assertEquals("Heel ADC saturated", satRes["heel_share_reason"])
    }

    // E. Sample Time Discontinuities (dt=0, dt<0, dt=250ms, dt=251ms, micro-dt)
    @Test
    fun test_sample_time_discontinuities_and_gap_handling() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")
        assertEquals("active", rig.processor.state)

        // 1. Duplicate timestamp (dt = 0): must drop cleanly without state mutation
        val s1 = rig.sample(0.0)
        val r1 = rig.processor.process(s1)
        val angle1 = r1["angle_deg"] as Double

        val sDup = s1.toMap() // Same time_us
        val rDup = rig.processor.process(sDup)
        assertEquals("Duplicate timestamp must preserve state", "active", rDup["state"])
        assertEquals("Duplicate timestamp must preserve angle", angle1, rDup["angle_deg"] as Double, 0.0001)

        // 2. Micro-dt: 1 microsecond interval
        val sMicro = rig.sample(0.0).toMutableMap()
        sMicro["time_us"] = (s1["time_us"] as Long) + 1L
        val rMicro = rig.processor.process(sMicro)
        assertEquals("Micro-dt must remain active", "active", rMicro["state"])
        assertFalse("Micro-dt must not produce NaN", (rMicro["angle_deg"] as Double).isNaN())

        // 3. Exact threshold gap: dt = 250,000 us (MAX_GAP_S = 0.250s)
        val sExact = rig.sample(0.0).toMutableMap()
        sExact["time_us"] = (sMicro["time_us"] as Long) + 250000L
        val rExact = rig.processor.process(sExact)
        assertEquals("Exact 250ms gap must remain active", "active", rExact["state"])

        // 4. Exceeding gap: dt = 251,000 us (> 250ms gap)
        val sOver = rig.sample(0.0).toMutableMap()
        sOver["time_us"] = (sExact["time_us"] as Long) + 251000L
        val rOver = rig.processor.process(sOver)
        assertEquals("Gap exceeding 250ms must interrupt active session", "interrupted", rOver["state"])
        assertTrue("Reason must state device sample gap", (rOver["reason"] as String).contains("Device sample gap 251 ms"))
        @Suppress("UNCHECKED_CAST")
        val summary = rOver["summary"] as Map<String, Any?>
        assertEquals("Summary must record interrupted = true", true, summary["interrupted"])

        // 5. Timestamp reset (t < lastT): e.g. device reboot or counter rollover
        val rigReset = KneeKinematicsEngineTest.KneeRig()
        rigReset.calibration(60.0)
        rigReset.processor.commandMap("start")
        val sCur = rigReset.sample(0.0)
        rigReset.processor.process(sCur)

        // Inject timestamp rollback from 10,000,000 to 500,000 us
        val sReset = rigReset.sample(0.0).toMutableMap()
        sReset["time_us"] = 500000L
        val rReset = rigReset.processor.process(sReset)
        assertEquals("Timestamp reset must interrupt active session", "interrupted", rReset["state"])
        assertTrue("Reason must state timestamp reset", (rReset["reason"] as String).contains("Device timestamp reset"))
    }
}
