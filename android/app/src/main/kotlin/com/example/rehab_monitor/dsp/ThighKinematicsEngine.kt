package com.example.rehab_monitor.dsp

import kotlin.math.*

class ThighKinematicsEngine {

    companion object {
        const val STANDING_S = 3.0
        const val STANDING_COUNT = 60
        const val MAX_GAP_S = 0.250
        const val SENSOR_WAIT_S = 10.0
        const val ZERO_ACCEL_NOISE_G = 0.06
        const val ZERO_GYRO_NOISE_DPS = 6.0
        const val ZERO_GRAVITY_MIN_G = 0.70
        const val ZERO_GRAVITY_MAX_G = 1.40
        const val GRAVITY_MIN_G = 0.85
        const val GRAVITY_MAX_G = 1.15
        const val FILTER_TAU_S = 0.5
        const val TRIAL_RETURN_DEG = 10.0
        const val ACCEL_DIVISOR = 16384.0
        const val GYRO_DIVISOR = 131.0

        val THIGH_ACTIONS = setOf(
            "thigh_reference_begin", "thigh_reference_finish",
            "thigh_session_begin", "thigh_session_end", "thigh_cancel"
        )
    }

    var state: String = "idle"
    var exerciseId: String? = null
    var reason: String? = null
    var zeroProgress: Double = 0.0
    var referencePeak: Double? = null
    var recordedPeak: Double? = null
    var latestPeak: Double? = null
    var lastCompletedCyclePeak: Double? = null
    var tilt: Double? = null
    var repetitions: Int = 0
    var repTarget: Int? = null
    var activeStart: Long? = null
    var result: Map<String, Any?>? = null
    var reference: Map<String, Any?>? = null
    var lastT: Long? = null
    val capture = mutableListOf<Triple<Long, List<Double>, List<Double>>>()
    var gravity: List<Double>? = null
    var zeroGravity: List<Double>? = null
    var bias: List<Double>? = null
    var recording: Boolean = false
    var cycleArmed: Boolean = false
    var waitingForSensor: Boolean = false
    var departure: Long? = null
    var cyclePeak: Double = 0.0

    fun clearCycle() {
        departure = null
        cyclePeak = 0.0
    }

    fun uprightBand(): Double = TRIAL_RETURN_DEG

    fun atReferenceDepth(): Boolean {
        val ref = referencePeak ?: return false
        return DspMath.displayTenths(cyclePeak) >= DspMath.displayTenths(ref)
    }

    fun snapshot(): Map<String, Any?> {
        val phase = when {
            tilt == null -> "waiting"
            !cycleArmed -> "return_to_start"
            departure == null -> "standing"
            else -> if (atReferenceDepth()) "depth_reached" else "moving"
        }
        val diff = if (latestPeak == null || referencePeak == null) null else latestPeak!! - referencePeak!!

        return mapOf(
            "state" to state,
            "exercise_id" to exerciseId,
            "reason" to reason,
            "rep_phase" to phase,
            "cycle_peak_deg" to cyclePeak,
            "last_completed_cycle_peak_deg" to lastCompletedCyclePeak,
            "upright_band_deg" to uprightBand(),
            "zero_progress" to zeroProgress,
            "tilt_deg" to tilt,
            "reference_peak_deg" to referencePeak,
            "recorded_peak_deg" to recordedPeak,
            "latest_peak_deg" to latestPeak,
            "difference_deg" to diff,
            "repetitions" to repetitions,
            "result" to result?.let { LinkedHashMap(it) }
        )
    }

    private fun finish(outcome: String) {
        if (result == null && activeStart != null) {
            val diff = if (latestPeak == null || referencePeak == null) null else latestPeak!! - referencePeak!!
            result = mapOf(
                "repetitions" to repetitions,
                "rep_target" to repTarget,
                "active_s" to max(0.0, ((lastT ?: activeStart!!) - activeStart!!) / 1e6),
                "latest_peak_deg" to latestPeak,
                "reference_peak_deg" to referencePeak,
                "difference_deg" to diff,
                "outcome" to outcome
            )
        }
        clearCycle()
    }

