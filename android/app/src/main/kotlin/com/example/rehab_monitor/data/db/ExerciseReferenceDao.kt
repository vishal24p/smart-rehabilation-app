package com.example.rehab_monitor.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExerciseReferenceDao {

    @Query("SELECT * FROM exercise_references WHERE exercise_id = :id")
    fun observeReference(id: String): Flow<ExerciseReferenceEntity?>

    @Query("SELECT * FROM exercise_references WHERE exercise_id = :id")
    fun getReference(id: String): ExerciseReferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertReference(entity: ExerciseReferenceEntity)

    @Query("SELECT * FROM exercise_references")
    fun getAllReferences(): List<ExerciseReferenceEntity>

    @Query("SELECT * FROM exercise_references")
    fun observeAllReferences(): Flow<List<ExerciseReferenceEntity>>

    @Query("DELETE FROM exercise_references WHERE exercise_id = :id")
    fun deleteReferenceById(id: String): Int

    @Query("DELETE FROM exercise_references")
    fun deleteAllReferences(): Int
}
