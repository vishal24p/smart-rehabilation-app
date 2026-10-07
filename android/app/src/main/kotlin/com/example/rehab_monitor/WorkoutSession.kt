package com.example.rehab_monitor

import java.time.Instant
import java.time.format.DateTimeFormatterBuilder

private val utcFormatter = DateTimeFormatterBuilder().appendInstant(6).toFormatter()
internal fun utcString(value: Instant): String = utcFormatter.format(value)
private fun sessionId(value: Any?): String {
    require(value is String && value.length in 1..100) { "Invalid session identity." }
    return value
}
private fun sessionDate(value: Any?): Instant {
    require(value is String && Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z").matches(value)) { "Invalid session date." }
    val parsed = try { Instant.parse(value) } catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Invalid session date.", error) }
    require(utcString(parsed).take(19) == value.take(19)) { "Invalid session date." }
    return parsed
}

data class WorkoutAttempt(val id: String, val exerciseId: String, val startedAt: Instant,
    val endedAt: Instant, val result: ThighExerciseResult) {
    fun toJson(): Map<String, Any?> = mapOf("id" to id, "exercise_id" to exerciseId,
        "started_at" to utcString(startedAt), "ended_at" to utcString(endedAt), "result" to result.toJson())
    companion object {
        fun fromJson(value: Map<String, Any?>): WorkoutAttempt {
            require(value.keys == setOf("id", "exercise_id", "started_at", "ended_at", "result") && value["exercise_id"] in exerciseNames) { "Invalid exercise result." }
            val start = sessionDate(value["started_at"]); val end = sessionDate(value["ended_at"])
            val result = ThighExerciseResult.fromJson(jsonMap(value["result"]))
            require(end >= start && result.repTarget != null && result.repetitions <= result.repTarget) { "Invalid exercise result." }
            return WorkoutAttempt(sessionId(value["id"]), value["exercise_id"] as String, start, end, result)
        }
    }
}

data class WorkoutSession(val id: String, val startedAt: Instant, val endedAt: Instant? = null,
    val status: String = "active", val exercises: List<WorkoutAttempt> = emptyList()) {
    val totalReps: Int get() = exercises.sumOf { it.result.repetitions }
    fun withExercises(attempts: List<WorkoutAttempt>) = copy(exercises = immutable(attempts))
    fun ended(end: Instant) = copy(endedAt = end, status = "ended")
    fun toJson(): Map<String, Any?> = mapOf("id" to id, "started_at" to utcString(startedAt), "ended_at" to endedAt?.let(::utcString),
        "status" to status, "exercises" to exercises.map { it.toJson() })
    companion object {
        fun fromJson(value: Map<String, Any?>): WorkoutSession {
            require(value.keys == setOf("id", "started_at", "ended_at", "status", "exercises") &&
                value["status"] in setOf("active", "ended") && (value["status"] == "active") == (value["ended_at"] == null)) { "Invalid saved session." }
            val start = sessionDate(value["started_at"]); val end = value["ended_at"]?.let(::sessionDate)
            require(end == null || end >= start) { "Invalid session end." }
            val rows = value["exercises"]
            require(rows is List<*>) { "Invalid exercise results." }
            var previousEnd = start
            val ids = mutableSetOf<String>()
            val attempts = rows.map {
                val attempt = WorkoutAttempt.fromJson(jsonMap(it))
                require(ids.add(attempt.id) && attempt.startedAt >= previousEnd && (end == null || attempt.endedAt <= end)) { "Invalid exercise order." }
                previousEnd = attempt.endedAt
                attempt
            }
            return WorkoutSession(sessionId(value["id"]), start, end, value["status"] as String, immutable(attempts))
        }
    }
}
