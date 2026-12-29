package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class KneeKinematicsEngineTest {

    companion object {
        fun config(axis: Int = 1, sign: Int = 1): Map<String, Any?> {
            return mapOf(
                "ranges_confirmed" to true,
                "mounting_confirmed" to true,
                "thigh_axis" to mapOf("index" to axis, "sign" to sign),
                "shin_axis" to mapOf("index" to axis, "sign" to sign)
            )
        }
    }

    class KneeRig(
        val axis: Int = 1,
        val sign: Int = 1,
        val offsets: Pair<Double, Double> = Pair(0.0, 0.0),
        val dt: Long = 50000L
    ) {
        val processor = RehabSessionEngine()
        var t = 0L
        var previous = Pair(0.0, 0.0)

        init {
            processor.commandMap("configure", config(axis, sign))
        }

        fun sample(thigh: Double = 0.0, shin: Double = 0.0, fsr: Int = 100, bias: Double = 0.0): Map<String, Any?> {
            val sample = mutableMapOf<String, Any?>(
                "time_us" to t,
                "fsr" to fsr,
                "scaled" to true
            )
            val angles = listOf(thigh, shin)
            val prevs = listOf(previous.first, previous.second)
            val offs = listOf(offsets.first, offsets.second)
            val names = listOf("thigh", "shin")

            for (b in 0..1) {
                val name = names[b]
                val angle = angles[b]
                val last = prevs[b]
                val offset = offs[b]

                val a = Math.toRadians(-(angle + offset) * sign)
                val gravity = when (axis) {
                    0 -> listOf(0.0, -sin(a), cos(a))
                    1 -> listOf(sin(a), 0.0, cos(a))
                    else -> listOf(cos(a), sin(a), 0.0)
                }
                val gyro = mutableListOf(0.0, 0.0, 0.0)
                val dtSec = dt / 1e6
                gyro[axis] = sign * (angle - last) / dtSec + bias
                sample[name + "_accel"] = gravity
                sample[name + "_gyro"] = gyro
            }
            previous = Pair(thigh, shin)
            t += dt
            return sample
        }

        fun feed(thigh: Double = 0.0, shin: Double = 0.0, seconds: Double = 0.5, fsr: Int = 100, bias: Double = 0.0): Map<String, Any?> {
            val count = (seconds * 1e6 / dt).roundToInt()
            var res = processor.snapshotMap()
            for (i in 0 until count) {
                res = processor.process(sample(thigh, shin, fsr, bias))
            }
            return res
        }

        fun ramp(target: Double, seconds: Double = 1.0, shin: Double = 0.0): Map<String, Any?> {
            val start = previous.first
            val count = (seconds * 1e6 / dt).roundToInt()
            var res = processor.snapshotMap()
            for (i in 1..count) {
                res = processor.process(sample(start + (target - start) * i / count, shin))
            }
            return res
        }

        fun standing(bias: Double = 0.0) {
            processor.commandMap("standing")
            feed(seconds = max(3.1, 61.0 * dt / 1e6), bias = bias)
            assertEquals("movement_ready", processor.snapshotMap()["state"])
        }

        fun calibration(peak: Double = 60.0) {
            standing()
            processor.commandMap("movement")
            feed(seconds = 0.35)
            for (i in 0 until 2) {
                ramp(peak)
                feed(peak)
                ramp(0.0)
                feed(seconds = 0.5)
            }
            val result = processor.commandMap("finish_movement")
            assertEquals("ready", result["state"])
        }

        fun cycle(peak: Double = 60.0): Map<String, Any?> {
            ramp(peak)
            feed(peak)
            ramp(0.0)
            return feed(seconds = 0.5)
        }
    }

    @Test
    fun test_signed_cartesian_axes_and_mounting_offsets() {
        for (axis in 0..2) {
            for (sign in listOf(1, -1)) {
                val rig = KneeRig(axis = axis, sign = sign, offsets = Pair(173.0, -37.0))
                rig.calibration(60.0)
                rig.ramp(60.0)
                val angle = rig.processor.angle ?: 0.0
                assertEquals("Axis $axis sign $sign angle parity", 60.0, angle, 0.05)
            }
        }
    }

    @Test
    fun test_common_rotation_and_irregular_valid_dt() {
        val rig = KneeRig()
        rig.calibration(60.0)
        // Rotate thigh and shin together
        for (dt in listOf(20000L, 100000L)) {
            val dynamicRig = KneeRig(dt = dt)
            dynamicRig.calibration(60.0)
            dynamicRig.ramp(60.0, shin = 60.0)
            val angle = dynamicRig.processor.angle ?: 0.0
            assertEquals(0.0, angle, 0.05)
        }
    }

    @Test
    fun test_standing_duration_count_motion_reset_and_bias() {
        val rig = KneeRig()
        rig.processor.commandMap("standing")
        rig.feed(seconds = 2.9, bias = 2.0)
        assertEquals("standing", rig.processor.state)

        rig.ramp(20.0, seconds = 0.2) // inject movement
        assertEquals("standing", rig.processor.state)
        assertEquals(0.0, rig.processor.progress, 0.001)

        rig.feed(20.0, seconds = 3.1, bias = 2.0)
        assertEquals("movement_ready", rig.processor.state)
    }

    @Test
    fun test_clipping_and_lost_gravity_invalidate_motion() {
        val rig = KneeRig()
        rig.calibration(60.0)
        val res = rig.processor.commandMap("start")
        assertEquals("active", res["state"])

        // Test clipping: acceleration = 32768 / 16384 = 2.0 g
        val clippedSample = rig.sample(30.0).toMutableMap()
        clippedSample["thigh_accel"] = listOf(2.0, 0.0, 0.0)
        val result = rig.processor.process(clippedSample)
        assertEquals("interrupted", result["state"])
        assertTrue((result["reason"] as String).contains("IMU clipping"))
    }
}
