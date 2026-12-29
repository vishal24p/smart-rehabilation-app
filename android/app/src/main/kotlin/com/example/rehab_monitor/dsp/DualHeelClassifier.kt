package com.example.rehab_monitor.dsp

import kotlin.math.*

class DualHeelClassifier {

    companion object {
        const val HEEL_S = 2.0
        const val HEEL_COUNT = 30
        const val HEEL_ZERO_COUNT = 40
        const val HEEL_ZERO_MAX_MAD = 12.0
        const val HEEL_ZERO_ADC_MAX = 1023
        const val HEEL_SIGNAL_TAU_S = 0.15
        const val CONTACT_DWELL_S = 0.100
    }

    data class Baseline(val center: Double, val mad: Double)
    data class Thresholds(val on: Double, val off: Double, val direction: Int)
    data class SignalConfig(val baseline: Double, val direction: Int, val deadband: Double)

    var heelContact: Boolean? = null
    var leftHeelContact: Boolean? = null
    var heelSaturated: Boolean = false
    var leftHeelSaturated: Boolean = false

    var heelBaseline: Baseline? = null
    var leftHeelBaseline: Baseline? = null

    var heelThresholds: Thresholds? = null
    var leftHeelThresholds: Thresholds? = null

    private var contactCandidate: Boolean? = null
    private var contactSince: Long? = null
    private var leftContactCandidate: Boolean? = null
    private var leftContactSince: Long? = null

    val heelSignals = mutableMapOf<String, SignalConfig>()
    var heelFiltered: DoubleArray? = null
    var heelZero: Map<String, Any?>? = null
    var heelAdcMax: Int = 4095

    var heelShareRight: Double? = null
    var heelShareLeft: Double? = null
    var heelShareReason: String? = "Capture unloaded and loaded heels first"

    fun resetLeftHeel() {
        leftHeelBaseline = null
        leftHeelThresholds = null
        leftHeelContact = null
        leftContactCandidate = null
        leftContactSince = null
        leftHeelSaturated = false
    }

    fun resetAll() {
        heelBaseline = null
        heelThresholds = null
        heelContact = null
        contactCandidate = null
        contactSince = null
        resetLeftHeel()
        heelSignals.clear()
        heelFiltered = null
        heelZero = null
        heelShareRight = null
        heelShareLeft = null
        heelShareReason = if (heelAdcMax == HEEL_ZERO_ADC_MAX) "Capture unloaded heels first" else "Capture unloaded and loaded heels first"
    }

    fun heelIsSaturated(side: String, reading: Int?): Boolean {
        if (heelAdcMax == HEEL_ZERO_ADC_MAX && reading != null && reading >= heelAdcMax) {
            return true
        }
        if (reading != 0 && reading != 4095) {
            return false
        }
        val calibration = heelSignals[side]
        return calibration == null || reading.toDouble() != calibration.baseline
    }

    fun updateContact(fsr: Int, t: Long, isLeft: Boolean) {
        val thresholds = (if (isLeft) leftHeelThresholds else heelThresholds) ?: return
        val currentContact = if (isLeft) leftHeelContact else heelContact
        var candidate = currentContact

        if ((fsr - thresholds.on) * thresholds.direction >= 0) {
            candidate = true
        } else if ((fsr - thresholds.off) * thresholds.direction <= 0) {
            candidate = false
        }

        var previous = if (isLeft) leftContactCandidate else contactCandidate
        var since = if (isLeft) leftContactSince else contactSince

        if (candidate == null || candidate == currentContact) {
            previous = null
            since = null
        } else if (candidate != previous) {
            previous = candidate
            since = t
        } else if (since != null && (t - since) / 1e6 >= CONTACT_DWELL_S) {
            if (isLeft) {
                leftHeelContact = candidate
            } else {
                heelContact = candidate
            }
            previous = null
            since = null
        }

        if (isLeft) {
            leftContactCandidate = previous
            leftContactSince = since
        } else {
            contactCandidate = previous
            contactSince = since
        }
    }

