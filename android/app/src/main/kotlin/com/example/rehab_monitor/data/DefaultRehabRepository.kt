package com.example.rehab_monitor.data

import android.content.Context
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.data.db.Converters
import com.example.rehab_monitor.data.db.ExerciseReferenceDao
import com.example.rehab_monitor.data.db.ExerciseReferenceEntity
import com.example.rehab_monitor.data.db.RehabDatabase
import com.example.rehab_monitor.data.db.UserSettingsDao
import com.example.rehab_monitor.data.db.UserSettingsEntity
import com.example.rehab_monitor.data.db.WorkoutAttemptEntity
import com.example.rehab_monitor.data.db.WorkoutSessionDao
import com.example.rehab_monitor.data.db.WorkoutSessionEntity
import com.example.rehab_monitor.data.db.WorkoutSessionWithAttempts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class DefaultRehabRepository(
    private val database: RehabDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : RehabRepository {

    private val workoutSessionDao: WorkoutSessionDao = database.workoutSessionDao()
    private val exerciseReferenceDao: ExerciseReferenceDao = database.exerciseReferenceDao()
    private val userSettingsDao: UserSettingsDao = database.userSettingsDao()

    override val allSessionsFlow: Flow<List<WorkoutSessionWithAttempts>> =
        workoutSessionDao.getAllSessionsWithAttempts()

    override val sessionsFlow: Flow<List<WorkoutSessionRecord>> =
        allSessionsFlow.map { list ->
            list.map { it.toDomainRecord() }
        }.distinctUntilChanged()

    override val userSettingsFlow: Flow<UserSettingsEntity?> =
        userSettingsDao.observeSettings()

    override fun observeExerciseReference(exerciseId: String): Flow<ExerciseReferenceEntity?> =
        exerciseReferenceDao.observeReference(exerciseId)

    override suspend fun getSessions(): Result<List<WorkoutSessionRecord>> = withContext(dispatcher) {
        runCatching {
            allSessionsFlow.first().map { it.toDomainRecord() }
        }
    }

    override suspend fun saveSession(session: WorkoutSessionRecord): Result<WorkoutSessionRecord> = withContext(dispatcher) {
        runCatching {
            val (sessionEntity, attemptEntities) = WorkoutSessionWithAttempts.fromDomainRecord(session)
            workoutSessionDao.insertSessionAndAttempts(sessionEntity, attemptEntities)
            session
        }
    }

    override suspend fun closeSession(sessionId: String): Result<WorkoutSessionRecord> = withContext(dispatcher) {
        runCatching {
            val existing = workoutSessionDao.getSessionWithAttemptsById(sessionId)
                ?: throw IllegalArgumentException("Session not found: $sessionId")
            val endedAtMillis = System.currentTimeMillis()
            workoutSessionDao.closeSession(sessionId, endedAtMillis)
            val updated = existing.copy(
                session = existing.session.copy(status = "ended", endedAt = endedAtMillis)
            )
            updated.toDomainRecord()
        }
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> = withContext(dispatcher) {
        runCatching {
            workoutSessionDao.deleteSessionById(sessionId)
            Unit
        }
    }

    override suspend fun getRepTargets(): Map<String, Int> = withContext(dispatcher) {
        val settings = userSettingsDao.getSettings()
        settings?.getRepTargets() ?: Converters.DEFAULT_REP_TARGETS_MAP
    }

    override suspend fun saveRepTargets(targets: Map<String, Int>): Result<Unit> = withContext(dispatcher) {
        runCatching {
            val json = Converters().fromRepTargetsMap(targets)
            val current = userSettingsDao.getSettings() ?: UserSettingsEntity()
            userSettingsDao.upsertSettings(
                current.copy(
                    repTargetsJson = json,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun saveExerciseReference(entity: ExerciseReferenceEntity) = withContext(dispatcher) {
        exerciseReferenceDao.upsertReference(entity)
    }

    override suspend fun getExerciseReference(exerciseId: String): ExerciseReferenceEntity? = withContext(dispatcher) {
        exerciseReferenceDao.getReference(exerciseId)
    }

    override suspend fun saveUserSettings(settings: UserSettingsEntity) = withContext(dispatcher) {
        userSettingsDao.upsertSettings(settings)
    }

    override suspend fun getUserSettings(): UserSettingsEntity? = withContext(dispatcher) {
        userSettingsDao.getSettings()
    }

    override suspend fun insertSessionWithAttempts(
        session: WorkoutSessionEntity,
        attempts: List<WorkoutAttemptEntity>
    ) = withContext(dispatcher) {
        workoutSessionDao.insertSessionAndAttempts(session, attempts)
    }

    companion object {
        @Volatile
        private var instance: DefaultRehabRepository? = null

        fun getInstance(context: Context): DefaultRehabRepository =
            instance ?: synchronized(this) {
                instance ?: DefaultRehabRepository(
                    RehabDatabase.getInstance(context)
                ).also { instance = it }
            }

        fun fromStore(
            store: ExerciseReferenceStore,
            dispatcher: CoroutineDispatcher = Dispatchers.IO
        ): RehabRepository {
            return StoreBackedRehabRepository(store, dispatcher)
        }
    }
}

private class StoreBackedRehabRepository(
    private val store: ExerciseReferenceStore,
    private val dispatcher: CoroutineDispatcher
) : RehabRepository {

    private val delegate = DefaultWorkoutSessionRepository(store, dispatcher)

    override val sessionsFlow: Flow<List<WorkoutSessionRecord>>
        get() = delegate.sessionsFlow

    override val allSessionsFlow: Flow<List<WorkoutSessionWithAttempts>> =
        delegate.sessionsFlow.map { records ->
            records.map { record ->
                val (sess, atts) = WorkoutSessionWithAttempts.fromDomainRecord(record)
                WorkoutSessionWithAttempts(sess, atts)
            }
        }

    override val userSettingsFlow: Flow<UserSettingsEntity?> = flow {
        emit(getUserSettings())
    }

    override fun observeExerciseReference(exerciseId: String): Flow<ExerciseReferenceEntity?> = flow {
        emit(getExerciseReference(exerciseId))
    }

    override suspend fun getSessions(): Result<List<WorkoutSessionRecord>> =
        delegate.getSessions()

    override suspend fun saveSession(session: WorkoutSessionRecord): Result<WorkoutSessionRecord> =
        delegate.saveSession(session)

    override suspend fun closeSession(sessionId: String): Result<WorkoutSessionRecord> =
        delegate.closeSession(sessionId)

    override suspend fun getRepTargets(): Map<String, Int> =
        delegate.getRepTargets()

    override suspend fun saveRepTargets(targets: Map<String, Int>): Result<Unit> =
        delegate.saveRepTargets(targets)

    override suspend fun deleteSession(sessionId: String): Result<Unit> = withContext(dispatcher) {
        runCatching {
            // Legacy store doesn't have delete, but can be a no-op or custom if needed
            Unit
        }
    }

    override suspend fun saveExerciseReference(entity: ExerciseReferenceEntity): Unit = withContext(dispatcher) {
        store.save(entity.toLegacyMap())
    }

    override suspend fun getExerciseReference(exerciseId: String): ExerciseReferenceEntity? = withContext(dispatcher) {
        val references = store.load()
        val match = references.firstOrNull { it["exercise_id"] == exerciseId }
        match?.let { ExerciseReferenceEntity.fromLegacyMap(it) }
    }

    override suspend fun saveUserSettings(settings: UserSettingsEntity): Unit = withContext(dispatcher) {
        store.saveSettings(settings.toLegacySettingsMap())
    }

    override suspend fun getUserSettings(): UserSettingsEntity? = withContext(dispatcher) {
        val map = store.loadSettings()
        UserSettingsEntity.fromLegacySettingsMap(map)
    }

    override suspend fun insertSessionWithAttempts(
        session: WorkoutSessionEntity,
        attempts: List<WorkoutAttemptEntity>
    ) {
        val composite = WorkoutSessionWithAttempts(session, attempts)
        delegate.saveSession(composite.toDomainRecord())
    }
}
