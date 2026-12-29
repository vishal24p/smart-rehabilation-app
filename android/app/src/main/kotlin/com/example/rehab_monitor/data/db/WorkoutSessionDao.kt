package com.example.rehab_monitor.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutSessionDao {

    @Transaction
    @Query("SELECT * FROM workout_sessions ORDER BY started_at DESC")
    fun getAllSessionsWithAttempts(): Flow<List<WorkoutSessionWithAttempts>>

    @Query("SELECT * FROM workout_sessions WHERE started_at >= :startTime AND started_at <= :endTime ORDER BY started_at ASC")
    fun getSessionsBetween(startTime: Long, endTime: Long): Flow<List<WorkoutSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSession(session: WorkoutSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAttempts(attempts: List<WorkoutAttemptEntity>)

    @Transaction
    fun insertSessionAndAttempts(session: WorkoutSessionEntity, attempts: List<WorkoutAttemptEntity>) {
        insertSession(session)
        if (attempts.isNotEmpty()) {
            insertAttempts(attempts)
        }
    }

    @Query("DELETE FROM workout_sessions WHERE id = :id")
    fun deleteSessionById(id: String): Int

    @Transaction
    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    fun getSessionWithAttemptsById(id: String): WorkoutSessionWithAttempts?

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    fun getSessionById(id: String): WorkoutSessionEntity?

    @Query("SELECT * FROM workout_attempts WHERE session_id = :sessionId ORDER BY attempt_number ASC")
    fun getAttemptsForSession(sessionId: String): List<WorkoutAttemptEntity>

    @Query("UPDATE workout_sessions SET status = 'ended', ended_at = :endedAt WHERE id = :id")
    fun closeSession(id: String, endedAt: Long): Int

    @Query("DELETE FROM workout_sessions")
    fun deleteAllSessions(): Int
}
