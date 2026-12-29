package com.example.rehab_monitor.data

import android.content.Context
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WorkoutSessionPayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class ExerciseType(val id: String, val displayName: String, val defaultTarget: Int) {
    SQUAT("squat", "Squat", 10),
    SIT_TO_STAND("sit_to_stand", "Sit-to-stand", 10),
    KNEE_EXTENSION("knee_extension", "Knee extension", 10);

    companion object {
        fun fromId(id: String): ExerciseType =
            entries.firstOrNull { it.id == id } ?: SQUAT
    }
}

enum class ExerciseOutcome(val wireName: String, val label: String) {
    TARGET_REACHED("target_reached", "Exercise completed"),
    ENDED_EARLY("ended_early", "Ended early"),
    INTERRUPTED("interrupted", "Interrupted");

    companion object {
        fun fromWire(name: String?): ExerciseOutcome =
            entries.firstOrNull { it.wireName == name } ?: INTERRUPTED
    }
}

data class ExerciseResultRecord(
    val repetitions: Int,
    val repTarget: Int,
    val activeSeconds: Double,
    val latestPeakDeg: Double?,
    val referencePeakDeg: Double?,
    val differenceDeg: Double?,
    val outcome: ExerciseOutcome
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "repetitions" to repetitions,
        "rep_target" to repTarget,
        "active_s" to activeSeconds,
        "latest_peak_deg" to latestPeakDeg,
        "reference_peak_deg" to referencePeakDeg,
        "difference_deg" to differenceDeg,
        "outcome" to outcome.wireName
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(raw: Map<String, Any?>): ExerciseResultRecord {
            return ExerciseResultRecord(
                repetitions = (raw["repetitions"] as Number).toInt(),
                repTarget = (raw["rep_target"] as Number).toInt(),
                activeSeconds = (raw["active_s"] as Number).toDouble(),
                latestPeakDeg = (raw["latest_peak_deg"] as? Number)?.toDouble(),
                referencePeakDeg = (raw["reference_peak_deg"] as? Number)?.toDouble(),
                differenceDeg = (raw["difference_deg"] as? Number)?.toDouble(),
                outcome = ExerciseOutcome.fromWire(raw["outcome"] as? String)
            )
        }
    }
}

data class WorkoutAttemptRecord(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val startedAt: String,
    val endedAt: String,
    val result: ExerciseResultRecord
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "exercise_id" to exerciseId,
        "started_at" to startedAt,
        "ended_at" to endedAt,
        "result" to result.toMap()
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(raw: Map<String, Any?>): WorkoutAttemptRecord {
            val exId = raw["exercise_id"] as String
            return WorkoutAttemptRecord(
                id = raw["id"] as String,
                exerciseId = exId,
                exerciseName = ExerciseType.fromId(exId).displayName,
                startedAt = raw["started_at"] as String,
                endedAt = raw["ended_at"] as String,
                result = ExerciseResultRecord.fromMap(raw["result"] as Map<String, Any?>)
            )
        }
    }
}

data class WorkoutSessionRecord(
    val id: String,
    val startedAt: String,
    val endedAt: String?,
    val status: String, // "active" | "ended"
    val exercises: List<WorkoutAttemptRecord>
) {
    val totalReps: Int get() = exercises.sumOf { it.result.repetitions }
    val isUnfinished: Boolean get() = status == "active"

    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "started_at" to startedAt,
        "ended_at" to endedAt,
        "status" to status,
        "exercises" to exercises.map { it.toMap() }
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(raw: Map<String, Any?>): WorkoutSessionRecord {
            val exercisesRaw = raw["exercises"] as? List<Map<String, Any?>> ?: emptyList()
            return WorkoutSessionRecord(
                id = raw["id"] as String,
                startedAt = raw["started_at"] as String,
                endedAt = raw["ended_at"] as? String,
                status = raw["status"] as String,
                exercises = exercisesRaw.map { WorkoutAttemptRecord.fromMap(it) }
            )
        }

        fun createNew(id: String, startedAt: String = currentIsoUtcString()): WorkoutSessionRecord {
            return WorkoutSessionRecord(
                id = id,
                startedAt = startedAt,
                endedAt = null,
                status = "active",
                exercises = emptyList()
            )
        }

        fun currentIsoUtcString(): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return sdf.format(Date())
        }
    }
}

