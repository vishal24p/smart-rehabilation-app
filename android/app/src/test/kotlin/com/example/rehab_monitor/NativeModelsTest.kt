package com.example.rehab_monitor

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class NativeModelsTest {
    @Test fun utcSerializationKeepsMicrosecondsForExistingValidators() {
        val session = WorkoutSession("nanos", Instant.parse("2026-10-06T12:00:00.123456789Z"))
        assertEquals("2026-10-06T12:00:00.123456Z", session.toJson()["started_at"])
        WorkoutSessionPayload.validate(session.toJson())
    }

    @Test fun savedReferencesPreserveEveryWireField() {
        val reference = mapOf<String, Any?>("exercise_id" to "squat", "measurement_version" to "thigh_tilt_v1",
            "reference_peak_deg" to 70.0, "bend_threshold_deg" to 42.0, "upright_band_deg" to 10.0,
            "placement" to "front_thigh", "recorded_at" to "2026-10-06T06:00:00Z")
        assertEquals(reference, ExerciseReference.fromJson(reference).toJson())
        assertThrows(IllegalArgumentException::class.java) { ExerciseReference.fromJson(reference + ("upright_band_deg" to 45.0)) }
        val gait = mapOf<String, Any?>("measurement_version" to "gait_forefoot_timing_v1",
            "placement" to "right_thigh_shin_bilateral_forefeet", "recorded_at" to "2026-10-06T06:00:00Z",
            "right_strides" to 10, "left_strides" to 10, "metrics" to mapOf("cadence_spm" to 120.0,
                "right_step_time_s" to 0.5, "left_step_time_s" to 0.5, "right_stride_time_s" to 1.0, "left_stride_time_s" to 1.0))
        assertEquals(gait, GaitReference.fromJson(gait).toJson())
        assertThrows(IllegalArgumentException::class.java) { GaitReference.fromJson(gait + ("right_strides" to 9)) }
    }

    @Test fun parsedSummaryListsAreImmutable() {
        val summary = RehabSummary.fromJson(summary())
        assertThrows(UnsupportedOperationException::class.java) { (summary.cycleTimesS as MutableList).add(3.0) }
    }

    @Test fun invalidUtcCalendarDatesAndSessionOrderRejected() {
        val session = WorkoutSession("s", Instant.parse("2026-10-06T12:00:00Z"))
        assertThrows(IllegalArgumentException::class.java) { WorkoutSession.fromJson(session.toJson() + ("started_at" to "2026-02-30T12:00:00Z")) }
        assertThrows(IllegalArgumentException::class.java) { WorkoutSession.fromJson(session.toJson() + ("started_at" to "2026-10-06T23:59:60Z")) }
    }

    @Test fun nullableReadingsAndMetricsStayUnavailable() {
        val value = SensorSample.fromJson(sample() + mapOf("shin_accel" to null, "shin_gyro" to null, "fsr_left" to 750))
        assertNull(value.shinAccel)
        assertEquals(listOf(1.0, 2.0, 3.0), value.thighAccel)
        assertEquals(750, value.fsrLeft)
        val rehab = RehabAnalytics.fromJson(analytics())
        assertNull(rehab.angleDeg)
        assertNull(rehab.cycles)
        assertEquals(analytics(), rehab.toJson().filterKeys { it in analytics().keys })
    }

    @Test fun invalidMotionAndAnalyticsRejected() {
        for (bad in listOf(listOf(1, 2), listOf(1, 2, Double.NaN), listOf(1, 2, 32768), listOf(1, 2, 3.5))) {
            assertThrows(IllegalArgumentException::class.java) { SensorSample.fromJson(sample() + ("thigh_accel" to bad)) }
        }
        assertThrows(IllegalArgumentException::class.java) { SensorSample.fromJson(sample() - "shin_gyro") }
        assertThrows(IllegalArgumentException::class.java) { RehabAnalytics.fromJson(analytics() + ("progress" to Double.POSITIVE_INFINITY)) }
        assertThrows(IllegalArgumentException::class.java) { RehabAnalytics.fromJson(analytics() + mapOf("heel_share_right" to 60, "heel_share_left" to 60)) }
        assertThrows(IllegalArgumentException::class.java) { RehabSummary.fromJson(summary() + ("cycle_times_s" to listOf(2.1))) }
    }

    @Test fun settingsDefaultsAndBoundaries() {
        val settings = AppSettings.fromJson(mapOf("injured_leg" to null, "heel_zero" to null))
        assertEquals(mapOf("squat" to 10, "sit_to_stand" to 10), settings.repTargets)
        assertThrows(IllegalArgumentException::class.java) { AppSettings.fromJson(settings.toJson() + ("rep_targets" to mapOf("squat" to 0, "sit_to_stand" to 10))) }
    }

    @Test fun parsedHeelBaselineCannotBeChangedThroughNestedMaps() {
        val zero = mapOf<String, Any?>("version" to 1, "adc_max" to 1023,
            "left" to mapOf("baseline" to 13.0, "deadband" to 5.0),
            "right" to mapOf("baseline" to 13.0, "deadband" to 5.0))
        val settings = AppSettings.fromJson(mapOf("injured_leg" to "left", "heel_zero" to zero))
        @Suppress("UNCHECKED_CAST")
        val left = settings.heelZero!!["left"] as MutableMap<String, Any?>
        assertThrows(UnsupportedOperationException::class.java) { left["baseline"] = 100.0 }
    }

    @Test fun storedRecordsRoundTripAndDuplicateAttemptsRejected() {
        val result = ThighExerciseResult(2, 10, 3.0, 65.0, 70.0, -5.0, "ended_early")
        val attempt = WorkoutAttempt("a", "squat", Instant.parse("2026-10-06T12:00:00Z"), Instant.parse("2026-10-06T12:00:03Z"), result)
        val session = WorkoutSession("s", attempt.startedAt, exercises = listOf(attempt))
        assertEquals(session, WorkoutSession.fromJson(session.toJson()))
        assertEquals(2, session.totalReps)
        assertThrows(IllegalArgumentException::class.java) { WorkoutSession.fromJson(session.copy(exercises = listOf(attempt, attempt)).toJson()) }
        assertThrows(IllegalArgumentException::class.java) { ThighExerciseResult.fromJson(result.toJson() + ("difference_deg" to 5.0)) }
    }

    @Test fun gaitCompleteMetricsAndClassificationValidation() {
        val metrics = GaitMetrics.empty()
        assertNull(metrics.values["speed_mps"])
        assertEquals(0, metrics.values["right_steps"])
        val summary = mapOf<String, Any?>("metrics" to metrics.toJson(), "comparison" to "insufficient_data", "deviations" to emptyList<Any>(), "interrupted" to true)
        assertEquals("insufficient_data", GaitSummary.fromJson(summary).comparison)
        assertThrows(IllegalArgumentException::class.java) { GaitSummary.fromJson(summary + ("comparison" to "within_reference")) }
        assertThrows(IllegalArgumentException::class.java) { GaitMetrics.fromJson(metrics.toJson() - "duration_s") }
    }
}
