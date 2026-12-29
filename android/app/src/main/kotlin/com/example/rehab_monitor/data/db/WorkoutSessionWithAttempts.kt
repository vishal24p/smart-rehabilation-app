package com.example.rehab_monitor.data.db

import androidx.room.Embedded
import androidx.room.Relation
import com.example.rehab_monitor.data.WorkoutSessionRecord

data class WorkoutSessionWithAttempts(
    @Embedded
    val session: WorkoutSessionEntity,

    @Relation(
        parentColumn = "id",
        entityColumn = "session_id"
    )
    val attempts: List<WorkoutAttemptEntity> = emptyList()
) {
    fun toDomainRecord(): WorkoutSessionRecord {
        val exerciseRecords = attempts.map { attempt ->
            attempt.toDomainAttempt(session)
        }
        return WorkoutSessionRecord(
            id = session.id,
            startedAt = session.startedAtIso,
            endedAt = session.endedAtIso,
            status = session.status,
            exercises = exerciseRecords
        )
    }

    companion object {
        fun fromDomainRecord(record: WorkoutSessionRecord): Pair<WorkoutSessionEntity, List<WorkoutAttemptEntity>> {
            val startedAtMillis = Converters.isoToEpochMillis(record.startedAt)
            val endedAtMillis = record.endedAt?.let { Converters.isoToEpochMillis(it) }
            val firstAttempt = record.exercises.firstOrNull()
            val exId = firstAttempt?.exerciseId ?: "squat"
            val totalReps = record.totalReps
            val targetReps = firstAttempt?.result?.repTarget ?: 10
            val targetAngle = firstAttempt?.result?.referencePeakDeg
            val peakRom = record.exercises.mapNotNull { it.result.latestPeakDeg }.maxOrNull()
            val holdSeconds = firstAttempt?.result?.activeSeconds

            val sessionEntity = WorkoutSessionEntity(
                id = record.id,
                startedAt = startedAtMillis,
                endedAt = endedAtMillis,
                exerciseId = exId,
                repCount = totalReps,
                targetReps = targetReps,
                targetAngle = targetAngle,
                holdSeconds = holdSeconds,
                peakRom = peakRom,
                status = record.status,
                notes = null
            )

            val attemptEntities = record.exercises.mapIndexed { index, attempt ->
                WorkoutAttemptEntity.fromDomainAttempt(attempt, record.id, index + 1)
            }

            return Pair(sessionEntity, attemptEntities)
        }
    }
}