    private fun error(errReason: String): Map<String, Any?> {
        reason = errReason
        return snapshot()
    }

    fun command(action: String, config: Map<*, *>? = null): Map<String, Any?> {
        when (action) {
            "thigh_reference_begin", "thigh_session_begin" -> {
                if (state == "active") {
                    return error("End the thigh session before starting another capture.")
                }
                if (config == null || config["exercise_id"] !in listOf("squat", "sit_to_stand")) {
                    return error("Choose Squat or Sit-to-stand.")
                }
                var ref: Map<String, Any?>? = null
                if (action == "thigh_session_begin") {
                    val rawRef = config["reference"]
                    if (rawRef !is Map<*, *> || !validReference(rawRef, config["exercise_id"] as String)) {
                        return error("Load a valid saved thigh reference for this exercise first.")
                    }
                    if (config.containsKey("rep_target")) {
                        val target = config["rep_target"]
                        if (target !is Int || target !in 1..1000) {
                            return error("Choose a whole-number rep target from 1 to 1000.")
                        }
                    }
                    @Suppress("UNCHECKED_CAST")
                    ref = rawRef as Map<String, Any?>
                }
                exerciseId = config["exercise_id"] as String
                reference = ref?.let { LinkedHashMap(it) }
                referencePeak = (ref?.get("reference_peak_deg") as? Number)?.toDouble()
                recordedPeak = null
                latestPeak = null
                tilt = null
                lastCompletedCyclePeak = null
                repetitions = 0
                zeroProgress = 0.0
                repTarget = if (action == "thigh_session_begin") (config["rep_target"] as? Number)?.toInt() else null
                activeStart = null
                result = null
                capture.clear()
                gravity = null
                zeroGravity = null
                bias = null
                lastT = null
                recording = action == "thigh_reference_begin"
                cycleArmed = false
                waitingForSensor = false
                clearCycle()
                state = "zeroing"
            }
            "thigh_reference_finish" -> {
                if (state != "recording" || recordedPeak == null) {
                    return error("Complete one bend and return standing first.")
                }
                state = "reference_ready"
            }
            "thigh_session_end" -> {
                if (state != "active") {
                    return error("Start a thigh session before ending it.")
                }
                finish("ended_early")
                state = "ended"
            }
            "thigh_cancel" -> {
                if (state == "active") {
                    finish("ended_early")
                    state = "ended"
                } else {
                    resetAll()
                }
            }
            else -> return error("Choose a supported thigh action.")
        }
        reason = null
        return snapshot()
    }

    private fun resetAll() {
        state = "idle"
        exerciseId = null
        reason = null
        zeroProgress = 0.0
        referencePeak = null
        recordedPeak = null
        latestPeak = null
        lastCompletedCyclePeak = null
        tilt = null
        repetitions = 0
        repTarget = null
        activeStart = null
        result = null
        reference = null
        lastT = null
        capture.clear()
        gravity = null
        zeroGravity = null
        bias = null
        recording = false
        cycleArmed = false
        waitingForSensor = false
        clearCycle()
    }

    fun validReference(reference: Map<*, *>, exerciseId: String): Boolean {
        if (reference["exercise_id"] != exerciseId ||
            reference["measurement_version"] != "thigh_tilt_v1" ||
            reference["placement"] != "front_thigh" ||
            reference["recorded_at"] !is String ||
            (reference["recorded_at"] as String).isEmpty()
        ) {
            return false
        }
        val peakVal = reference["reference_peak_deg"]
        val bendVal = reference["bend_threshold_deg"]
        val uprightVal = reference["upright_band_deg"]
        if (peakVal !is Number || bendVal !is Number || uprightVal !is Number) return false
        val peak = peakVal.toDouble()
        val bend = bendVal.toDouble()
        val upright = uprightVal.toDouble()
        if (!peak.isFinite() || !bend.isFinite() || !upright.isFinite()) return false
        return 0 < upright && upright < bend && bend <= peak && peak <= 180
    }