    fun calculateShares(right: Int, left: Int?, dt: Double) {
        heelShareRight = null
        heelShareLeft = null

        if (left == null) {
            heelFiltered = null
            heelShareReason = "Left heel reading unavailable"
            return
        }

        if (heelSaturated || leftHeelSaturated) {
            heelFiltered = null
            heelShareReason = "Heel ADC saturated"
            return
        }

        if (!heelSignals.containsKey("right") || !heelSignals.containsKey("left")) {
            heelFiltered = null
            heelShareReason = if (heelAdcMax == HEEL_ZERO_ADC_MAX) {
                "Capture unloaded heels first"
            } else {
                "Capture unloaded and loaded heels first"
            }
            return
        }

        val rightSig = heelSignals["right"]!!
        val leftSig = heelSignals["left"]!!

        val rawRight = max(0.0, (right.toDouble() - rightSig.baseline) * rightSig.direction)
        val rawLeft = max(0.0, (left.toDouble() - leftSig.baseline) * leftSig.direction)

        var sigRight = if (heelZero != null || rawRight > rightSig.deadband) rawRight else 0.0
        var sigLeft = if (heelZero != null || rawLeft > leftSig.deadband) rawLeft else 0.0

        if (heelZero != null) {
            if ((sigRight + sigLeft) <= (rightSig.deadband + leftSig.deadband)) {
                heelFiltered = null
                heelShareReason = "No load detected"
                return
            }

            val filtered = heelFiltered
            if (filtered != null && dt > 0) {
                val alpha = 1.0 - exp(-dt / HEEL_SIGNAL_TAU_S)
                sigRight = filtered[0] + alpha * (sigRight - filtered[0])
                sigLeft = filtered[1] + alpha * (sigLeft - filtered[1])
            }
            heelFiltered = doubleArrayOf(sigRight, sigLeft)
        }

        val total = sigRight + sigLeft
        if (total > 0.0) {
            val shareR = 100.0 * sigRight / total
            heelShareRight = shareR
            heelShareLeft = 100.0 - shareR
            heelShareReason = null
        } else {
            heelShareReason = "No load detected"
        }
    }

    fun applyZero(payload: Map<String, Any?>) {
        heelZero = payload
        heelAdcMax = HEEL_ZERO_ADC_MAX
        heelFiltered = null

        val leftMap = payload["left"] as Map<*, *>
        val rightMap = payload["right"] as Map<*, *>

        heelSignals["left"] = SignalConfig(
            (leftMap["baseline"] as Number).toDouble(),
            1,
            (leftMap["deadband"] as Number).toDouble()
        )
        heelSignals["right"] = SignalConfig(
            (rightMap["baseline"] as Number).toDouble(),
            1,
            (rightMap["deadband"] as Number).toDouble()
        )

        heelThresholds = null
        leftHeelThresholds = null
        heelContact = null
        leftHeelContact = null
        heelSaturated = false
        leftHeelSaturated = false
        heelShareRight = null
        heelShareLeft = null
        heelShareReason = "No load detected"
    }

    fun validateZero(payload: Map<*, *>?): Map<String, Any?> {
        if (payload == null) throw IllegalArgumentException("Invalid unloaded heel calibration.")
        val keys = payload.keys.map { it.toString() }.toSet()
        if (keys != setOf("version", "adc_max", "left", "right")) {
            throw IllegalArgumentException("Invalid unloaded heel calibration.")
        }
        val version = payload["version"]
        if (version !is Int || version != 1) {
            throw IllegalArgumentException("Invalid unloaded heel calibration.")
        }
        val adcMax = payload["adc_max"]
        if (adcMax !is Int || adcMax != HEEL_ZERO_ADC_MAX) {
            throw IllegalArgumentException("Invalid unloaded heel calibration.")
        }

        val result = mutableMapOf<String, Any?>("version" to 1, "adc_max" to HEEL_ZERO_ADC_MAX)

        for (side in listOf("left", "right")) {
            val values = payload[side]
            if (values !is Map<*, *>) throw IllegalArgumentException("Invalid unloaded heel calibration.")
            val sideKeys = values.keys.map { it.toString() }.toSet()
            if (sideKeys != setOf("baseline", "deadband")) {
                throw IllegalArgumentException("Invalid unloaded heel calibration.")
            }
            val baseline = values["baseline"]
            val deadband = values["deadband"]
            if (baseline !is Number || deadband !is Number) {
                throw IllegalArgumentException("Invalid unloaded heel calibration.")
            }
            val b = baseline.toDouble()
            val d = deadband.toDouble()
            if (!b.isFinite() || !d.isFinite() || b < 0.0 || b > (HEEL_ZERO_ADC_MAX - 1) || d < 5.0 || d > HEEL_ZERO_ADC_MAX) {
                throw IllegalArgumentException("Invalid unloaded heel calibration.")
            }
            result[side] = mapOf("baseline" to b, "deadband" to d)
        }
        return result
    }
}
