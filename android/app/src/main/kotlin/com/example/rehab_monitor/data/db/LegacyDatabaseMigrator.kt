package com.example.rehab_monitor.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object LegacyDatabaseMigrator {

    fun migrateLegacyDatabaseIfNeeded(context: Context) {
        val targetDbFile = context.getDatabasePath(RehabDatabase.DATABASE_NAME)
        val legacyDbFile = context.getDatabasePath(RehabDatabase.LEGACY_DATABASE_NAME)

        // If target file doesn't exist but legacy file does, copy legacy to target first
        if (!targetDbFile.exists() && legacyDbFile.exists()) {
            copyFile(legacyDbFile, targetDbFile)
        }

        if (targetDbFile.exists()) {
            runCatching {
                SQLiteDatabase.openDatabase(
                    targetDbFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READWRITE
                ).use { db ->
                    if (isLegacySchema(db)) {
                        migrate(db)
                    }
                }
            }
        }
    }

    fun isLegacySchema(db: SQLiteDatabase): Boolean {
        // Legacy if user_version > 1 or has payload column in exercise_references/workout_sessions/app_settings
        val version = db.version
        if (version in 2..4) return true
        if (hasColumn(db, "exercise_references", "payload")) return true
        if (hasColumn(db, "workout_sessions", "payload")) return true
        if (hasColumn(db, "app_settings", "payload")) return true
        return false
    }

    fun migrate(db: SQLiteDatabase) {
        db.beginTransaction()
        try {
            // 1. Rename existing legacy tables if present
            if (hasTable(db, "exercise_references") && hasColumn(db, "exercise_references", "payload")) {
                db.execSQL("ALTER TABLE exercise_references RENAME TO legacy_exercise_references")
            }
            if (hasTable(db, "workout_sessions") && hasColumn(db, "workout_sessions", "payload")) {
                db.execSQL("ALTER TABLE workout_sessions RENAME TO legacy_workout_sessions")
            }
            if (hasTable(db, "app_settings") && hasColumn(db, "app_settings", "payload")) {
                db.execSQL("ALTER TABLE app_settings RENAME TO legacy_app_settings")
            }

            // 2. Create Room v1 schema
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS workout_sessions (
                    id TEXT PRIMARY KEY NOT NULL,
                    started_at INTEGER NOT NULL,
                    ended_at INTEGER,
                    exercise_id TEXT NOT NULL,
                    rep_count INTEGER NOT NULL,
                    target_reps INTEGER NOT NULL,
                    target_angle REAL,
                    hold_seconds REAL,
                    peak_rom REAL,
                    status TEXT NOT NULL,
                    notes TEXT
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_workout_sessions_started_at ON workout_sessions(started_at)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_workout_sessions_status ON workout_sessions(status)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS workout_attempts (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    session_id TEXT NOT NULL,
                    attempt_number INTEGER NOT NULL,
                    rep_number INTEGER NOT NULL,
                    rom_achieved REAL,
                    target_met INTEGER NOT NULL,
                    hold_duration_ms INTEGER NOT NULL,
                    notes TEXT,
                    FOREIGN KEY(session_id) REFERENCES workout_sessions(id) ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_workout_attempts_session_id ON workout_attempts(session_id)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS exercise_references (
                    exercise_id TEXT PRIMARY KEY NOT NULL,
                    target_angle REAL NOT NULL,
                    min_rom REAL NOT NULL,
                    max_rom REAL NOT NULL,
                    hold_time_seconds REAL NOT NULL,
                    target_reps INTEGER NOT NULL,
                    trajectory_json TEXT,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS user_settings (
                    id INTEGER PRIMARY KEY NOT NULL,
                    injured_leg TEXT,
                    wifi_ssid TEXT NOT NULL,
                    wifi_password TEXT NOT NULL,
                    sound_enabled INTEGER NOT NULL,
                    scale_confirmation_enabled INTEGER NOT NULL,
                    calibration_baseline_json TEXT,
                    rep_targets_json TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )

            // 3. Unpack and migrate legacy_exercise_references
            if (hasTable(db, "legacy_exercise_references")) {
                db.rawQuery("SELECT exercise_id, payload FROM legacy_exercise_references", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        val exId = cursor.getString(0)
                        val payloadStr = cursor.getString(1)
                        runCatching {
                            val json = JSONObject(payloadStr)
                            val peak = json.optDouble("reference_peak_deg", 90.0)
                            val bend = json.optDouble("bend_threshold_deg", 45.0)
                            val recordedAt = json.optString("recorded_at", Converters.currentIsoUtc())
                            val hold = json.optDouble("hold_duration_s", 3.0)
                            val updatedMillis = Converters.isoToEpochMillis(recordedAt)
                            val cv = ContentValues().apply {
                                put("exercise_id", exId)
                                put("target_angle", peak)
                                put("min_rom", bend)
                                put("max_rom", peak)
                                put("hold_time_seconds", hold)
                                put("target_reps", 10)
                                put("trajectory_json", payloadStr)
                                put("updated_at", updatedMillis)
                            }
                            db.insertWithOnConflict("exercise_references", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                        }
                    }
                }
                db.execSQL("DROP TABLE IF EXISTS legacy_exercise_references")
            }

            // 4. Unpack and migrate legacy_workout_sessions
            if (hasTable(db, "legacy_workout_sessions")) {
                db.rawQuery("SELECT id, payload FROM legacy_workout_sessions", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        val sessId = cursor.getString(0)
                        val payloadStr = cursor.getString(1)
                        runCatching {
                            val json = JSONObject(payloadStr)
                            val startedAtStr = json.optString("started_at", Converters.currentIsoUtc())
                            val endedAtStr = if (json.has("ended_at") && !json.isNull("ended_at")) json.getString("ended_at") else null
                            val status = json.optString("status", if (endedAtStr != null) "ended" else "active")
                            val startedAtMillis = Converters.isoToEpochMillis(startedAtStr)
                            val endedAtMillis = endedAtStr?.let { Converters.isoToEpochMillis(it) }

                            val exercisesArray = json.optJSONArray("exercises") ?: JSONArray()
                            var totalReps = 0
                            var targetReps = 10
                            var peakRom: Double? = null
                            var targetAngle: Double? = null
                            var holdSeconds: Double? = null
                            var primaryExerciseId = "squat"

                            if (exercisesArray.length() > 0) {
                                val firstEx = exercisesArray.getJSONObject(0)
                                primaryExerciseId = firstEx.optString("exercise_id", "squat")
                                val resultObj = firstEx.optJSONObject("result")
                                if (resultObj != null) {
                                    targetReps = resultObj.optInt("rep_target", 10)
                                    if (resultObj.has("reference_peak_deg") && !resultObj.isNull("reference_peak_deg")) {
                                        targetAngle = resultObj.getDouble("reference_peak_deg")
                                    }
                                    if (resultObj.has("active_s")) {
                                        holdSeconds = resultObj.getDouble("active_s")
                                    }
                                }
                            }

                            for (i in 0 until exercisesArray.length()) {
                                val exObj = exercisesArray.getJSONObject(i)
                                val resObj = exObj.optJSONObject("result")
                                if (resObj != null) {
                                    totalReps += resObj.optInt("repetitions", 0)
                                    if (resObj.has("latest_peak_deg") && !resObj.isNull("latest_peak_deg")) {
                                        val p = resObj.getDouble("latest_peak_deg")
                                        peakRom = maxOf(peakRom ?: p, p)
                                    }
                                }
                            }

                            val sessCv = ContentValues().apply {
                                put("id", sessId)
                                put("started_at", startedAtMillis)
                                if (endedAtMillis != null) put("ended_at", endedAtMillis) else putNull("ended_at")
                                put("exercise_id", primaryExerciseId)
                                put("rep_count", totalReps)
                                put("target_reps", targetReps)
                                if (targetAngle != null) put("target_angle", targetAngle) else putNull("target_angle")
                                if (holdSeconds != null) put("hold_seconds", holdSeconds) else putNull("hold_seconds")
                                if (peakRom != null) put("peak_rom", peakRom) else putNull("peak_rom")
                                put("status", status)
                                putNull("notes")
                            }
                            db.insertWithOnConflict("workout_sessions", null, sessCv, SQLiteDatabase.CONFLICT_REPLACE)

                            for (i in 0 until exercisesArray.length()) {
                                val exObj = exercisesArray.getJSONObject(i)
                                val resObj = exObj.optJSONObject("result")
                                val reps = resObj?.optInt("repetitions", 0) ?: 0
                                val outcome = resObj?.optString("outcome", "interrupted") ?: "interrupted"
                                val latestPeak = if (resObj != null && resObj.has("latest_peak_deg") && !resObj.isNull("latest_peak_deg")) resObj.getDouble("latest_peak_deg") else null
                                val activeS = resObj?.optDouble("active_s", 0.0) ?: 0.0
                                val targetMet = outcome == "target_reached"

                                val attemptCv = ContentValues().apply {
                                    put("session_id", sessId)
                                    put("attempt_number", i + 1)
                                    put("rep_number", reps)
                                    if (latestPeak != null) put("rom_achieved", latestPeak) else putNull("rom_achieved")
                                    put("target_met", if (targetMet) 1 else 0)
                                    put("hold_duration_ms", (activeS * 1000.0).toLong())
                                    put("notes", exObj.toString())
                                }
                                db.insert("workout_attempts", null, attemptCv)
                            }
                        }
                    }
                }
                db.execSQL("DROP TABLE IF EXISTS legacy_workout_sessions")
            }

            // 5. Unpack and migrate legacy_app_settings
            if (hasTable(db, "legacy_app_settings")) {
                db.rawQuery("SELECT id, payload FROM legacy_app_settings", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val payloadStr = cursor.getString(1)
                        runCatching {
                            val json = JSONObject(payloadStr)
                            val leg = if (json.has("injured_leg") && !json.isNull("injured_leg")) json.getString("injured_leg") else null
                            val heelZero = if (json.has("heel_zero") && !json.isNull("heel_zero")) json.getJSONObject("heel_zero").toString() else null
                            val repTargets = if (json.has("rep_targets")) json.getJSONObject("rep_targets").toString() else Converters.DEFAULT_REP_TARGETS_JSON
                            val settingsCv = ContentValues().apply {
                                put("id", 1)
                                if (leg != null) put("injured_leg", leg) else putNull("injured_leg")
                                put("wifi_ssid", "REHAB")
                                put("wifi_password", "rehab1234")
                                put("sound_enabled", 1)
                                put("scale_confirmation_enabled", 1)
                                if (heelZero != null) put("calibration_baseline_json", heelZero) else putNull("calibration_baseline_json")
                                put("rep_targets_json", repTargets)
                                put("updated_at", System.currentTimeMillis())
                            }
                            db.insertWithOnConflict("user_settings", null, settingsCv, SQLiteDatabase.CONFLICT_REPLACE)
                        }
                    }
                }
                db.execSQL("DROP TABLE IF EXISTS legacy_app_settings")
            }

            db.version = 1
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun hasTable(db: SQLiteDatabase, tableName: String): Boolean {
        return db.rawQuery(
            "SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(tableName)
        ).use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) > 0
        }
    }

    fun hasColumn(db: SQLiteDatabase, tableName: String, columnName: String): Boolean {
        if (!hasTable(db, tableName)) return false
        return db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == columnName) {
                    return@use true
                }
            }
            false
        }
    }

    private fun copyFile(source: File, dest: File) {
        dest.parentFile?.mkdirs()
        FileInputStream(source).use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output)
            }
        }
    }
}