    fun interrupt(interruptReason: String): Map<String, Any?> {
        if (state == "active") {
            finish("interrupted")
        }
        if (state != "idle") {
            state = "interrupted"
            reason = interruptReason
        }
        capture.clear()
        tilt = null
        recordedPeak = null
        gravity = null
        zeroGravity = null
        bias = null
        lastT = null
        zeroProgress = 0.0
        cycleArmed = false
        waitingForSensor = false
        clearCycle()
        return snapshot()
    }

    fun process(sample: Map<String, Any?>): Map<String, Any?> {
        if (state !in listOf("zeroing", "recording", "active")) {
            return snapshot()
        }
        val t = (sample["time_us"] as Number).toLong()
        if (t == lastT) {
            return snapshot()
        }
        val dt = if (lastT == null) 0.0 else (t - lastT!!) / 1e6
        if (dt < 0.0) {
            return interrupt("Thigh timestamp reset ($lastT to $t us); set session zero again.")
        }
        if (dt >= SENSOR_WAIT_S) {
            val formattedDt = String.format(java.util.Locale.US, "%.1f", dt)
            return interrupt("Thigh readings unavailable for $formattedDt seconds; check the sensor and retry.")
        }

        val keepCycle = departure != null && (recording || atReferenceDepth())
        val accelRaw = sample["thigh_accel"] as? List<*>
        val gyroRaw = sample["thigh_gyro"] as? List<*>

        if (accelRaw == null || gyroRaw == null) {
            if (lastT == null) lastT = t
            waitingForSensor = true
            capture.clear()
            tilt = null
            if (!keepCycle) {
                clearCycle()
                cycleArmed = false
            }
            if (state == "zeroing") {
                zeroProgress = 0.0
            }
            return error("Thigh IMU readings unavailable. Waiting up to 10 seconds for fresh readings.")
        }

        val resumed = waitingForSensor || dt > MAX_GAP_S
        if (resumed) {
            capture.clear()
            tilt = null
            if (!keepCycle) {
                clearCycle()
                cycleArmed = false
            }
            if (state == "zeroing") {
                zeroProgress = 0.0
                reason = "Stand still to continue."
            }
        }

        if (accelRaw.size != 3 || gyroRaw.size != 3 ||
            accelRaw.any { it !is Number || !it.toDouble().isFinite() } ||
            gyroRaw.any { it !is Number || !it.toDouble().isFinite() }
        ) {
            return interrupt("Invalid thigh IMU readings; set session zero again.")
        }

        val scaled = sample["scaled"] as? Boolean ?: false
        val accel = accelRaw.map { (it as Number).toDouble() / (if (scaled) 1.0 else ACCEL_DIVISOR) }
        val gyro = gyroRaw.map { (it as Number).toDouble() / (if (scaled) 1.0 else GYRO_DIVISOR) }

        if (accel.any { it < -32768.0 / ACCEL_DIVISOR || it > 32767.0 / ACCEL_DIVISOR } ||
            gyro.any { it < -32768.0 / GYRO_DIVISOR || it > 32767.0 / GYRO_DIVISOR }
        ) {
            return interrupt("Thigh IMU readings outside configured ranges; check the wearable.")
        }

        val accelClipped = accel.any { it <= -32768.0 / ACCEL_DIVISOR || it >= 32767.0 / ACCEL_DIVISOR }
        val gyroClipped = gyro.any { it <= -32768.0 / GYRO_DIVISOR || it >= 32767.0 / GYRO_DIVISOR }

        if (gyroClipped || (accelClipped && state == "zeroing")) {
            return interrupt("Thigh IMU clipped; check the wearable and set session zero again.")
        }

        val magnitude = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
        val gravityValid = !accelClipped && magnitude in GRAVITY_MIN_G..GRAVITY_MAX_G

        if (resumed && state != "zeroing" && (accelClipped || magnitude <= 1e-12)) {
            waitingForSensor = true
            return error("Waiting for a valid thigh acceleration reading.")
        }

        lastT = t
        waitingForSensor = false
        reason = if (accelClipped) "Thigh acceleration clipped; using gyro estimate." else null

        if (state == "zeroing") {
            return zero(accel, gyro, magnitude in ZERO_GRAVITY_MIN_G..ZERO_GRAVITY_MAX_G, t)
        }

        if (resumed) {
            gravity = DspMath.unitVector(accel)
        } else {
            val corrected = List(3) { gyro[it] - bias!![it] }
            gravity = DspMath.rotateGravity(gravity!!, corrected, dt)
        }

        if (gravityValid && !resumed) {
            val measured = DspMath.unitVector(accel)
            val weight = 1.0 - exp(-dt / FILTER_TAU_S)
            val blended = List(3) { (1.0 - weight) * gravity!![it] + weight * measured[it] }
            if (blended[0] * blended[0] + blended[1] * blended[1] + blended[2] * blended[2] > 1e-12) {
                gravity = DspMath.unitVector(blended)
            }
        }

        val dot = DspMath.dotProduct(gravity!!, zeroGravity!!)
        tilt = Math.toDegrees(acos(DspMath.clamp(dot, -1.0, 1.0)))

        val band = uprightBand()
        if (!cycleArmed) {
            cycleArmed = tilt!! <= band
        } else {
            cycle(t)
        }

        return snapshot()
    }

