package com.example.rehab_monitor.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.data.ExerciseResultRecord
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.data.WorkoutAttemptRecord

@Entity(
    tableName = "workout_attempts",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id"], name = "index_workout_attempts_session_id")
    ]
)
data class WorkoutAttemptEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "session_id")
    val sessionId: String,

    @ColumnInfo(name = "attempt_number")
    val attemptNumber: Int = 1,

    @ColumnInfo(name = "rep_number")
    val repNumber: Int = 0,

    @ColumnInfo(name = "rom_achieved")
    val romAchieved: Double? = null,

    @ColumnInfo(name = "target_met")
    val targetMet: Boolean = false,

    @ColumnInfo(name = "hold_duration_ms")
    val holdDurationMs: Long = 0L,

    @ColumnInfo(name = "notes")
    val notes: String? = null
) {
    fun toDomainAttempt(session: WorkoutSessionEntity): WorkoutAttemptRecord {
        val rawNotes = notes
        if (!rawNotes.isNullOrBlank() && rawNotes.trim().startsWith("{")) {
            val record = runCatching {
                val map = Converters().jsonToMap(rawNotes)
                WorkoutAttemptRecord.fromMap(map)
            }.getOrNull()
            if (record != null) return record
        }

        val outcome = if (targetMet) ExerciseOutcome.TARGET_REACHED else ExerciseOutcome.ENDED_EARLY
        val exerciseId = session.exerciseId
        val targetAngle = session.targetAngle
        val diffDeg = romAchieved?.let { rom -> targetAngle?.let { target -> rom - target } }

        return WorkoutAttemptRecord(
            id = "${session.id}_attempt_$attemptNumber",
            exerciseId = exerciseId,
            exerciseName = ExerciseType.fromId(exerciseId).displayName,
            startedAt = session.startedAtIso,
            endedAt = session.endedAtIso ?: session.startedAtIso,
            result = ExerciseResultRecord(
                repetitions = repNumber,
                repTarget = session.targetReps,
                activeSeconds = holdDurationMs / 1000.0,
                latestPeakDeg = romAchieved,
                referencePeakDeg = targetAngle,
                differenceDeg = diffDeg,
                outcome = outcome
            )
        )
    }

    companion object {
        fun fromDomainAttempt(
            attempt: WorkoutAttemptRecord,
            sessionId: String,
            attemptNumber: Int
        ): WorkoutAttemptEntity {
            val jsonNotes = Converters().mapToJson(attempt.toMap())
            return WorkoutAttemptEntity(
                id = 0L,
                sessionId = sessionId,
                attemptNumber = attemptNumber,
                repNumber = attempt.result.repetitions,
                romAchieved = attempt.result.latestPeakDeg,
                targetMet = attempt.result.outcome == ExerciseOutcome.TARGET_REACHED,
                holdDurationMs = (attempt.result.activeSeconds * 1000.0).toLong(),
                notes = jsonNotes
            )
        }
    }
}
