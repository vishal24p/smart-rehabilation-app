package com.example.rehab_monitor.dsp

import org.junit.Assert.*
import org.junit.Test

class SensorParserTest {

    companion object {
        const val HEADER = "time_us,thigh_ax,thigh_ay,thigh_az,thigh_gx,thigh_gy,thigh_gz,shin_ax,shin_ay,shin_az,shin_gx,shin_gy,shin_gz,fsr"

        fun frame(timestamp: Long = 100, fsr: Int = 500, acceleration: Int = 16384): String {
            return listOf(
                timestamp, acceleration, 0, -16384, 131, 0, -131,
                0, 16384, 0, 0, 131, 0, fsr
            ).joinToString(",")
        }
    }

    private fun parser(scaled: Boolean = false): SensorParser {
        val p = SensorParser(scaled)
        assertNull(p.processLine(HEADER + "\r\n"))
        return p
    }

    @Test
    fun test_named_one_and_two_imu_headers_map_heels_without_faking_shin() {
        val headers = listOf(
            HEADER.split(",").subList(0, 7),
            HEADER.split(",").subList(0, 13)
        )
        for (motionHeader in headers) {
            val parser = SensorParser(true)
            parser.processLine((motionHeader + listOf("fsr_left", "fsr_right")).joinToString(","))
            val motion = frame().split(",").subList(0, motionHeader.size)
            val jsonStr = parser.processLine((motion + listOf("200", "800")).joinToString(","))
            assertNotNull(jsonStr)
            @Suppress("UNCHECKED_CAST")
            val sample = DspMath.parseJson(jsonStr!!) as Map<String, Any?>

            assertEquals(800L, (sample["fsr_left"] as Number).toLong())
            assertEquals(200L, (sample["fsr"] as Number).toLong())
            assertEquals(listOf(1.0, 0.0, -1.0), sample["thigh_gyro"])

            if (motionHeader.size == 7) {
                assertNull(sample["shin_accel"])
                assertNull(sample["shin_gyro"])
                val analytics = sample["analytics"] as Map<*, *>
                assertTrue((analytics["reason"] as String).contains("Missing shin"))
            } else {
                assertEquals(listOf(0.0, 1.0, 0.0), sample["shin_gyro"])
            }
            assertNull(parser.processLine((motion + listOf("4096", "800")).joinToString(",")))
            assertNull(parser.processLine((motion + listOf("200", "-1")).joinToString(",")))
        }
    }

    @Test
    fun test_thigh_only_failure_placeholder_keeps_heels_and_full_stream_restores() {
        val parser = SensorParser()
        parser.processLine((HEADER.split(",").subList(0, 7) + listOf("fsr_left", "fsr_right")).joinToString(","))
        val sample1Str = parser.processLine("100,0,0,0,0,0,0,200,800")
        assertNotNull(sample1Str)
        @Suppress("UNCHECKED_CAST")
        val sample1 = DspMath.parseJson(sample1Str!!) as Map<String, Any?>
        assertNull(sample1["thigh_accel"])
        assertNull(sample1["thigh_gyro"])
        assertEquals(800L, (sample1["fsr_left"] as Number).toLong())
        assertEquals(200L, (sample1["fsr"] as Number).toLong())
        assertEquals(false, parser.processor?.motionAvailable)

        parser.processLine(HEADER)
        val sample2Str = parser.processLine(frame(200))
        assertNotNull(sample2Str)
        @Suppress("UNCHECKED_CAST")
        val sample2 = DspMath.parseJson(sample2Str!!) as Map<String, Any?>
        assertEquals(true, parser.processor?.motionAvailable)
        assertEquals(listOf(0L, 16384L, 0L), sample2["shin_accel"])
    }

