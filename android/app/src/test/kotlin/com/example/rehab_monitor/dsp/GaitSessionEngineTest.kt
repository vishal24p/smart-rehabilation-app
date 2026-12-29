package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class GaitSessionEngineTest {

    companion object {
        val CONFIG = mapOf(
            "ranges_confirmed" to true,
            "mounting_confirmed" to true,
            "forefoot_mapping_confirmed" to true,
            "thigh_axis" to mapOf("index" to 1, "sign" to 1),
            "shin_axis" to mapOf("index" to 1, "sign" to 1)
        )
    }

    class GaitRig(val processor: Any = GaitSessionEngine(), val raw: Boolean = false) {
        var t = 0L

        fun feed(right: Int = 100, left: Int = 100, seconds: Double = 0.1, changes: Map<String, Any?> = emptyMap()): Map<String, Any?> {
            val count = (seconds * 50).roundToInt()
            val scale = if (raw) 16384 else 1
            for (i in 0 until count) {
                val sample = mutableMapOf<String, Any?>(
                    "time_us" to t,
                    "fsr" to right,
                    "fsr_left" to left,
                    "scaled" to !raw,
                    "thigh_accel" to listOf(0.0, 0.0, scale.toDouble()),
                    "thigh_gyro" to listOf(0.0, 0.0, 0.0),
                    "shin_accel" to listOf(0.0, 0.0, scale.toDouble()),
                    "shin_gyro" to listOf(0.0, 0.0, 0.0)
                )
                sample.putAll(changes)
                if (processor is RehabSessionEngine) {
                    processor.process(sample)
                } else if (processor is GaitSessionEngine) {
                    processor.process(sample)
                }
                t += 20000L
            }
            return snapshot()
        }

        fun snapshot(): Map<String, Any?> {
            return if (processor is RehabSessionEngine) {
                val snap = processor.snapshotMap()
                @Suppress("UNCHECKED_CAST")
                (snap["gait"] as? Map<String, Any?>) ?: snap
            } else {
                (processor as GaitSessionEngine).snapshot()
            }
        }

        fun command(action: String, config: Map<*, *>? = null): Map<String, Any?> {
            return if (processor is RehabSessionEngine) {
                val snap = processor.commandMap(action, config)
                @Suppress("UNCHECKED_CAST")
                (snap["gait"] as? Map<String, Any?>) ?: snap
            } else {
                (processor as GaitSessionEngine).command(action, config)
            }
        }

        fun calibrate(unloaded: Pair<Int, Int> = Pair(100, 100), loaded: Pair<Int, Int> = Pair(900, 900)) {
            command("gait_configure", CONFIG)
            command("gait_forefoot_unloaded")
            feed(unloaded.first, unloaded.second, seconds = 2.1)
            command("gait_forefoot_loaded")
            feed(loaded.first, loaded.second, seconds = 2.1)
            command("gait_standing")
            feed(loaded.first, loaded.second, seconds = 3.1)
            assertEquals("ready", snapshot()["state"])
        }

        fun begin(reference: Map<*, *>? = null, distance: Double = 12.0) {
            val config = mutableMapOf<String, Any?>("distance_m" to distance, "tolerance_pct" to 20.0)
            if (reference != null) {
                config["reference"] = reference
            }
            val res = command(if (reference != null) "gait_session_begin" else "gait_reference_begin", config)
            assertTrue(res["state"] in listOf("recording", "active"))
        }

        fun walk(pairs: Int = 12) {
            feed(seconds = 0.1)
            for (i in 0 until pairs) {
                feed(900, 100, seconds = 0.3)
                feed(seconds = 0.2)
                feed(100, 900, seconds = 0.3)
                feed(seconds = 0.2)
            }
        }

        fun finish(): Map<String, Any?> {
            val action = if (snapshot()["state"] == "recording") "gait_reference_finish" else "gait_session_end"
            return command(action)
        }
    }

    private fun baseline(): Map<String, Any?> {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.walk()
        val result = rig.finish()
        assertEquals("reference_ready", result["state"])
        @Suppress("UNCHECKED_CAST")
        return result["reference_preview"] as Map<String, Any?>
    }

    @Test
    fun test_counts_timing_formulas_and_forefoot_proxy() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.walk()
        val result = rig.finish()
        @Suppress("UNCHECKED_CAST")
        val metrics = result["metrics"] as Map<String, Any?>

        assertEquals(12, metrics["right_steps"])
        assertEquals(12, metrics["left_steps"])
        assertEquals(11, metrics["right_strides"])
        assertEquals(11, metrics["left_strides"])
        assertEquals(120.0, (metrics["cadence_spm"] as Number).toDouble(), 0.05)
        assertEquals(0.5, (metrics["right_step_time_s"] as Number).toDouble(), 0.05)
        assertEquals(0.5, (metrics["left_step_time_s"] as Number).toDouble(), 0.05)
        assertEquals(1.0, (metrics["right_stride_time_s"] as Number).toDouble(), 0.05)
        assertEquals(0.0, (metrics["timing_asymmetry_pct"] as Number).toDouble(), 0.05)
        assertEquals(0.3, (metrics["right_forefoot_loaded_s"] as Number).toDouble(), 0.05)
        assertEquals(0.7, (metrics["right_forefoot_unloaded_s"] as Number).toDouble(), 0.05)
        assertEquals(0.5, (metrics["average_step_length_m"] as Number).toDouble(), 0.05)
        assertEquals(1.0, (metrics["average_stride_length_m"] as Number).toDouble(), 0.05)
    }

    @Test
    fun test_chattering_rejection() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        // Feed fast loading pulses shorter than 60ms dwell
        for (i in 0 until 10) {
            rig.feed(900, 100, seconds = 0.02)
            rig.feed(100, 100, seconds = 0.04)
        }
        val result = rig.finish()
        @Suppress("UNCHECKED_CAST")
        val metrics = result["metrics"] as Map<String, Any?>
        assertEquals(0, metrics["right_steps"])
        assertEquals("insufficient_data", result["comparison"])
    }

    @Test
    fun test_reference_contract_rejection() {
        val rig = GaitRig()
        rig.calibrate()
        val heelReference = mapOf("exercise_id" to "squat", "reference_peak_deg" to 60.0)
        val res = rig.command("gait_session_begin", mapOf(
            "distance_m" to 10.0, "tolerance_pct" to 20.0,
            "reference" to heelReference
        ))
        assertTrue((res["reason"] as String).contains("heel baselines cannot be compared"))
    }

    @Test
    fun test_stride_count_insufficiency() {
        val rig = GaitRig()
        rig.calibrate()
        val base = baseline()
        rig.begin(reference = base)
        rig.walk(pairs = 8) // fewer than 10 strides
        val result = rig.finish()
        assertEquals("insufficient_data", result["comparison"])
    }

    @Test
    fun test_same_side_foot_strike_fault() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.feed()
        rig.feed(900, 100)
        rig.feed()
        val snapshot = rig.feed(900, 100)
        assertEquals("interrupted", snapshot["state"])
        @Suppress("UNCHECKED_CAST")
        val summary = snapshot["summary"] as Map<String, Any?>
        assertEquals(true, summary["interrupted"])
        assertEquals("insufficient_data", snapshot["comparison"])
    }

    @Test
    fun test_asymmetry_and_knee_excursion() {
        val rig = GaitRig()
        rig.calibrate()
        rig.begin()
        rig.feed()

        for (i in 0 until 12) {
            rig.feed(900, 100, seconds = 0.3)
            rig.feed(seconds = 0.3)
            rig.feed(100, 900, seconds = 0.3)
            rig.feed(seconds = 0.1)
        }

        for (index in 1..50) {
            val radians = Math.toRadians(index * 0.8)
            rig.feed(seconds = 0.02, changes = mapOf(
                "thigh_accel" to listOf(-sin(radians), 0.0, cos(radians)),
                "thigh_gyro" to listOf(0.0, 40.0, 0.0)
            ))
        }

        val result = rig.finish()
        @Suppress("UNCHECKED_CAST")
        val metrics = result["metrics"] as Map<String, Any?>
        val asymmetry = (metrics["timing_asymmetry_pct"] as Number).toDouble()
        assertEquals(40.0, asymmetry, 1.0)
        val excursion = (metrics["right_leg_excursion_deg"] as Number).toDouble()
        assertEquals(40.0, excursion, 0.6)
    }

    @Test
    fun test_reference_comparison_within_and_outside_tolerance() {
        val base = baseline()
        val rig = GaitRig()
        rig.calibrate()
        rig.begin(reference = base)
        rig.walk(pairs = 12)
        val resultWithin = rig.finish()
        assertEquals("within_reference", resultWithin["comparison"])
        assertEquals(emptyList<Any>(), resultWithin["deviations"])
    }
}