    private fun zero(accel: List<Double>, gyro: List<Double>, gravityValid: Boolean, t: Long): Map<String, Any?> {
        if (!gravityValid) {
            capture.clear()
            zeroProgress = 0.0
            return error("Stand still while setting session zero.")
        }
        capture.add(Triple(t, accel, gyro))

        for (axis in 0..2) {
            val accelVals = capture.map { it.second[axis] }
            val gyroVals = capture.map { it.third[axis] }
            if (DspMath.pstdev(accelVals) > ZERO_ACCEL_NOISE_G || DspMath.pstdev(gyroVals) > ZERO_GYRO_NOISE_DPS) {
                capture.clear()
                capture.add(Triple(t, accel, gyro))
                zeroProgress = 0.0
                return error("Movement detected; stand still to restart session zero.")
            }
        }

        val elapsed = (t - capture[0].first) / 1e6
        zeroProgress = minOf(1.0, elapsed / STANDING_S, capture.size.toDouble() / STANDING_COUNT)

        if (zeroProgress < 1.0) {
            return snapshot()
        }

        bias = List(3) { axis -> DspMath.mean(capture.map { it.third[axis] }) }
        zeroGravity = DspMath.unitVector(List(3) { axis -> DspMath.mean(capture.map { it.second[axis] }) })
        gravity = zeroGravity!!.toList()
        tilt = 0.0
        cycleArmed = true
        capture.clear()
        state = if (recording) "recording" else "active"
        reason = null
        if (!recording) {
            activeStart = t
        }
        return snapshot()
    }

    fun cycle(t: Long) {
        if (recording && recordedPeak != null) return
        val currentTilt = tilt ?: return
        val band = uprightBand()

        if (departure == null) {
            if (currentTilt > band) {
                departure = t
                cyclePeak = currentTilt
            }
            return
        }

        cyclePeak = max(cyclePeak, currentTilt)

        if (currentTilt <= band) {
            lastCompletedCyclePeak = cyclePeak
            if (recording) {
                recordedPeak = cyclePeak
            } else if (atReferenceDepth()) {
                latestPeak = cyclePeak
                repetitions += 1
                if (repTarget != null && repetitions >= repTarget!!) {
                    finish("target_reached")
                    state = "ended"
                }
            }
            clearCycle()
        }
    }
}
