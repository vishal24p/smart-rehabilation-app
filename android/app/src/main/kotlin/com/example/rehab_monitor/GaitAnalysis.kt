package com.example.rehab_monitor

import java.util.Collections

val gaitTimingKeys = listOf("cadence_spm", "right_step_time_s", "left_step_time_s", "right_stride_time_s", "left_stride_time_s")
val gaitMetricLabels = linkedMapOf(
    "duration_s" to "Trial duration (s)", "distance_m" to "Entered distance (m)",
    "right_steps" to "Right steps", "left_steps" to "Left steps",
    "right_strides" to "Right complete strides", "left_strides" to "Left complete strides",
    "cadence_spm" to "Cadence (steps/min)", "right_step_time_s" to "Right step time (s)",
    "left_step_time_s" to "Left step time (s)", "right_stride_time_s" to "Right stride time (s)",
    "left_stride_time_s" to "Left stride time (s)", "timing_asymmetry_pct" to "Step timing asymmetry (%)",
    "right_forefoot_loaded_s" to "Right forefoot loaded, mean (s)", "left_forefoot_loaded_s" to "Left forefoot loaded, mean (s)",
    "right_forefoot_unloaded_s" to "Right forefoot unloaded, mean (s)", "left_forefoot_unloaded_s" to "Left forefoot unloaded, mean (s)",
    "right_leg_excursion_deg" to "Right-leg angular excursion (°)", "speed_mps" to "Trial average speed (m/s)",
    "average_step_length_m" to "Approx. average step length (m)", "average_stride_length_m" to "Approx. average stride length (m)",
)

data class GaitReference(val recordedAt: String, val rightStrides: Int, val leftStrides: Int, val metrics: Map<String, Double>) {
    fun toJson(): Map<String, Any?> = mapOf("measurement_version" to "gait_forefoot_timing_v1",
        "placement" to "right_thigh_shin_bilateral_forefeet", "recorded_at" to recordedAt,
        "right_strides" to rightStrides, "left_strides" to leftStrides, "metrics" to metrics)
    companion object {
        fun fromJson(value: Map<String, Any?>): GaitReference {
            val validated = GaitReferencePayload.validate(value)
            return GaitReference(validated["recorded_at"] as String,
                integer(validated["right_strides"], "right_strides", 10L..Int.MAX_VALUE.toLong()).toInt(),
                integer(validated["left_strides"], "left_strides", 10L..Int.MAX_VALUE.toLong()).toInt(),
                Collections.unmodifiableMap(jsonMap(validated["metrics"]).mapValues { (it.value as Number).toDouble() }))
        }
    }
}

data class GaitMetrics(val values: Map<String, Number?>) {
    fun toJson(): Map<String, Any?> = values.toMap()
    companion object {
        fun fromJson(value: Map<String, Any?>): GaitMetrics {
            val metrics = gaitMetricLabels.keys.associateWith { key ->
                require(value.containsKey(key)) { "Missing gait $key." }
                if (key.endsWith("_steps") || key.endsWith("_strides")) integer(value[key], key).toInt()
                else metric(value[key], key)
            }
            require(metrics["duration_s"] != null) { "Missing gait duration." }
            return GaitMetrics(Collections.unmodifiableMap(metrics))
        }
        fun empty() = fromJson(gaitMetricLabels.keys.associateWith {
            if (it == "duration_s" || it.endsWith("_steps") || it.endsWith("_strides")) 0 else null
        })
    }
}

private fun comparison(value: Any?): String? {
    require(value == null || value in setOf("within_reference", "outside_reference", "insufficient_data")) { "Invalid gait comparison." }
    return value as String?
}

data class GaitDeviation(val metric: String, val percent: Double) {
    fun toJson(): Map<String, Any?> = mapOf("metric" to metric, "deviation_pct" to percent)
    companion object {
        fun fromJson(value: Map<String, Any?>): GaitDeviation {
            require(value["metric"] in gaitTimingKeys) { "Invalid gait deviation metric." }
            return GaitDeviation(value["metric"] as String,
                metric(value["deviation_pct"], "deviation_pct") ?: throw IllegalArgumentException("Missing deviation."))
        }
    }
}

private fun deviations(value: Any?): List<GaitDeviation> {
    require(value is List<*>) { "Invalid gait deviations." }
    val seen = mutableSetOf<String>()
    return immutable(value.map {
        GaitDeviation.fromJson(jsonMap(it)).also { require(seen.add(it.metric)) { "Duplicate gait deviation." } }
    })
}

data class GaitSummary(val metrics: GaitMetrics, val comparison: String?, val deviations: List<GaitDeviation>, val interrupted: Boolean) {
    fun toJson(): Map<String, Any?> = mapOf("metrics" to metrics.toJson(), "comparison" to comparison,
        "deviations" to deviations.map { it.toJson() }, "interrupted" to interrupted)
    companion object {
        fun fromJson(value: Map<String, Any?>): GaitSummary {
            require(value["interrupted"] is Boolean && value.containsKey("comparison")) { "Invalid gait summary." }
            val result = GaitSummary(GaitMetrics.fromJson(jsonMap(value["metrics"])), comparison(value["comparison"]),
                deviations(value["deviations"]), value["interrupted"] as Boolean)
            require(!result.interrupted || result.comparison == "insufficient_data") { "Interrupted trial cannot be classified." }
            if (result.comparison in setOf("within_reference", "outside_reference")) {
                require((result.metrics.values.getValue("right_strides")!!.toLong() >= 10) &&
                    (result.metrics.values.getValue("left_strides")!!.toLong() >= 10) &&
                    gaitTimingKeys.all { (result.metrics.values[it]?.toDouble() ?: 0.0) > 0 }) { "Insufficient gait metrics for comparison." }
            }
            require((result.comparison == "outside_reference") == result.deviations.isNotEmpty()) { "Inconsistent gait comparison deviations." }
            return result
        }
    }
}

data class GaitAnalytics(val state: String, val reason: String? = null, val progress: Double = 0.0,
    val metrics: GaitMetrics, val comparison: String? = null, val deviations: List<GaitDeviation> = emptyList(),
    val referencePreview: GaitReference? = null, val summary: GaitSummary? = null) {
    fun unavailable(message: String) = GaitAnalytics("interrupted", message, metrics = GaitMetrics.empty(),
        comparison = "insufficient_data", summary = summary)
    fun toJson(): Map<String, Any?> = mapOf("state" to state, "reason" to reason, "progress" to progress,
        "metrics" to metrics.toJson(), "comparison" to comparison, "deviations" to deviations.map { it.toJson() },
        "reference_preview" to referencePreview?.toJson(), "summary" to summary?.toJson())
    companion object {
        fun fromJson(value: Map<String, Any?>): GaitAnalytics {
            require(value["state"] in setOf("setup", "forefoot_unloaded", "forefoot_loaded", "standing", "ready", "recording", "active", "reference_ready", "ended", "interrupted") &&
                value.keys.containsAll(setOf("reason", "comparison", "reference_preview", "summary"))) { "Invalid gait analytics." }
            return GaitAnalytics(value["state"] as String, textOrNull(value["reason"], "reason"),
                metric(value["progress"], "progress", max = 1.0) ?: throw IllegalArgumentException("Missing gait progress."),
                GaitMetrics.fromJson(jsonMap(value["metrics"])), comparison(value["comparison"]), deviations(value["deviations"]),
                value["reference_preview"]?.let { GaitReference.fromJson(jsonMap(it)) }, value["summary"]?.let { GaitSummary.fromJson(jsonMap(it)) })
        }
    }
}
