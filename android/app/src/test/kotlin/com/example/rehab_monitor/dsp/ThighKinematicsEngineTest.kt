package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ThighKinematicsEngineTest {

    companion object {
        fun reference(peak: Double = 60.0): Map<String, Any?> {
            return mapOf(
                "exercise_id" to "squat",
                "measurement_version" to "thigh_tilt_v1",
                "reference_peak_deg" to peak,
                "bend_threshold_deg" to peak * 0.6,
                "upright_band_deg" to min(10.0, max(5.0, peak * 0.15)),
                "placement" to "front_thigh",
                "recorded_at" to "2026-10-06T00:00:00Z"
            )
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

        fun begin(recording: Boolean = true): Map<String, Any?> {
            val action = if (recording) "thigh_reference_begin" else "thigh_session_begin"
            processor.command(action, mapOf("exercise_id" to "squat", "reference" to reference()))
            return feed(seconds = 3.1)
        }

        fun cycle(peak: Double = 60.0): Map<String, Any?> {
            ramp(peak)
            feed(peak)
            ramp(0.0)
            return feed(seconds = 0.5)
        }
    }

    @Test
    fun test_old_saved_band_accepts_ten_degree_return_for_both_exercises() {
        for (exercise in listOf("squat", "sit_to_stand")) {
            val rig = ThighRig()
            val saved = reference(30.0).toMutableMap()
            saved["exercise_id"] = exercise
            rig.processor.command("thigh_session_begin", mapOf("exercise_id" to exercise, "reference" to saved))
            rig.feed(seconds = 3.1)
            assertEquals(10.0, (rig.processor.snapshot()["upright_band_deg"] as Number).toDouble(), 0.001)

            rig.ramp(30.0)
            rig.processor.tilt = 10.01
            rig.processor.cycle(rig.t)
            assertEquals(0, rig.processor.repetitions)

            rig.processor.tilt = 10.0
            rig.processor.cycle(rig.t)
            assertEquals(1, rig.processor.repetitions)
        }
    }

    @Test
    fun test_zero_allows_normal_sway_and_logged_acceleration_in_both_flows() {
        for (recording in listOf(false, true)) {
            for (magnitude in listOf(1.0, 1.27)) {
                val rig = ThighRig()
                rig.processor.command(
                    if (recording) "thigh_reference_begin" else "thigh_session_begin",
                    mapOf("exercise_id" to "squat", "reference" to reference())
                )
                var result = rig.processor.snapshot()
                for (index in 0..60) {
                    val sample = rig.sample().toMutableMap()
                    val sway = Math.toRadians(3.0 * sin(index * PI / 20.0))
                    sample["thigh_accel"] = listOf(magnitude * sin(sway), 0.0, magnitude * cos(sway))
                    sample["thigh_gyro"] = listOf(4.0 * cos(index * PI / 20.0), 0.0, 0.0)
                    result = rig.processor.process(sample)
                    if (index < 60) {
                        assertEquals("zeroing", result["state"])
                    }
                }
                assertEquals(if (recording) "recording" else "active", result["state"])
                assertEquals(1.0, (result["zero_progress"] as Number).toDouble(), 0.001)
                assertEquals(0.0, (result["tilt_deg"] as Number).toDouble(), 0.05)
            }
        }
    }

    @Test
    fun test_zero_rejects_unusable_acceleration_after_broadening() {
        for (magnitude in listOf(0.0, 0.69, 1.41)) {
            val rig = ThighRig()
            rig.processor.command("thigh_reference_begin", mapOf("exercise_id" to "squat"))
            val sample = rig.sample().toMutableMap()
            sample["thigh_accel"] = listOf(0.0, 0.0, magnitude)
            val result = rig.processor.process(sample)
            assertEquals("zeroing", result["state"])
            assertEquals(0.0, (result["zero_progress"] as Number).toDouble(), 0.001)
            assertEquals(0, rig.processor.capture.size)
        }
    }

    @Test
    fun test_display_tenths_rounding() {
        val angles = listOf(57.15, 57.25, 57.45, 57.51, 57.54)
        val expected = listOf(571L, 573L, 575L, 575L, 575L)
        val actual = angles.map { DspMath.displayTenths(it) }
        assertEquals(expected, actual)
    }

    @Test
    fun test_observed_depth_survives_gap() {
        val rig = ThighRig()
        rig.begin(recording = false)
        rig.ramp(85.17)
        rig.feed(85.17, seconds = 0.5)

        // Simulate 5 missing samples (gap = 2.3s)
        rig.t += 2300000L
        val resGap = rig.feed(85.17, seconds = 0.1)
        assertEquals("active", resGap["state"])
        assertEquals("depth_reached", resGap["rep_phase"])

        rig.ramp(0.0)
        rig.feed(0.0, seconds = 0.5)
        assertEquals(1, rig.processor.repetitions)
        assertEquals(85.17, rig.processor.latestPeak!!, 0.05)
    }

    @Test
    fun test_accel_rail_gyro_fallback() {
        val rig = ThighRig()
        rig.begin(recording = false)
        rig.ramp(30.0)
        // Inject clipped acceleration (-2.0 g)
        val sample = rig.sample(30.0).toMutableMap()
        sample["thigh_accel"] = listOf(-2.0, 0.0, 0.0)
        val result = rig.processor.process(sample)
        assertEquals("active", result["state"])
        assertTrue((result["reason"] as String).contains("using gyro"))
    }

    @Test
    fun test_loss_interrupt_and_freeze() {
        val rig = ThighRig()
        rig.begin(recording = false)
        rig.cycle(60.0)
        assertEquals(1, rig.processor.repetitions)

        // Gap >= 10.0s triggers timeout
        rig.t += 10500000L - 50000L
        val result = rig.processor.process(rig.sample())
        assertEquals("interrupted", result["state"])
        assertTrue((result["reason"] as String).contains("10.5 seconds"))
        assertNotNull(result["result"])
        val res = result["result"] as Map<*, *>
        assertEquals(1, res["repetitions"])
        assertEquals("interrupted", res["outcome"])
    }

    @Test
    fun test_target_reached_freeze() {
        val rig = ThighRig()
        rig.processor.command("thigh_session_begin", mapOf(
            "exercise_id" to "squat",
            "reference" to reference(),
            "rep_target" to 2
        ))
        rig.feed(seconds = 3.1)
        rig.cycle(60.0)
        assertEquals(1, rig.processor.repetitions)
        assertEquals("active", rig.processor.state)

        rig.cycle(60.0)
        assertEquals(2, rig.processor.repetitions)
        assertEquals("ended", rig.processor.state)
        val res = rig.processor.result!!
        assertEquals("target_reached", res["outcome"])
        assertEquals(2, res["repetitions"])
    }

    @Test
    fun test_pre_command_gap_immunity() {
        val rig = ThighRig()
        rig.feed(seconds = 10.0) // initial data before command
        val snap = rig.processor.command("thigh_reference_begin", mapOf("exercise_id" to "squat"))
        assertEquals("zeroing", snap["state"])
        val res = rig.feed(seconds = 3.1)
        assertEquals("recording", res["state"])
    }
}
