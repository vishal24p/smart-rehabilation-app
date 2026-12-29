package com.example.rehab_monitor.dsp

import android.content.Context
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.RehabProcessing
import com.example.rehab_monitor.WearableStream
import java.util.Locale
import kotlin.math.*

class RehabSessionEngine(
    val scaleConfirmed: Boolean = false,
    val context: Context? = null,
    val onTrace: ((String, Boolean) -> Unit)? = null
) : RehabProcessing.Processor {

    companion object {
        const val STANDING_S = 3.0
        const val STANDING_COUNT = 60
        const val HEEL_S = 2.0
        const val HEEL_COUNT = 30
        const val HEEL_ZERO_COUNT = 40
        const val HEEL_ZERO_MAX_MAD = 12.0
        const val HEEL_ZERO_ADC_MAX = 1023
        const val MAX_GAP_S = 0.250
        const val TRIAL_MIN_DEG = 30.0
        const val TRIAL_RETURN_DEG = 10.0
        const val TRIAL_DIFFERENCE = 0.20
        const val BEND_FRACTION = 0.60
        const val UPRIGHT_FRACTION = 0.15
        const val HOLD_S = 0.250
        const val MIN_CYCLE_S = 1.0
        const val ACCEL_DIVISOR = 16384.0
        const val GYRO_DIVISOR = 131.0
    }

    var thigh = ThighKinematicsEngine()
    var gait = GaitSessionEngine()
    val knee = KneeKinematicsEngine()
    val heel = DualHeelClassifier()

    var parser: SensorParser? = null

    var state: String = "setup"
    var reason: String? = null
    var progress: Double = 0.0
    var config: Map<String, Any?>? = null
    var summary: Map<String, Any?>? = null
    var lastT: Long? = null
    var motionAvailable: Boolean? = null
    var motionUnavailableReason: String? = null

    var captureHeelList = mutableListOf<Triple<Long, Int, Int?>>()
    var captureStandingList = mutableListOf<Pair<Long, List<Pair<List<Double>, List<Double>>>>>()

    var motionReady: Boolean = false
    val trials = mutableListOf<Double>()
    var trialPeak: Double = 0.0
    var trialReturn: Long? = null
    var trialArmed: Boolean = false
    var trialUprightSince: Long? = null

    var bendThreshold: Double? = null
    var uprightBand: Double? = null

    var sessionStart: Long? = null
    val cycleTimes = mutableListOf<Double>()
    var angleMin: Double? = null
    var angleMax: Double? = null

    var armed: Boolean = false
    var departure: Long? = null
    var bendSince: Long? = null
    var returnSince: Long? = null
    var bendConfirmed: Boolean = false

    val angle: Double? get() = knee.angle

    fun clearCycle() {
        armed = false
        departure = null
        bendSince = null
        returnSince = null
        bendConfirmed = false
    }

    private fun error(errReason: String): Map<String, Any?> {
        reason = errReason
        return snapshotMap()
    }

    fun setupConfirmed(): Boolean {
        val cfg = config ?: return false
        return cfg["ranges_confirmed"] == true && cfg["mounting_confirmed"] == true
    }

    fun invalidateMotion() {
        knee.reset()
        motionReady = false
        captureStandingList.clear()
        trials.clear()
        trialArmed = false
        trialUprightSince = null
        progress = 0.0
        clearCycle()
    }

    private fun freeze(interrupted: Boolean) {
        val activeSec = if (lastT != null && sessionStart != null) max(0.0, (lastT!! - sessionStart!!) / 1e6) else 0.0
        summary = mapOf(
            "cycles" to cycleTimes.size,
            "rom_deg" to rom(),
            "active_s" to activeSec,
            "cycle_times_s" to cycleTimes.toList(),
            "interrupted" to interrupted
        )
    }

    private fun rom(): Double? {
        val aMin = angleMin ?: return null
        val aMax = angleMax ?: return null
        return aMax - aMin
    }

    fun snapshotMap(): Map<String, Any?> {
        val showingSession = motionReady && state in listOf("active", "ended")
        val diffAngle = knee.angle

        return mapOf(
            "state" to state,
            "reason" to reason,
            "progress" to progress,
            "angle_deg" to diffAngle,
            "rom_deg" to if (showingSession) rom() else null,
            "cycles" to if (showingSession) cycleTimes.size else null,
            "last_cycle_s" to if (showingSession && cycleTimes.isNotEmpty()) cycleTimes.last() else null,
            "heel_contact" to heel.heelContact,
            "heel_saturated" to heel.heelSaturated,
            "left_heel_contact" to heel.leftHeelContact,
            "left_heel_saturated" to heel.leftHeelSaturated,
            "heel_share_right" to heel.heelShareRight,
            "heel_share_left" to heel.heelShareLeft,
            "heel_share_reason" to heel.heelShareReason,
            "heel_zero" to heel.heelZero?.let { LinkedHashMap(it) },
            "thigh" to thigh.snapshot(),
            "gait" to gait.snapshot(),
            "summary" to summary?.let {
                val copy = LinkedHashMap(it)
                @Suppress("UNCHECKED_CAST")
                val times = (it["cycle_times_s"] as? List<Double>)?.toList()
                copy["cycle_times_s"] = times
                copy
            }
        )
    }

    fun commandMap(action: String, cfg: Map<*, *>? = null): Map<String, Any?> {
        var zeroCapture = action == "heel_zero"
        var effectiveAction = action

        if (effectiveAction in GaitSessionEngine.GAIT_ACTIONS) {
            gait.command(effectiveAction, cfg)
            return snapshotMap()
        }
        if (effectiveAction in ThighKinematicsEngine.THIGH_ACTIONS) {
            thigh.command(effectiveAction, cfg)
            return snapshotMap()
        }

        if (effectiveAction in listOf("heel_zero", "heel_restore")) {
            if (state == "active") {
                return error("End the active session before calibrating.")
            }
            if (effectiveAction == "heel_restore") {
                val payload = try {
                    heel.validateZero(cfg)
                } catch (e: IllegalArgumentException) {
                    return error(e.message ?: "Invalid unloaded heel calibration.")
                }
                heel.applyZero(payload)
                captureHeelList.clear()
                state = "setup"
                progress = 1.0
                reason = null
                return snapshotMap()
            }
            heel.heelAdcMax = HEEL_ZERO_ADC_MAX
            effectiveAction = "heel_unloaded"
            zeroCapture = true
        }

        if (effectiveAction in listOf("configure", "standing", "movement", "finish_movement", "start") && motionAvailable == false) {
            return error(motionUnavailableReason ?: "Missing IMU readings")
        }

        when (effectiveAction) {
            "configure" -> {
                if (state == "active") {
                    return error("End the active session before changing setup.")
                }
                if (cfg == null || cfg["ranges_confirmed"] !is Boolean || cfg["mounting_confirmed"] !is Boolean) {
                    return error("Confirm IMU ranges and mounting with boolean values.")
                }
                for (key in listOf("thigh_axis", "shin_axis")) {
                    val axis = cfg[key]
                    if (axis !is Map<*, *>) return error("Select each board hinge axis and its signed direction.")
                    val idx = axis["index"]
                    val sgn = axis["sign"]
                    if (idx !is Int || idx !in 0..2 || sgn !is Int || sgn !in listOf(-1, 1)) {
                        return error("Select each board hinge axis and its signed direction.")
                    }
                }
                @Suppress("UNCHECKED_CAST")
                config = LinkedHashMap(cfg as Map<String, Any?>)
                invalidateMotion()
                state = "setup"
            }
            "retry" -> {
                if (state == "active") {
                    return error("End the active session before retrying calibration.")
                }
                invalidateMotion()
                heel.resetAll()
                state = "setup"
            }
            "heel_unloaded", "heel_loaded", "standing" -> {
                if (state == "active") {
                    return error("End the active session before calibrating.")
                }
                if (effectiveAction == "heel_loaded" && heel.heelBaseline == null) {
                    return error("Capture the unloaded heel baseline first.")
                }
                if (effectiveAction == "standing" && !setupConfirmed()) {
                    return error("Confirm IMU ranges and both signed hinge axes first.")
                }
                if (effectiveAction in listOf("heel_unloaded", "heel_loaded") && !zeroCapture) {
                    heel.heelAdcMax = 4095
                }
                captureHeelList.clear()
                progress = 0.0
                if (effectiveAction == "standing") {
                    invalidateMotion()
                } else {
                    heel.heelThresholds = null
                    heel.heelContact = null
                    heel.leftHeelThresholds = null
                    heel.leftHeelContact = null
                    heel.heelSignals.clear()
                    heel.heelFiltered = null
                    heel.heelZero = null
                    heel.heelShareRight = null
                    heel.heelShareLeft = null
                    heel.heelShareReason = if (zeroCapture) "Capture unloaded heels first" else "Capture unloaded and loaded heels first"
                    if (effectiveAction == "heel_unloaded") {
                        heel.heelBaseline = null
                        heel.leftHeelBaseline = null
                    }
                }
                state = if (zeroCapture) "heel_zero" else effectiveAction
            }
            "movement" -> {
                if (state != "movement_ready") {
                    return error("Capture a stable standing reference first.")
                }
                trials.clear()
                knee.polarity = null
                trialPeak = 0.0
                trialReturn = null
                trialArmed = false
                trialUprightSince = null
                knee.motionEnergy = 0.0
                knee.offEnergy = 0.0
                state = "movement"
            }
            "finish_movement" -> {
                if (state != "movement") {
                    return error("Begin the two instructed movement trials first.")
                }
                val curAngle = knee.angle
                if (trials.size != 2 || curAngle == null || abs(curAngle) > TRIAL_RETURN_DEG || trialPeak > 0.0) {
                    return error("Complete two bends of at least 30 degrees and return upright.")
                }
                if (abs(trials[0] - trials[1]) > TRIAL_DIFFERENCE * DspMath.mean(trials)) {
                    return error("Repeat calibration with two similar bend excursions.")
                }
                if (knee.motionEnergy > 0.0 && (knee.offEnergy / knee.motionEnergy) > KneeKinematicsEngine.OFF_AXIS_FRACTION) {
                    return error("Check signed hinge alignment; excessive off-axis movement.")
                }
                val smaller = min(trials[0], trials[1])
                bendThreshold = BEND_FRACTION * smaller
                uprightBand = min(10.0, max(5.0, UPRIGHT_FRACTION * smaller))
                motionReady = true
                state = "ready"
                progress = 1.0
            }
            "start" -> {
                if (!motionReady || state !in listOf("ready", "ended") || lastT == null) {
                    return error("Finish valid movement calibration before starting a session.")
                }
                summary = null
                cycleTimes.clear()
                angleMin = knee.angle
                angleMax = knee.angle
                sessionStart = lastT
                clearCycle()
                armed = knee.angle != null && abs(knee.angle!!) <= uprightBand!!
                state = "active"
            }
            "end" -> {
                if (state != "active") {
                    return error("Start a session before ending it.")
                }
                freeze(false)
                state = "ended"
                clearCycle()
            }
            else -> return error("Choose a supported calibration or session action.")
        }
        reason = null
        return snapshotMap()
    }

    fun interruptMap(reasonStr: String, interruptThigh: Boolean = true): Map<String, Any?> {
        val savedZero = heel.heelZero
        if (interruptThigh) {
            thigh.interrupt(reasonStr)
        }
        gait.interrupt(reasonStr)
        val active = state == "active"
        if (active) {
            freeze(true)
        }
        invalidateMotion()
        heel.resetAll()
        if (savedZero != null) {
            heel.applyZero(savedZero)
        }
        lastT = null
        motionAvailable = null
        motionUnavailableReason = null
        state = if (active) "interrupted" else "needs_calibration"
        reason = reasonStr
        return snapshotMap()
    }

    private fun motionFailure(errReason: String): Map<String, Any?> {
        val active = state == "active"
        if (active) {
            freeze(true)
        }
        invalidateMotion()
        state = if (active) "interrupted" else "needs_calibration"
        reason = errReason
        return snapshotMap()
    }

    fun process(sample: Map<String, Any?>): Map<String, Any?> {
        val tVal = sample["time_us"] ?: return snapshotMap()
        val t = (tVal as Number).toLong()

        if (t == lastT) {
            return snapshotMap()
        }

        if (lastT != null && (t < lastT!! || (t - lastT!!) / 1e6 > MAX_GAP_S)) {
            val errReason = if (t < lastT!!) {
                "Device timestamp reset ($lastT to $t us); repeat calibration."
            } else {
                val gapMs = (t - lastT!!) / 1000.0
                String.format(Locale.US, "Device sample gap %.0f ms; repeat calibration.", gapMs)
            }
            interruptMap(errReason, interruptThigh = false)
            thigh.process(sample)
            lastT = t
            return snapshotMap()
        }

        val dt = if (lastT == null) 0.0 else (t - lastT!!) / 1e6
        lastT = t

        gait.process(sample)

        val fsrRight = (sample["fsr"] as Number).toInt()
        val fsrLeft = (sample["fsr_left"] as? Number)?.toInt()

        heel.heelSaturated = heel.heelIsSaturated("right", fsrRight)
        heel.updateContact(fsrRight, t, isLeft = false)

        heel.leftHeelSaturated = heel.heelIsSaturated("left", fsrLeft)
        if (fsrLeft == null) {
            heel.resetLeftHeel()
            heel.heelSignals.remove("left")
            heel.heelZero = null
        } else {
            heel.updateContact(fsrLeft, t, isLeft = true)
        }

        heel.calculateShares(fsrRight, fsrLeft, dt)

        if (state in listOf("heel_unloaded", "heel_loaded", "heel_zero")) {
            captureHeel(fsrRight, t, fsrLeft)
        }

        thigh.process(sample)

        val missing = listOf("thigh", "shin").filter { name ->
            sample[name + "_accel"] == null || sample[name + "_gyro"] == null
        }
        motionAvailable = missing.isEmpty()
        motionUnavailableReason = if (missing.isNotEmpty()) {
            "Missing ${missing.joinToString(" and ")} IMU readings; knee motion needs both thigh and shin sensors."
        } else null

        if (missing.isNotEmpty()) {
            if (state in listOf("movement_ready", "movement", "ready", "active", "ended")) {
                return motionFailure(motionUnavailableReason!!)
            }
            knee.angle = null
            if (state == "standing") {
                invalidateMotion()
                state = "needs_calibration"
            }
            if ((heel.heelZero == null || state != "setup") && (reason == null || reason!!.startsWith("Missing "))) {
                reason = motionUnavailableReason
            }
            return snapshotMap()
        }

        if (!setupConfirmed()) {
            return snapshotMap()
        }

        val scaled = sample["scaled"] as? Boolean ?: false
        val accelDiv = if (scaled) 1.0 else ACCEL_DIVISOR
        val gyroDiv = if (scaled) 1.0 else GYRO_DIVISOR

        val boards = mutableListOf<Pair<List<Double>, List<Double>>>()
        for (name in listOf("thigh", "shin")) {
            @Suppress("UNCHECKED_CAST")
            val aRaw = sample[name + "_accel"] as List<Number>
            @Suppress("UNCHECKED_CAST")
            val gRaw = sample[name + "_gyro"] as List<Number>

            val accel = aRaw.map { it.toDouble() / accelDiv }
            val gyro = gRaw.map { it.toDouble() / gyroDiv }

            val clipped = accel.any { it <= -32768.0 / ACCEL_DIVISOR || it >= 32767.0 / ACCEL_DIVISOR } ||
                    gyro.any { it <= -32768.0 / GYRO_DIVISOR || it >= 32767.0 / GYRO_DIVISOR }

            if (clipped && state in listOf("standing", "movement_ready", "movement", "ready", "active", "ended")) {
                return motionFailure("IMU clipping; check ranges and repeat calibration.")
            }
            boards.add(Pair(accel, gyro))
        }

        if (state == "standing") {
            captureStanding(boards, t)
        } else if (knee.segments != null) {
            @Suppress("UNCHECKED_CAST")
            val thighAxisMap = config!!["thigh_axis"] as Map<String, Any>
            @Suppress("UNCHECKED_CAST")
            val shinAxisMap = config!!["shin_axis"] as Map<String, Any>

            val thighAxis = KneeKinematicsEngine.HingeAxis(
                (thighAxisMap["index"] as Number).toInt(),
                (thighAxisMap["sign"] as Number).toInt()
            )
            val shinAxis = KneeKinematicsEngine.HingeAxis(
                (shinAxisMap["index"] as Number).toInt(),
                (shinAxisMap["sign"] as Number).toInt()
            )

            val failReason = knee.estimate(
                boards, t, dt, thighAxis, shinAxis,
                isMovementState = state == "movement",
                trialArmed = trialArmed
            )
            if (failReason != null) {
                return motionFailure(failReason)
            }

            if (state == "movement") {
                movementStep(t)
            } else if (state == "active") {
                val curAngle = knee.angle
                if (curAngle != null) {
                    angleMin = if (angleMin == null) curAngle else min(angleMin!!, curAngle)
                    angleMax = if (angleMax == null) curAngle else max(angleMax!!, curAngle)
                }
                cycleStep(t)
            }
        }

        return snapshotMap()
    }

    private fun captureHeel(fsr: Int, t: Long, left: Int?) {
        captureHeelList.add(Triple(t, fsr, left))
        val elapsed = (t - captureHeelList[0].first) / 1e6
        val zeroCapture = state == "heel_zero"
        val count = if (zeroCapture) HEEL_ZERO_COUNT else HEEL_COUNT

        progress = minOf(1.0, elapsed / HEEL_S, captureHeelList.size.toDouble() / count)
        if (elapsed < HEEL_S || captureHeelList.size < count) return

        val capture = captureHeelList.toList()
        captureHeelList.clear()

        if (zeroCapture) {
            captureZero(capture)
            return
        }

        val unloadedCapture = state == "heel_unloaded"
        var failed = false

        for (side in listOf("right", "left")) {
            val values = capture.mapNotNull { if (side == "right") it.second else it.third }
            if (values.size != capture.size) continue

            val center = DspMath.medianInt(values)
            val mad = DspMath.madInt(values, center)

            if (unloadedCapture) {
                if (side == "right") {
                    heel.heelBaseline = DualHeelClassifier.Baseline(center, mad)
                } else {
                    heel.leftHeelBaseline = DualHeelClassifier.Baseline(center, mad)
                }
                continue
            }

            val baseline = if (side == "right") heel.heelBaseline else heel.leftHeelBaseline
            if (baseline == null) {
                failed = true
                continue
            }

            val separation = abs(center - baseline.center)
            val noise = max(mad, baseline.mad)

            if (separation < max(50.0, 6.0 * noise) || noise > max(12.0, 0.08 * separation)) {
                failed = true
                continue
            }

            val delta = center - baseline.center
            val direction = if (delta > 0) 1 else -1

            val thresholds = DualHeelClassifier.Thresholds(
                baseline.center + 0.65 * delta,
                baseline.center + 0.35 * delta,
                direction
            )
            if (side == "right") heel.heelThresholds = thresholds else heel.leftHeelThresholds = thresholds

            if (center != 0.0 && center != 4095.0) {
                heel.heelSignals[side] = DualHeelClassifier.SignalConfig(baseline.center, direction, max(5.0, 3.0 * noise))
            } else {
                failed = true
            }
        }

        state = "setup"
        progress = if (unloadedCapture) 0.0 else 1.0
        reason = when {
            unloadedCapture -> "Load both heel sensors steadily, then start the loaded capture."
            failed -> "Heel readings overlap or saturate; repeat heel capture or continue to standing."
            else -> null
        }
    }

    private fun captureZero(capture: List<Triple<Long, Int, Int?>>) {
        val payload = mutableMapOf<String, Any?>("version" to 1, "adc_max" to HEEL_ZERO_ADC_MAX)

        for (side in listOf("right", "left")) {
            val values = capture.mapNotNull { if (side == "right") it.second else it.third }
            if (values.size != capture.size || values.any { it !in 0 until HEEL_ZERO_ADC_MAX }) {
                state = "setup"
                progress = 0.0
                reason = "Both unloaded heel readings must be available and unclipped. Retry capture."
                return
            }

            val center = DspMath.medianInt(values)
            val mad = DspMath.madInt(values, center)

            if (mad > HEEL_ZERO_MAX_MAD || DspMath.pstdevInt(values) > HEEL_ZERO_MAX_MAD) {
                state = "setup"
                progress = 0.0
                reason = "Heel readings are unstable. Keep both sensors unloaded and retry capture."
                return
            }

            payload[side] = mapOf("baseline" to center, "deadband" to max(5.0, 3.0 * mad))
        }

        heel.applyZero(payload)
        state = "setup"
        progress = 1.0
        reason = null
    }

    private fun captureStanding(boards: List<Pair<List<Double>, List<Double>>>, t: Long) {
        val valid = listOf("thigh", "shin").withIndex().all { (idx, name) ->
            val (a, _) = boards[idx]
            val mag = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
            @Suppress("UNCHECKED_CAST")
            val axis = config!![name + "_axis"] as Map<String, Any>
            val hingeIdx = (axis["index"] as Number).toInt()
            var sumOtherSq = 0.0
            for (j in 0..2) {
                if (j != hingeIdx) sumOtherSq += a[j] * a[j]
            }
            mag in KneeKinematicsEngine.GRAVITY_MIN_G..KneeKinematicsEngine.GRAVITY_MAX_G && sqrt(sumOtherSq) >= KneeKinematicsEngine.PLANE_MIN_G
        }

        if (!valid) {
            captureStandingList.clear()
            progress = 0.0
            reason = "Keep both boards still with gravity visible in the hinge plane."
            return
        }

        captureStandingList.add(Pair(t, boards))

        for (board in 0..1) {
            for (field in 0..1) {
                val limit = if (field == 0) KneeKinematicsEngine.ACCEL_NOISE_G else KneeKinematicsEngine.GYRO_NOISE_DPS
                for (axis in 0..2) {
                    val values = captureStandingList.map {
                        if (field == 0) it.second[board].first[axis] else it.second[board].second[axis]
                    }
                    if (DspMath.pstdev(values) > limit) {
                        captureStandingList.clear()
                        captureStandingList.add(Pair(t, boards))
                        progress = 0.0
                        reason = "Movement detected; hold the instructed standing pose still."
                        return
                    }
                }
            }
        }

        val elapsed = (t - captureStandingList[0].first) / 1e6
        progress = minOf(1.0, elapsed / STANDING_S, captureStandingList.size.toDouble() / STANDING_COUNT)

        if (elapsed < STANDING_S || captureStandingList.size < STANDING_COUNT) return

        @Suppress("UNCHECKED_CAST")
        val thighAxisMap = config!!["thigh_axis"] as Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val shinAxisMap = config!!["shin_axis"] as Map<String, Any>

        val thighAxis = KneeKinematicsEngine.HingeAxis(
            (thighAxisMap["index"] as Number).toInt(),
            (thighAxisMap["sign"] as Number).toInt()
        )
        val shinAxis = KneeKinematicsEngine.HingeAxis(
            (shinAxisMap["index"] as Number).toInt(),
            (shinAxisMap["sign"] as Number).toInt()
        )

        val thighAccelMean = List(3) { axis -> DspMath.mean(captureStandingList.map { it.second[0].first[axis] }) }
        val thighGyroMean = List(3) { axis -> DspMath.mean(captureStandingList.map { it.second[0].second[axis] }) }
        val shinAccelMean = List(3) { axis -> DspMath.mean(captureStandingList.map { it.second[1].first[axis] }) }
        val shinGyroMean = List(3) { axis -> DspMath.mean(captureStandingList.map { it.second[1].second[axis] }) }

        knee.initFromStanding(thighAccelMean, thighGyroMean, thighAxis, shinAccelMean, shinGyroMean, shinAxis, t)
        state = "movement_ready"
        reason = null
        progress = 1.0
        captureStandingList.clear()
    }

    private fun movementStep(t: Long) {
        val curAngle = knee.angle ?: return

        if (!trialArmed) {
            if (abs(curAngle) <= TRIAL_RETURN_DEG) {
                if (trialUprightSince == null) {
                    trialUprightSince = t
                } else if ((t - trialUprightSince!!) / 1e6 >= HOLD_S) {
                    trialArmed = true
                }
            } else {
                trialUprightSince = null
            }
            return
        }

        if (curAngle > TRIAL_RETURN_DEG) {
            trialPeak = max(trialPeak, curAngle)
            trialReturn = null
        } else if (abs(curAngle) <= TRIAL_RETURN_DEG && trialPeak > 0.0) {
            if (trialReturn == null) {
                trialReturn = t
            } else if ((t - trialReturn!!) / 1e6 >= HOLD_S) {
                if (trialPeak >= TRIAL_MIN_DEG) {
                    trials.add(trialPeak)
                }
                trialPeak = 0.0
                trialReturn = null
            }
        }
        progress = minOf(1.0, trials.size / 2.0)
    }

    private fun cycleStep(t: Long) {
        val curAngle = knee.angle ?: return
        val band = uprightBand ?: return
        val threshold = bendThreshold ?: return

        val upright = abs(curAngle) <= band
        if (!armed) {
            if (upright) armed = true
            return
        }

        if (departure == null) {
            if (curAngle > band) departure = t
            return
        }

        if (curAngle >= threshold) {
            if (bendSince == null) {
                bendSince = t
            } else if ((t - bendSince!!) / 1e6 >= HOLD_S) {
                bendConfirmed = true
            }
        } else {
            bendSince = null
        }

        if (upright) {
            if (returnSince == null) {
                returnSince = t
            } else if ((t - returnSince!!) / 1e6 >= HOLD_S) {
                val duration = (returnSince!! - departure!!) / 1e6
                if (bendConfirmed && duration >= MIN_CYCLE_S) {
                    cycleTimes.add(duration)
                }
                clearCycle()
                armed = true
            }
        } else {
            returnSince = null
        }
    }

    // -------------------------------------------------------------
    // RehabProcessing.Processor Interface Overrides
    // -------------------------------------------------------------

    override fun newParser() {
        val p = SensorParser(scaleConfirmed, this)
        parser = p
        if (context != null) {
            val store = ExerciseReferenceStore(context)
            val zero = try { store.loadSettings()["heel_zero"] } finally { store.close() }
            if (zero is Map<*, *>) {
                command("heel_restore", zero)
            }
        }
    }

    override fun parse(line: String): String? {
        val p = parser ?: throw IllegalStateException("SensorParser not initialized. Call newParser() first.")
        try {
            val res = p.processLine(line)
            res?.let { onTrace?.invoke(it, true) }
            return res
        } catch (e: IllegalArgumentException) {
            throw WearableStream.ProtocolException(e.message ?: "Invalid CSV header")
        }
    }

    override fun command(action: String, config: Map<*, *>?): String {
        val snap = commandMap(action, config)
        val json = DspMath.toJson(snap)
        onTrace?.invoke(json, false)
        return json
    }

    override fun interrupt(reason: String): String {
        val snap = interruptMap(reason)
        val json = DspMath.toJson(snap)
        onTrace?.invoke(json, false)
        return json
    }

    override fun snapshot(): String {
        return DspMath.toJson(snapshotMap())
    }
}
