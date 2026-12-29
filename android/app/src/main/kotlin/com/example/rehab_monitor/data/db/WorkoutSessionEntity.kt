package com.example.rehab_monitor.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "workout_sessions",
    indices = [
        Index(value = ["started_at"], name = "index_workout_sessions_started_at"),
        Index(value = ["status"], name = "index_workout_sessions_status")
    ]
)
data class WorkoutSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,

    @ColumnInfo(name = "started_at")
    val startedAt: Long,

    @ColumnInfo(name = "ended_at")
    val endedAt: Long? = null,

    @ColumnInfo(name = "exercise_id")
    val exerciseId: String = "squat",

    @ColumnInfo(name = "rep_count")
    val repCount: Int = 0,

    @ColumnInfo(name = "target_reps")
    val targetReps: Int = 10,

    @ColumnInfo(name = "target_angle")
    val targetAngle: Double? = null,

    @ColumnInfo(name = "hold_seconds")
    val holdSeconds: Double? = null,

    @ColumnInfo(name = "peak_rom")
    val peakRom: Double? = null,

    @ColumnInfo(name = "status")
    val status: String = "active", // "active" | "ended"

    @ColumnInfo(name = "notes")
    val notes: String? = null
) {
    val startedAtIso: String
        get() = Converters.epochMillisToIso(startedAt)

    val endedAtIso: String?
        get() = endedAt?.let { Converters.epochMillisToIso(it) }

    val isUnfinished: Boolean
        get() = status == "active"
}
