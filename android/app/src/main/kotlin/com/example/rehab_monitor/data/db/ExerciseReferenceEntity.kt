package com.example.rehab_monitor.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONObject

@Entity(tableName = "exercise_references")
data class ExerciseReferenceEntity(
    @PrimaryKey
    @ColumnInfo(name = "exercise_id")
    val exerciseId: String,

    @ColumnInfo(name = "target_angle")
    val targetAngle: Double,

    @ColumnInfo(name = "min_rom")
    val minRom: Double,

    @ColumnInfo(name = "max_rom")
    val maxRom: Double,

    @ColumnInfo(name = "hold_time_seconds")
    val holdTimeSeconds: Double = 3.0,

    @ColumnInfo(name = "target_reps")
    val targetReps: Int = 10,

    @ColumnInfo(name = "trajectory_json")
    val trajectoryJson: String? = null,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toLegacyMap(): Map<String, Any> {
        val rawJson = trajectoryJson
        if (!rawJson.isNullOrBlank() && rawJson.trim().startsWith("{")) {
            val parsed = runCatching {
                val map = Converters().jsonToMap(rawJson)
                if (map.containsKey("reference_peak_deg") && map.containsKey("bend_threshold_deg")) {
                    @Suppress("UNCHECKED_CAST")
                    map as Map<String, Any>
                } else null
            }.getOrNull()
            if (parsed != null) return parsed
        }

        return mapOf(
            "exercise_id" to exerciseId,
            "measurement_version" to "thigh_tilt_v1",
            "reference_peak_deg" to targetAngle,
            "bend_threshold_deg" to minRom,
            "upright_band_deg" to (minRom / 2.0).coerceAtLeast(5.0),
            "placement" to "front_thigh",
            "recorded_at" to Converters.epochMillisToIso(updatedAt)
        )
    }

    companion object {
        fun fromLegacyMap(map: Map<String, Any>): ExerciseReferenceEntity {
            val id = (map["exercise_id"] as? String) ?: "unknown"
            val peak = (map["reference_peak_deg"] as? Number)?.toDouble() ?: 75.0
            val bend = (map["bend_threshold_deg"] as? Number)?.toDouble() ?: (peak * 0.5).coerceAtLeast(10.0)
            val recordedAt = map["recorded_at"] as? String
            val updatedMillis = if (recordedAt != null) {
                runCatching { Converters.isoToEpochMillis(recordedAt) }.getOrDefault(System.currentTimeMillis())
            } else {
                System.currentTimeMillis()
            }
            val hold = (map["hold_duration_s"] as? Number)?.toDouble() ?: 3.0
            val targetReps = (map["target_reps"] as? Number)?.toInt() ?: 10
            val trajectory = map["raw_trajectory_json"] as? String ?: JSONObject(map).toString()

            return ExerciseReferenceEntity(
                exerciseId = id,
                targetAngle = peak,
                minRom = bend,
                maxRom = peak,
                holdTimeSeconds = hold,
                targetReps = targetReps,
                trajectoryJson = trajectory,
                updatedAt = updatedMillis
            )
        }
    }
}