interface WorkoutSessionRepository {
    val sessionsFlow: Flow<List<WorkoutSessionRecord>>
    suspend fun getSessions(): Result<List<WorkoutSessionRecord>>
    suspend fun saveSession(session: WorkoutSessionRecord): Result<WorkoutSessionRecord>
    suspend fun getRepTargets(): Map<String, Int>
    suspend fun saveRepTargets(targets: Map<String, Int>): Result<Unit>
    suspend fun closeSession(sessionId: String): Result<WorkoutSessionRecord>
}

class DefaultWorkoutSessionRepository(
    private val store: ExerciseReferenceStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : WorkoutSessionRepository {

    private val _sessionsFlow = MutableStateFlow<List<WorkoutSessionRecord>>(emptyList())
    override val sessionsFlow: Flow<List<WorkoutSessionRecord>> = _sessionsFlow.asStateFlow()

    override suspend fun getSessions(): Result<List<WorkoutSessionRecord>> = withContext(dispatcher) {
        runCatching {
            val rawSessions = store.loadSessions()
            val sessions = rawSessions.map { WorkoutSessionRecord.fromMap(it) }
                .sortedByDescending { it.startedAt }
            _sessionsFlow.value = sessions
            sessions
        }
    }

    override suspend fun saveSession(session: WorkoutSessionRecord): Result<WorkoutSessionRecord> = withContext(dispatcher) {
        runCatching {
            val map = session.toMap()
            val validated = store.saveSession(map)
            val savedRecord = WorkoutSessionRecord.fromMap(validated)
            // Reload cached list
            val updated = store.loadSessions().map { WorkoutSessionRecord.fromMap(it) }
                .sortedByDescending { it.startedAt }
            _sessionsFlow.value = updated
            savedRecord
        }
    }

    override suspend fun getRepTargets(): Map<String, Int> = withContext(dispatcher) {
        runCatching {
            val settings = store.loadSettings()
            @Suppress("UNCHECKED_CAST")
            val targets = settings["rep_targets"] as? Map<String, Int>
            targets ?: mapOf("squat" to 10, "sit_to_stand" to 10)
        }.getOrDefault(mapOf("squat" to 10, "sit_to_stand" to 10))
    }

    override suspend fun saveRepTargets(targets: Map<String, Int>): Result<Unit> = withContext(dispatcher) {
        runCatching {
            val current = store.loadSettings()
            store.saveSettings(current + ("rep_targets" to targets))
            Unit
        }
    }

    override suspend fun closeSession(sessionId: String): Result<WorkoutSessionRecord> = withContext(dispatcher) {
        runCatching {
            val sessions = store.loadSessions().map { WorkoutSessionRecord.fromMap(it) }
            val existing = sessions.firstOrNull { it.id == sessionId }
                ?: throw IllegalArgumentException("Session not found: $sessionId")
            val closed = existing.copy(
                status = "ended",
                endedAt = existing.endedAt ?: WorkoutSessionRecord.currentIsoUtcString()
            )
            val validated = store.saveSession(closed.toMap())
            val saved = WorkoutSessionRecord.fromMap(validated)
            val updated = store.loadSessions().map { WorkoutSessionRecord.fromMap(it) }
                .sortedByDescending { it.startedAt }
            _sessionsFlow.value = updated
            saved
        }
    }

    companion object {
        @Volatile
        private var instance: DefaultWorkoutSessionRepository? = null

        fun getInstance(context: Context): DefaultWorkoutSessionRepository =
            instance ?: synchronized(this) {
                instance ?: DefaultWorkoutSessionRepository(
                    ExerciseReferenceStore(context.applicationContext)
                ).also { instance = it }
            }
    }
}
