package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class RehabSessionEngineTest {

    @Test
    fun test_gap_interrupts_gait_but_preserves_reached_thigh_depth() {
        val processor = RehabSessionEngine()
        val rig = GaitSessionEngineTest.GaitRig(processor)
        rig.calibrate()

        processor.commandMap("thigh_session_begin", mapOf(
            "exercise_id" to "squat",
            "reference" to ThighKinematicsEngineTest.reference()
        ))
        rig.feed(900, 900, seconds = 3.1)
        rig.begin()

        for (angle in 1..60) {
            val radians = Math.toRadians(angle.toDouble())
            rig.feed(900, 900, seconds = 0.02, changes = mapOf(
                "thigh_accel" to listOf(sin(radians), 0.0, cos(radians)),
                "thigh_gyro" to listOf(0.0, -50.0, 0.0)
            ))
        }

        assertEquals("depth_reached", processor.thigh.snapshot()["rep_phase"])
        assertEquals("recording", processor.gait.state)

        // Induce 500ms gap
        rig.t += 500000L
        rig.feed(900, 900, seconds = 0.02)
        val snapshot = processor.snapshotMap()

        @Suppress("UNCHECKED_CAST")
        val gaitSnap = snapshot["gait"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val thighSnap = snapshot["thigh"] as Map<String, Any?>

        assertEquals("interrupted", gaitSnap["state"])
        @Suppress("UNCHECKED_CAST")
        val gaitSummary = gaitSnap["summary"] as Map<String, Any?>
        assertEquals(true, gaitSummary["interrupted"])

        assertEquals("active", thighSnap["state"])
        assertEquals(1, thighSnap["repetitions"])

        rig.feed(900, 900, seconds = 0.5)
        assertEquals(1, processor.thigh.repetitions)
    }

    @Test
    fun test_dual_heel_equal_skew_negative_and_no_load() {
        val processor = RehabSessionEngine()
        var t = 0L

        fun feed(right: Int, left: Int? = null, count: Int = 1): Map<String, Any?> {
            var res = processor.snapshotMap()
            for (i in 0 until count) {
                val sample = mutableMapOf<String, Any?>("time_us" to t, "fsr" to right)
                if (left != null) sample["fsr_left"] = left
                res = processor.process(sample)
                t += 50000L
            }
            return res
        }

        processor.commandMap("heel_unloaded")
        feed(100, 100, count = 42)
        processor.commandMap("heel_loaded")
        feed(900, 500, count = 42)

        val equal = feed(300, 300)
        assertEquals(50.0, (equal["heel_share_right"] as Number).toDouble(), 0.01)
        assertEquals(50.0, (equal["heel_share_left"] as Number).toDouble(), 0.01)

        val skewed = feed(700, 300)
        assertEquals(75.0, (skewed["heel_share_right"] as Number).toDouble(), 0.01)
        assertEquals(25.0, (skewed["heel_share_left"] as Number).toDouble(), 0.01)

        val negativeRight = feed(90, 300)
        assertEquals(0.0, (negativeRight["heel_share_right"] as Number).toDouble(), 0.01)
        assertEquals(100.0, (negativeRight["heel_share_left"] as Number).toDouble(), 0.01)

        val noLoad = feed(104, 102)
        assertNull(noLoad["heel_share_right"])
        assertEquals("No load detected", noLoad["heel_share_reason"])
    }

    @Test
    fun test_zero_share_keeps_both_small_signals_above_combined_noise() {
        val processor = RehabSessionEngine()
        val payload = mapOf(
            "version" to 1, "adc_max" to 1023,
            "left" to mapOf("baseline" to 13.0, "deadband" to 5.0),
            "right" to mapOf("baseline" to 13.0, "deadband" to 5.0)
        )
        processor.commandMap("heel_restore", payload)

        var t = 0L
        fun feed(right: Int, left: Int): Map<String, Any?> {
            val sample = mapOf("time_us" to t, "fsr" to right, "fsr_left" to left)
            val res = processor.process(sample)
            t += 50000L
            return res
        }

        val share1 = feed(18, 19)
        assertEquals(100.0 * 5.0 / 11.0, (share1["heel_share_right"] as Number).toDouble(), 0.01)
        assertEquals(100.0 * 6.0 / 11.0, (share1["heel_share_left"] as Number).toDouble(), 0.01)

        val noLoad = feed(18, 18)
        assertNull(noLoad["heel_share_right"])
        assertEquals("No load detected", noLoad["heel_share_reason"])
    }

    @Test
    fun test_zero_share_smooths_signals_then_clears_on_release() {
        val processor = RehabSessionEngine()
        val payload = mapOf(
            "version" to 1, "adc_max" to 1023,
            "left" to mapOf("baseline" to 13.0, "deadband" to 5.0),
            "right" to mapOf("baseline" to 13.0, "deadband" to 5.0)
        )
        processor.commandMap("heel_restore", payload)

        var t = 0L
        fun feed(right: Int, left: Int): Map<String, Any?> {
            val sample = mapOf("time_us" to t, "fsr" to right, "fsr_left" to left)
            val res = processor.process(sample)
            t += 50000L
            return res
        }

        for (i in 0 until 30) {
            feed(13, 113)
        }
        val step1 = feed(113, 13)
        val shareRight = (step1["heel_share_right"] as Number).toDouble()
        assertTrue("Signal should be smoothed during step transition: $shareRight", shareRight > 0.0 && shareRight < 100.0)

        var settled = step1
        for (i in 0 until 30) {
            settled = feed(113, 13)
        }
        assertEquals(100.0, (settled["heel_share_right"] as Number).toDouble(), 0.01)

        val released = feed(13, 13)
        assertNull(released["heel_share_right"])
        assertEquals("No load detected", released["heel_share_reason"])
    }

    @Test
    fun test_zero_capture_requires_both_duration_and_forty_frames() {
        val processor = RehabSessionEngine()
        processor.commandMap("heel_zero")

        var t = 0L
        // 39 frames over 3.9s
        for (i in 0 until 39) {
            processor.process(mapOf("time_us" to t, "fsr" to 100, "fsr_left" to 100))
            t += 100000L
        }
        assertEquals("heel_zero", processor.state)

        // 40th frame completes capture
        processor.process(mapOf("time_us" to t, "fsr" to 100, "fsr_left" to 100))
        assertEquals("setup", processor.state)
        assertEquals(1.0, processor.progress, 0.001)
        assertNotNull(processor.heel.heelZero)
    }

    @Test
    fun test_two_complete_cycles_duration_rom_and_no_double_count() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")
        assertEquals("active", rig.processor.state)

        // Cycle 1: ramp to 60, feed, ramp to 0, feed
        rig.cycle(60.0)
        assertEquals(1, rig.processor.cycleTimes.size)
        assertEquals(60.0, rig.processor.snapshotMap()["rom_deg"] as Double, 0.05)

        // Cycle 2: ramp to 60, feed, ramp to 0, feed
        rig.cycle(60.0)
        assertEquals(2, rig.processor.cycleTimes.size)

        // End session and verify summary
        val endSnap = rig.processor.commandMap("end")
        assertEquals("ended", endSnap["state"])
        @Suppress("UNCHECKED_CAST")
        val summary = endSnap["summary"] as Map<String, Any?>
        assertEquals(2, summary["cycles"])
        assertEquals(60.0, summary["rom_deg"] as Double, 0.05)
        assertEquals(false, summary["interrupted"])
    }

    @Test
    fun test_half_cycle_short_return_and_minimum_cycle_time() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")

        // Bend only to 20 degrees (below bend threshold 36 deg)
        rig.ramp(20.0)
        rig.feed(20.0)
        rig.ramp(0.0)
        rig.feed(0.0)
        assertEquals(0, rig.processor.cycleTimes.size)

        // Rapid cycle under 1.0s (MIN_CYCLE_S)
        rig.ramp(60.0, seconds = 0.2)
        rig.feed(60.0, seconds = 0.1)
        rig.ramp(0.0, seconds = 0.2)
        rig.feed(0.0, seconds = 0.1)
        assertEquals(0, rig.processor.cycleTimes.size)
    }

    @Test
    fun test_gravity_timeout_boundary_and_recovery() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.calibration(60.0)
        rig.processor.commandMap("start")

        // 20 consecutive samples without valid gravity (magnitude 0.5 g) over 1.0s
        for (i in 0 until 20) {
            val sample = rig.sample().toMutableMap()
            sample["thigh_accel"] = listOf(0.0, 0.0, 0.5)
            val res = rig.processor.process(sample)
            assertEquals("active", res["state"])
        }

        // 21st sample exceeds 1.0s timeout
        val sample21 = rig.sample().toMutableMap()
        sample21["thigh_accel"] = listOf(0.0, 0.0, 0.5)
        val res21 = rig.processor.process(sample21)
        assertEquals("interrupted", res21["state"])
        assertTrue((res21["reason"] as String).contains("Gravity correction unavailable"))
    }

    @Test
    fun test_raw_and_scaled_equivalence_and_independent_board_mapping() {
        val rig = KneeKinematicsEngineTest.KneeRig()
        rig.processor.commandMap("configure", mapOf(
            "ranges_confirmed" to true,
            "mounting_confirmed" to true,
            "thigh_axis" to mapOf("index" to 1, "sign" to 1),
            "shin_axis" to mapOf("index" to 0, "sign" to -1)
        ))
        rig.processor.commandMap("standing")

        fun mapped(thigh: Double, shin: Double): MutableMap<String, Any?> {
            val sample = rig.sample(thigh, shin).toMutableMap()
            @Suppress("UNCHECKED_CAST")
            val shinAccel = (sample["shin_accel"] as List<Double>)
            @Suppress("UNCHECKED_CAST")
            val shinGyro = (sample["shin_gyro"] as List<Double>)
            sample["shin_accel"] = listOf(0.0, shinAccel[0], shinAccel[2])
            sample["shin_gyro"] = listOf(-shinGyro[1], 0.0, 0.0)
            return sample
        }

        for (i in 0 until 62) {
            rig.processor.process(mapped(0.0, 0.0))
        }
        assertEquals("movement_ready", rig.processor.snapshotMap()["state"])

        rig.processor.commandMap("movement")
        var result: Map<String, Any?> = emptyMap()
        for (angle in 1..60) {
            val sample = mapped(angle.toDouble(), angle / 3.0)
            sample["scaled"] = false
            for (board in listOf("thigh", "shin")) {
                @Suppress("UNCHECKED_CAST")
                val accel = sample[board + "_accel"] as List<Double>
                @Suppress("UNCHECKED_CAST")
                val gyro = sample[board + "_gyro"] as List<Double>
                sample[board + "_accel"] = accel.map { (it * 16384).roundToLong() }
                sample[board + "_gyro"] = gyro.map { (it * 131).roundToLong() }
            }
            result = rig.processor.process(sample)
        }
        assertEquals(40.0, (result["angle_deg"] as Number).toDouble(), 1.0)
    }

    @Test
    fun test_processor_interface_and_json_methods() {
        val processor = RehabSessionEngine()
        processor.newParser()
        assertNotNull(processor.parser)

        val snapJson = processor.snapshot()
        assertTrue(snapJson.contains("\"state\":\"setup\""))

        val cmdJson = processor.command("configure", KneeKinematicsEngineTest.config())
        assertTrue(cmdJson.contains("\"state\":\"setup\""))

        val interruptJson = processor.interrupt("Test interrupt")
        assertTrue(interruptJson.contains("\"state\":\"needs_calibration\""))
        assertTrue(interruptJson.contains("Test interrupt"))
    }
}
