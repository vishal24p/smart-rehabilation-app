package com.example.rehab_monitor

import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import kotlin.math.abs

internal fun jsonMap(value: Any?): Map<String, Any?> {
    require(value is Map<*, *> && value.keys.all { it is String }) { "Invalid JSON object." }
    return value.entries.associate { it.key as String to it.value }
}

internal fun decodeJson(value: String): Map<String, Any?> {
    fun unwrap(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        is JSONObject -> value.keys().asSequence().associateWith { unwrap(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { unwrap(value.get(it)) }
        else -> value
    }
    return jsonMap(unwrap(JSONObject(value)))
}

internal fun metric(value: Any?, key: String, signed: Boolean = false, max: Double = Double.MAX_VALUE): Double? {
    if (value == null) return null
    require(value is Number && value.toDouble().isFinite() && abs(value.toDouble()) <= max &&
        (signed || value.toDouble() >= 0)) { "Invalid $key." }
    return value.toDouble()
}

internal fun integer(value: Any?, key: String, range: LongRange = 0L..Int.MAX_VALUE.toLong()): Long {
    require((value is Int || value is Long) && (value as Number).toLong() in range) { "Invalid $key." }
    return (value as Number).toLong()
}

internal fun <T> immutable(values: List<T>): List<T> = Collections.unmodifiableList(values.toList())
internal fun textOrNull(value: Any?, key: String): String? {
    require(value == null || value is String) { "Invalid $key." }
    return value as String?
}
internal fun boolOrNull(value: Any?, key: String): Boolean? {
    require(value == null || value is Boolean) { "Invalid $key." }
    return value as Boolean?
}

enum class WearableStatus { idle, connecting, receiving, live, reconnecting, disconnected, error, unsupported }
enum class RehabState(val wireName: String) {
    setup("setup"), heelZero("heel_zero"), heelUnloaded("heel_unloaded"), heelLoaded("heel_loaded"),
    standing("standing"), movementReady("movement_ready"), movement("movement"), ready("ready"),
    active("active"), ended("ended"), interrupted("interrupted"), needsCalibration("needs_calibration")
}

data class SensorSample(
    val timeUs: Long, val restart: Boolean, val thighAccel: List<Double>?, val thighGyro: List<Double>?,
    val shinAccel: List<Double>?, val shinGyro: List<Double>?, val fsr: Int, val fsrLeft: Int? = null, val scaled: Boolean,
) {
    fun toJson(): Map<String, Any?> = mapOf("time_us" to timeUs, "restart" to restart,
        "thigh_accel" to thighAccel, "thigh_gyro" to thighGyro, "shin_accel" to shinAccel,
        "shin_gyro" to shinGyro, "fsr" to fsr, "fsr_left" to fsrLeft, "scaled" to scaled)
    companion object {
        fun fromJson(value: Map<String, Any?>): SensorSample {
            require(value["scaled"] is Boolean && value["restart"] is Boolean) { "Invalid sensor sample." }
            val scaled = value["scaled"] as Boolean
            fun vector(key: String): List<Double>? {
                require(value.containsKey(key)) { "Missing $key." }
                val raw = value[key] ?: return null
                require(raw is List<*> && raw.size == 3) { "Invalid motion readings." }
                return immutable(raw.map {
                    val number = metric(it, key, signed = true) ?: throw IllegalArgumentException("Invalid motion readings.")
                    require(scaled || (number in -32768.0..32767.0 && number == kotlin.math.floor(number))) { "Invalid raw motion readings." }
                    number
                })
            }
            val ta = vector("thigh_accel"); val tg = vector("thigh_gyro")
            val sa = vector("shin_accel"); val sg = vector("shin_gyro")
            require((ta == null) == (tg == null) && (sa == null) == (sg == null)) { "Incomplete motion readings." }
            return SensorSample(integer(value["time_us"], "time_us", 0L..0xffffffffL), value["restart"] as Boolean,
                ta, tg, sa, sg, integer(value["fsr"], "fsr", 0L..4095L).toInt(),
                value["fsr_left"]?.let { integer(it, "fsr_left", 0L..4095L).toInt() }, scaled)
        }
    }
}

data class HeelPoint(val receivedAt: Long, val adc: Int, val leftAdc: Int? = null)

data class RehabSummary(val cycles: Int, val romDeg: Double?, val activeS: Double,
    val cycleTimesS: List<Double>, val interrupted: Boolean) {
    fun toJson(): Map<String, Any?> = mapOf("cycles" to cycles, "rom_deg" to romDeg, "active_s" to activeS,
        "cycle_times_s" to cycleTimesS, "interrupted" to interrupted)
    companion object {
        fun fromJson(value: Map<String, Any?>): RehabSummary {
            require(value.containsKey("rom_deg") && value["interrupted"] is Boolean) { "Invalid session summary." }
            val cycles = integer(value["cycles"], "cycles").toInt()
            val times = value["cycle_times_s"]
            require(times is List<*> && times.size == cycles) { "Invalid cycle times." }
            return RehabSummary(cycles, metric(value["rom_deg"], "rom_deg"),
                metric(value["active_s"], "active_s") ?: throw IllegalArgumentException("Missing active_s."),
                immutable(times.map { metric(it, "cycle_times_s") ?: throw IllegalArgumentException("Invalid cycle times.") }),
                value["interrupted"] as Boolean)
        }
    }
}

data class RehabAnalytics(
    val state: RehabState, val reason: String?, val progress: Double,
    val angleDeg: Double? = null, val romDeg: Double? = null, val cycles: Int? = null,
    val lastCycleS: Double? = null, val heelContact: Boolean? = null, val heelSaturated: Boolean = false,
    val leftHeelContact: Boolean? = null, val leftHeelSaturated: Boolean = false,
    val heelShareRight: Double? = null, val heelShareLeft: Double? = null, val heelShareReason: String? = null,
    val heelZero: Map<String, Any?>? = null, val summary: RehabSummary? = null,
    val thigh: ThighAnalytics? = null, val gait: GaitAnalytics? = null,
) {
    fun unavailable(message: String) = RehabAnalytics(RehabState.interrupted, message, 0.0,
        summary = summary, thigh = thigh?.unavailable(message), gait = gait?.unavailable(message))
    fun toJson(): Map<String, Any?> = mapOf("state" to state.wireName, "reason" to reason, "progress" to progress,
        "angle_deg" to angleDeg, "rom_deg" to romDeg, "cycles" to cycles, "last_cycle_s" to lastCycleS,
        "heel_contact" to heelContact, "heel_saturated" to heelSaturated, "left_heel_contact" to leftHeelContact,
        "left_heel_saturated" to leftHeelSaturated, "heel_share_right" to heelShareRight, "heel_share_left" to heelShareLeft,
        "heel_share_reason" to heelShareReason, "heel_zero" to heelZero, "summary" to summary?.toJson(),
        "thigh" to thigh?.toJson(), "gait" to gait?.toJson())
    companion object {
        fun fromJson(value: Map<String, Any?>): RehabAnalytics {
            require(value.keys.containsAll(setOf("reason", "angle_deg", "rom_deg", "cycles", "last_cycle_s", "heel_contact", "summary"))) { "Missing rehab fields." }
            val state = RehabState.entries.firstOrNull { it.wireName == value["state"] }
                ?: throw IllegalArgumentException("Invalid rehab state.")
            val progress = metric(value["progress"], "progress", max = 1.0) ?: throw IllegalArgumentException("Missing progress.")
            require(value["heel_saturated"] is Boolean && (!value.containsKey("left_heel_saturated") || value["left_heel_saturated"] is Boolean)) { "Invalid heel saturation." }
            val right = metric(value["heel_share_right"], "heel_share_right", max = 100.0)
            val left = metric(value["heel_share_left"], "heel_share_left", max = 100.0)
            require((right == null) == (left == null) && (right == null || abs(right + left!! - 100) <= 0.01)) { "Invalid heel shares." }
            return RehabAnalytics(state, textOrNull(value["reason"], "reason"), progress,
                metric(value["angle_deg"], "angle_deg", signed = true), metric(value["rom_deg"], "rom_deg"),
                value["cycles"]?.let { integer(it, "cycles").toInt() }, metric(value["last_cycle_s"], "last_cycle_s"),
                boolOrNull(value["heel_contact"], "heel_contact"), value["heel_saturated"] as Boolean,
                boolOrNull(value["left_heel_contact"], "left_heel_contact"), value["left_heel_saturated"] as? Boolean ?: false,
                right, left, textOrNull(value["heel_share_reason"], "heel_share_reason"), value["heel_zero"]?.let { validateHeelZero(jsonMap(it)) },
                value["summary"]?.let { RehabSummary.fromJson(jsonMap(it)) }, value["thigh"]?.let { ThighAnalytics.fromJson(jsonMap(it)) },
                value["gait"]?.let { GaitAnalytics.fromJson(jsonMap(it)) })
        }
    }
}

data class ThighAnalytics(
    val state: String, val exerciseId: String? = null, val reason: String? = null, val zeroProgress: Double = 0.0,
    val tiltDeg: Double? = null, val referencePeakDeg: Double? = null, val recordedPeakDeg: Double? = null,
    val latestPeakDeg: Double? = null, val differenceDeg: Double? = null, val repetitions: Int = 0,
    val result: ThighExerciseResult? = null,
) {
    fun unavailable(message: String) = ThighAnalytics("interrupted", exerciseId, message,
        referencePeakDeg = referencePeakDeg, repetitions = repetitions, result = result)
    fun toJson(): Map<String, Any?> = mapOf("state" to state, "exercise_id" to exerciseId, "reason" to reason,
        "zero_progress" to zeroProgress, "tilt_deg" to tiltDeg, "reference_peak_deg" to referencePeakDeg,
        "recorded_peak_deg" to recordedPeakDeg, "latest_peak_deg" to latestPeakDeg, "difference_deg" to differenceDeg,
        "repetitions" to repetitions, "result" to result?.toJson())
    companion object {
        fun fromJson(value: Map<String, Any?>): ThighAnalytics {
            require(value["state"] in setOf("idle", "zeroing", "recording", "reference_ready", "active", "ended", "interrupted")) { "Invalid thigh state." }
            val id = textOrNull(value["exercise_id"], "exercise_id")
            require(id == null || id in exerciseNames) { "Invalid thigh exercise." }
            fun angle(key: String, signed: Boolean = false) = metric(value[key], key, signed, 180.0)
            return ThighAnalytics(value["state"] as String, id, textOrNull(value["reason"], "reason"),
                metric(value["zero_progress"], "zero_progress", max = 1.0) ?: throw IllegalArgumentException("Missing zero progress."),
                angle("tilt_deg"), angle("reference_peak_deg"), angle("recorded_peak_deg"), angle("latest_peak_deg"),
                angle("difference_deg", true), integer(value["repetitions"], "repetitions").toInt(),
                value["result"]?.let { ThighExerciseResult.fromJson(jsonMap(it)) })
        }
    }
}
