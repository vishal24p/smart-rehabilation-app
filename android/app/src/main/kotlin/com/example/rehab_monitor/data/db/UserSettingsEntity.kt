package com.example.rehab_monitor.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "user_settings")
data class UserSettingsEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = 1,

    @ColumnInfo(name = "injured_leg")
    val injuredLeg: String? = null,

    @ColumnInfo(name = "wifi_ssid")
    val wifiSsid: String = "REHAB",

    @ColumnInfo(name = "wifi_password")
    val wifiPassword: String = "rehab1234",

    @ColumnInfo(name = "sound_enabled")
    val soundEnabled: Boolean = true,

    @ColumnInfo(name = "scale_confirmation_enabled")
    val scaleConfirmationEnabled: Boolean = true,

    @ColumnInfo(name = "calibration_baseline_json")
    val calibrationBaselineJson: String? = null,

    @ColumnInfo(name = "rep_targets_json")
    val repTargetsJson: String = Converters.DEFAULT_REP_TARGETS_JSON,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun getRepTargets(): Map<String, Int> =
        Converters().toRepTargetsMap(repTargetsJson)

    fun toLegacySettingsMap(): Map<String, Any?> = mapOf(
        "injured_leg" to injuredLeg,
        "heel_zero" to calibrationBaselineJson?.let {
            runCatching { Converters().jsonToMap(it) }.getOrNull()
        },
        "rep_targets" to getRepTargets()
    )

    companion object {
        fun fromLegacySettingsMap(map: Map<String, Any?>): UserSettingsEntity {
            val leg = map["injured_leg"] as? String
            val heelZero = map["heel_zero"]
            val heelZeroJson = when (heelZero) {
                is Map<*, *> -> @Suppress("UNCHECKED_CAST") Converters().mapToJson(heelZero as Map<String, Any?>)
                is String -> heelZero
                else -> null
            }
            val targets = map["rep_targets"]
            val targetsJson = when (targets) {
                is Map<*, *> -> @Suppress("UNCHECKED_CAST") Converters().fromRepTargetsMap(targets as Map<String, Int>)
                is String -> targets
                else -> Converters.DEFAULT_REP_TARGETS_JSON
            }
            return UserSettingsEntity(
                id = 1,
                injuredLeg = leg,
                wifiSsid = (map["wifi_ssid"] as? String) ?: "REHAB",
                wifiPassword = (map["wifi_password"] as? String) ?: "rehab1234",
                soundEnabled = (map["sound_enabled"] as? Boolean) ?: true,
                scaleConfirmationEnabled = (map["scale_confirmation_enabled"] as? Boolean) ?: true,
                calibrationBaselineJson = heelZeroJson,
                repTargetsJson = targetsJson,
                updatedAt = System.currentTimeMillis()
            )
        }
    }
}
