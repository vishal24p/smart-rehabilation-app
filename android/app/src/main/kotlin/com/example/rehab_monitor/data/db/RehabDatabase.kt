package com.example.rehab_monitor.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WorkoutSessionEntity::class,
        WorkoutAttemptEntity::class,
        ExerciseReferenceEntity::class,
        UserSettingsEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class RehabDatabase : RoomDatabase() {

    abstract fun workoutSessionDao(): WorkoutSessionDao
    abstract fun exerciseReferenceDao(): ExerciseReferenceDao
    abstract fun userSettingsDao(): UserSettingsDao

    companion object {
        const val DATABASE_NAME = "rehab_reference.db"
        const val LEGACY_DATABASE_NAME = "exercise_references.db"

        @Volatile
        private var INSTANCE: RehabDatabase? = null

        fun getInstance(context: Context): RehabDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): RehabDatabase {
            LegacyDatabaseMigrator.migrateLegacyDatabaseIfNeeded(context)

            return Room.databaseBuilder(
                context,
                RehabDatabase::class.java,
                DATABASE_NAME
            ).addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    // Enable foreign key constraints in SQLite
                    db.execSQL("PRAGMA foreign_keys = ON;")
                }
            }).build()
        }

        fun resetInstanceForTesting() {
            INSTANCE = null
        }
    }
}
