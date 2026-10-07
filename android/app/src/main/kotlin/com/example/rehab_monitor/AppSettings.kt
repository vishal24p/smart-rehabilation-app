package com.example.rehab_monitor

import java.util.Collections

fun validateHeelZero(value: Map<String, Any?>): Map<String, Any?> {
    val validated = AppSettingsPayload.validateHeelZero(value)
    return Collections.unmodifiableMap(validated.mapValues { (key, item) ->
        if (key == "left" || key == "right") Collections.unmodifiableMap(jsonMap(item)) else item
    })
}

data class AppSettings(val injuredLeg: String? = null, val heelZero: Map<String, Any?>? = null,
    val repTargets: Map<String, Int> = mapOf("squat" to 10, "sit_to_stand" to 10)) {
    fun toJson(): Map<String, Any?> = mapOf("injured_leg" to injuredLeg, "heel_zero" to heelZero, "rep_targets" to repTargets)
    companion object {
        fun fromJson(value: Map<String, Any?>): AppSettings {
            val validated = AppSettingsPayload.validate(value)
            val targets = jsonMap(validated["rep_targets"]).mapValues { (it.value as Number).toInt() }
            return AppSettings(validated["injured_leg"] as String?, validated["heel_zero"]?.let { validateHeelZero(jsonMap(it)) },
                Collections.unmodifiableMap(targets))
        }
    }
}
