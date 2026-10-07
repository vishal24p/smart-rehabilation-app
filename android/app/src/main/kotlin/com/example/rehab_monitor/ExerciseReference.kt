package com.example.rehab_monitor

import kotlin.math.abs

val exerciseNames = mapOf("squat" to "Squat", "sit_to_stand" to "Sit-to-stand")

data class ExerciseReference(val exerciseId: String, val peakDeg: Double, val bendThresholdDeg: Double,
    val uprightBandDeg: Double, val recordedAt: String) {
    fun toJson(): Map<String, Any?> = mapOf("exercise_id" to exerciseId, "measurement_version" to "thigh_tilt_v1",
        "reference_peak_deg" to peakDeg, "bend_threshold_deg" to bendThresholdDeg, "upright_band_deg" to uprightBandDeg,
        "placement" to "front_thigh", "recorded_at" to recordedAt)
    companion object {
        fun fromJson(value: Map<String, Any?>): ExerciseReference {
            val validated = ExerciseReferencePayload.validate(value)
            return ExerciseReference(validated["exercise_id"] as String, validated["reference_peak_deg"] as Double,
                validated["bend_threshold_deg"] as Double, validated["upright_band_deg"] as Double, validated["recorded_at"] as String)
        }
    }
}

data class ThighExerciseResult(val repetitions: Int, val repTarget: Int?, val activeS: Double,
    val latestPeakDeg: Double? = null, val referencePeakDeg: Double? = null,
    val differenceDeg: Double? = null, val outcome: String) {
    fun toJson(): Map<String, Any?> = mapOf("repetitions" to repetitions, "rep_target" to repTarget, "active_s" to activeS,
        "latest_peak_deg" to latestPeakDeg, "reference_peak_deg" to referencePeakDeg, "difference_deg" to differenceDeg, "outcome" to outcome)
    companion object {
        fun fromJson(value: Map<String, Any?>): ThighExerciseResult {
            require(value.keys.containsAll(setOf("repetitions", "rep_target", "active_s", "latest_peak_deg", "reference_peak_deg", "difference_deg", "outcome"))) { "Missing thigh result fields." }
            val count = integer(value["repetitions"], "repetitions").toInt()
            val target = value["rep_target"]?.let { integer(it, "rep_target", 1L..1000L).toInt() }
            val outcome = value["outcome"]
            require(outcome in setOf("target_reached", "ended_early", "interrupted") && (target == null || count <= target) &&
                (outcome != "target_reached" || target != null && count == target)) { "Invalid thigh result." }
            val latest = metric(value["latest_peak_deg"], "latest_peak_deg", max = 180.0)
            val reference = metric(value["reference_peak_deg"], "reference_peak_deg", max = 180.0)
            val difference = metric(value["difference_deg"], "difference_deg", signed = true, max = 180.0)
            require(if (latest == null || reference == null) difference == null
                else difference != null && abs(difference - (latest - reference)) <= 0.000001) { "Invalid reference difference." }
            return ThighExerciseResult(count, target, metric(value["active_s"], "active_s") ?: throw IllegalArgumentException("Missing active_s."),
                latest, reference, difference, outcome as String)
        }
    }
}
