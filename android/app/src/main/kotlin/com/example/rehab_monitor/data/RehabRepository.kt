package com.example.rehab_monitor.data

import com.example.rehab_monitor.data.db.ExerciseReferenceEntity
import com.example.rehab_monitor.data.db.UserSettingsEntity
import com.example.rehab_monitor.data.db.WorkoutAttemptEntity
import com.example.rehab_monitor.data.db.WorkoutSessionEntity
import com.example.rehab_monitor.data.db.WorkoutSessionWithAttempts
import kotlinx.coroutines.flow.Flow

interface RehabRepository : WorkoutSessionRepository {
    val allSessionsFlow: Flow<List<WorkoutSessionWithAttempts>>
    val userSettingsFlow: Flow<UserSettingsEntity?>
    fun observeExerciseReference(exerciseId: String): Flow<ExerciseReferenceEntity?>

    suspend fun saveExerciseReference(entity: ExerciseReferenceEntity)
    suspend fun getExerciseReference(exerciseId: String): ExerciseReferenceEntity?
    suspend fun saveUserSettings(settings: UserSettingsEntity)
    suspend fun getUserSettings(): UserSettingsEntity?
    suspend fun insertSessionWithAttempts(session: WorkoutSessionEntity, attempts: List<WorkoutAttemptEntity>)
    suspend fun deleteSession(sessionId: String): Result<Unit>
}
