package com.example.rehab_monitor.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UserSettingsDao {

    @Query("SELECT * FROM user_settings WHERE id = 1")
    fun observeSettings(): Flow<UserSettingsEntity?>

    @Query("SELECT * FROM user_settings WHERE id = 1")
    fun getSettings(): UserSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertSettings(settings: UserSettingsEntity)

    @Query("UPDATE user_settings SET injured_leg = :injuredLeg, updated_at = :updatedAt WHERE id = 1")
    fun updateInjuredLeg(injuredLeg: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE user_settings SET rep_targets_json = :targetsJson, updated_at = :updatedAt WHERE id = 1")
    fun updateRepTargets(targetsJson: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE user_settings SET calibration_baseline_json = :baselineJson, updated_at = :updatedAt WHERE id = 1")
    fun updateCalibrationBaseline(baselineJson: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM user_settings")
    fun deleteAllSettings(): Int
}