    @Test
    fun test_named_dual_failed_thigh_cannot_complete_pending_return() {
        val thighEngine = ThighKinematicsEngine()
        thighEngine.command("thigh_session_begin", mapOf(
            "exercise_id" to "squat",
            "reference" to mapOf(
                "exercise_id" to "squat", "measurement_version" to "thigh_tilt_v1",
                "reference_peak_deg" to 60.0, "bend_threshold_deg" to 36.0,
                "upright_band_deg" to 9.0, "placement" to "front_thigh",
                "recorded_at" to "2026-10-06T00:00:00Z"
            )
        ))
        var t = 0L
        for (i in 0..60) {
            thighEngine.process(mapOf(
                "time_us" to t, "scaled" to true, "fsr" to 100, "fsr_left" to 100,
                "thigh_accel" to listOf(0.0, 0.0, 1.0), "thigh_gyro" to listOf(0.0, 0.0, 0.0)
            ))
            t += 50000L
        }
        for (angle in 1..45) {
            val rad = Math.toRadians(angle.toDouble())
            thighEngine.process(mapOf(
                "time_us" to t, "scaled" to true, "fsr" to 100, "fsr_left" to 100,
                "thigh_accel" to listOf(kotlin.math.sin(rad), 0.0, kotlin.math.cos(rad)),
                "thigh_gyro" to listOf(0.0, -20.0, 0.0)
            ))
            t += 50000L
        }
        for (angle in 44 downTo 15) {
            val rad = Math.toRadians(angle.toDouble())
            thighEngine.process(mapOf(
                "time_us" to t, "scaled" to true, "fsr" to 100, "fsr_left" to 100,
                "thigh_accel" to listOf(kotlin.math.sin(rad), 0.0, kotlin.math.cos(rad)),
                "thigh_gyro" to listOf(0.0, 20.0, 0.0)
            ))
            t += 50000L
        }
        assertEquals(0, thighEngine.repetitions)
        assertNotNull(thighEngine.departure)

        val parser = SensorParser()
        parser.processor?.thigh = thighEngine
        thighEngine.lastT = t
        parser.processLine((HEADER.split(",").subList(0, 13) + listOf("fsr_left", "fsr_right")).joinToString(","))

        var lastSample: Map<String, Any?>? = null
        for (i in 0 until 8) {
            val values = listOf(t, 0, 0, 0, 0, 0, 0, 0, 0, 16384, 0, 0, 0, 200, 800)
            val line = values.joinToString(",")
            val res = parser.processLine(line)
            assertNotNull(res)
            @Suppress("UNCHECKED_CAST")
            lastSample = DspMath.parseJson(res!!) as Map<String, Any?>
            t += 50000L
        }

        @Suppress("UNCHECKED_CAST")
        val analytics = lastSample!!["analytics"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val thighSnap = analytics["thigh"] as Map<String, Any?>
        assertEquals("active", thighSnap["state"])
        assertEquals(0L, (thighSnap["repetitions"] as Number).toLong())
        assertNull(thighSnap["result"])
        assertTrue((thighSnap["reason"] as String).contains("10 seconds"))
        assertNull(thighEngine.departure)
        assertNull(lastSample["thigh_accel"])
        assertNull(lastSample["thigh_gyro"])
        assertEquals(listOf(0L, 0L, 16384L), lastSample["shin_accel"])
        assertEquals(800L, (lastSample["fsr_left"] as Number).toLong())
        assertEquals(200L, (lastSample["fsr"] as Number).toLong())
    }

    @Test
    fun test_named_dual_failed_shin_keeps_thigh_heels_and_recovers() {
        val parser = SensorParser()
        parser.processLine((HEADER.split(",").subList(0, 13) + listOf("fsr_left", "fsr_right")).joinToString(","))
        val sample1Str = parser.processLine("100,0,0,16384,0,0,0,0,0,0,0,0,0,200,800")
        assertNotNull(sample1Str)
        @Suppress("UNCHECKED_CAST")
        val sample1 = DspMath.parseJson(sample1Str!!) as Map<String, Any?>
        assertNull(sample1["shin_accel"])
        assertNull(sample1["shin_gyro"])
        assertEquals(listOf(0L, 0L, 16384L), sample1["thigh_accel"])
        assertEquals(800L, (sample1["fsr_left"] as Number).toLong())
        assertEquals(200L, (sample1["fsr"] as Number).toLong())
        assertEquals(false, parser.processor?.motionAvailable)
        val analytics = sample1["analytics"] as Map<*, *>
        assertTrue((analytics["reason"] as String).contains("Missing shin"))

        parser.processLine("200,0,0,16384,0,0,0,0,0,16384,0,0,0,200,800")
        assertEquals(true, parser.processor?.motionAvailable)

        for (header in listOf(HEADER, HEADER + ",fsr_left")) {
            val p = SensorParser()
            p.processLine(header)
            val values = listOf(100L) + List(12) { 0L } + listOf(200L) + (if (header != HEADER) listOf(800L) else emptyList())
            val legacyStr = p.processLine(values.joinToString(","))
            assertNotNull(legacyStr)
            @Suppress("UNCHECKED_CAST")
            val legacy = DspMath.parseJson(legacyStr!!) as Map<String, Any?>
            assertEquals(listOf(0L, 0L, 0L), legacy["thigh_accel"])
            assertEquals(listOf(0L, 0L, 0L), legacy["shin_accel"])
        }
    }

    @Test
    fun test_dual_header_preserves_motion_and_validates_each_adc() {
        val parser = SensorParser(true)
        parser.processLine(HEADER + ",fsr_left")
        val sampleStr = parser.processLine(frame(fsr = 750) + ",250")
        assertNotNull(sampleStr)
        @Suppress("UNCHECKED_CAST")
        val sample = DspMath.parseJson(sampleStr!!) as Map<String, Any?>
        assertEquals(250L, (sample["fsr"] as Number).toLong())
        assertEquals(750L, (sample["fsr_left"] as Number).toLong())
        assertEquals(listOf(0.0, 1.0, 0.0), sample["shin_gyro"])

        for ((right, left) in listOf(Pair(-1, 100), Pair(4096, 100), Pair(100, -1), Pair(100, 4096))) {
            assertNull(parser.processLine(frame(200, fsr = right) + ",$left"))
        }
        assertNull(parser.processLine(frame(200)))
        parser.processLine(HEADER)
        val nextSample = DspMath.parseJson(parser.processLine(frame(200))!!) as Map<*, *>
        assertFalse(nextSample.containsKey("fsr_left"))
    }

    @Test
    fun test_requires_supported_header() {
        val parser = SensorParser()
        assertNull(parser.processLine(frame()))
        for (header in listOf(
            "time_us,fsr",
            HEADER.replace("thigh_ax", "thigh_bad"),
            HEADER.replace("thigh_ax,thigh_ay", "thigh_ay,thigh_ax"),
            HEADER.replace("time_us", "time_ms")
        )) {
            try {
                parser.processLine(header)
                fail("Expected IllegalArgumentException for header: $header")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertNull(parser.processLine(HEADER))
        assertNotNull(parser.processLine(frame()))
    }

    @Test
    fun test_raw_units_until_confirmed() {
        val jsonStr = parser().processLine(frame())
        assertNotNull(jsonStr)
        @Suppress("UNCHECKED_CAST")
        val sample = DspMath.parseJson(jsonStr!!) as Map<String, Any?>
        assertEquals("sample", sample["type"])
        assertEquals(false, sample["scaled"])
        assertEquals(listOf(16384L, 0L, -16384L), sample["thigh_accel"])
        assertEquals(listOf(131L, 0L, -131L), sample["thigh_gyro"])
        assertEquals(500L, (sample["fsr"] as Number).toLong())
    }

    @Test
    fun test_unsupported_header_invalidates_previous_header() {
        for (header in listOf(HEADER.split(",", limit = 2)[1], HEADER.replace("time_us", "timestamp_us"))) {
            val p = parser()
            assertNotNull(p.processLine(frame()))
            try {
                p.processLine(header)
                fail("Expected exception for header $header")
            } catch (_: IllegalArgumentException) {
            }
            assertNull(p.processLine(frame(101)))
        }
    }

    @Test
    fun test_default_range_conversion() {
        val jsonStr = parser(true).processLine(frame())
        assertNotNull(jsonStr)
        @Suppress("UNCHECKED_CAST")
        val sample = DspMath.parseJson(jsonStr!!) as Map<String, Any?>
        assertEquals(true, sample["scaled"])
        assertEquals(listOf(1.0, 0.0, -1.0), sample["thigh_accel"])
        assertEquals(listOf(1.0, 0.0, -1.0), sample["thigh_gyro"])
        assertEquals(listOf(0.0, 1.0, 0.0), sample["shin_accel"])
        assertEquals(listOf(0.0, 1.0, 0.0), sample["shin_gyro"])
    }

    @Test
    fun test_rejects_wrong_field_count_and_out_of_range() {
        val p = parser()
        val invalid = listOf(
            frame(fsr = 4096), frame(fsr = -1), frame(acceleration = 32768),
            frame(acceleration = -32769), frame(timestamp = -1),
            frame(timestamp = 0x100000000L), frame() + ",1", "1,2",
            frame().replace("16384", "1.5"), "", "not,a,sample",
            frame().replace("16384", "thigh_ax"),
            frame().replace("16384", "16_384"),
            " ".repeat(513) + frame()
        )
        for (line in invalid) {
            assertNull("Line should be rejected: $line", p.processLine(line))
        }
        assertNotNull(p.processLine(frame(fsr = 4095, acceleration = -32768)))
    }

    @Test
    fun test_timestamp_rollback_resets_stream() {
        val p = parser()
        val s1 = DspMath.parseJson(p.processLine(frame(200))!!) as Map<*, *>
        assertEquals(false, s1["restart"])
        val s2 = DspMath.parseJson(p.processLine(frame(100))!!) as Map<*, *>
        assertEquals(true, s2["restart"])
        val s3 = DspMath.parseJson(p.processLine(frame(101))!!) as Map<*, *>
        assertEquals(false, s3["restart"])
    }

    @Test
    fun test_duplicate_timestamp_ignored() {
        val p = parser()
        assertNotNull(p.processLine(frame()))
        assertNull(p.processLine(frame()))
        p.processLine(HEADER)
        assertNotNull(p.processLine(frame()))
    }

    @Test
    fun test_physical_heel_mapping_reaches_processor_and_calibrated_shares() {
        val fullMotion = HEADER.split(",").subList(0, 13)
        for (header in listOf(
            HEADER.split(",").subList(0, 7) + listOf("fsr_left", "fsr_right"),
            fullMotion + listOf("fsr_left", "fsr_right"),
            HEADER.split(",") + listOf("fsr_left")
        )) {
            val processor = RehabSessionEngine()
            val p = SensorParser(processor = processor)
            p.processLine(header.joinToString(","))
            var timestamp = 100L

            fun feed(wireLeft: Int, wireRight: Int): Map<String, Any?> {
                val motionCount = if (header.size == 9) 7 else 13
                val motion = frame(timestamp).split(",").subList(0, motionCount)
                val heels = if (header.takeLast(2) == listOf("fsr", "fsr_left")) {
                    listOf(wireRight, wireLeft)
                } else {
                    listOf(wireLeft, wireRight)
                }
                timestamp += 50000L
                val line = (motion + heels.map { it.toString() }).joinToString(",")
                @Suppress("UNCHECKED_CAST")
                return DspMath.parseJson(p.processLine(line)!!) as Map<String, Any?>
            }

            processor.commandMap("heel_unloaded")
            for (i in 0 until 42) feed(100, 100)
            processor.commandMap("heel_loaded")
            for (i in 0 until 42) feed(900, 900)

            val sample = feed(800, 200)
            assertEquals(200L, (sample["fsr_left"] as Number).toLong())
            assertEquals(800L, (sample["fsr"] as Number).toLong())
            @Suppress("UNCHECKED_CAST")
            val analytics = sample["analytics"] as Map<String, Any?>
            assertEquals(12.5, (analytics["heel_share_left"] as Number).toDouble(), 0.001)
            assertEquals(87.5, (analytics["heel_share_right"] as Number).toDouble(), 0.001)
        }
    }

    @Test
    fun test_every_sample_has_analytics_without_changing_raw_fields() {
        val processor = RehabSessionEngine()
        val p = SensorParser(processor = processor)
        p.processLine(HEADER)
        for (t in 100L..1000L step 100L) {
            val sampleStr = p.processLine(frame(t))
            assertNotNull(sampleStr)
            @Suppress("UNCHECKED_CAST")
            val sample = DspMath.parseJson(sampleStr!!) as Map<String, Any?>
            assertEquals(listOf(16384L, 0L, -16384L), sample["thigh_accel"])
            assertEquals(500L, (sample["fsr"] as Number).toLong())
            assertNotNull(sample["analytics"])
        }
    }

    @Test
    fun test_headers_replacement_gap_and_rollback_interrupt_processor() {
        for (event in listOf("header", "invalid", "replacement", "gap", "rollback")) {
            val processor = RehabSessionEngine()
            val p = SensorParser(processor = processor)
            p.processLine(HEADER)
            p.processLine(frame(1000))
            processor.commandMap("heel_unloaded")
            assertEquals("heel_unloaded", processor.snapshotMap()["state"])
            when (event) {
                "header" -> p.processLine(HEADER)
                "invalid" -> try { p.processLine("time_us,fsr") } catch (_: IllegalArgumentException) {}
                "replacement" -> SensorParser(processor = processor)
                "gap" -> p.processLine(frame(300000))
                "rollback" -> p.processLine(frame(100))
            }
            assertEquals("needs_calibration", processor.snapshotMap()["state"])
            assertNotNull(processor.snapshotMap()["reason"])
        }
    }

    @Test
    fun test_malformed_duplicate_frames_do_not_advance_capture() {
        val processor = RehabSessionEngine()
        val p = SensorParser(processor = processor)
        p.processLine(HEADER)
        processor.commandMap("heel_unloaded")
        p.processLine(frame())
        assertEquals(1, processor.captureHeelList.size)
        assertNull(p.processLine(frame()))
        assertNull(p.processLine("invalid"))
        assertEquals(1, processor.captureHeelList.size)
    }
}
