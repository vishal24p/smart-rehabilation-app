package com.example.rehab_monitor.dsp

import kotlin.math.*

class KneeKinematicsEngine {

    companion object {
        const val GYRO_NOISE_DPS = 3.0
        const val ACCEL_NOISE_G = 0.03
        const val GRAVITY_MIN_G = 0.85
        const val GRAVITY_MAX_G = 1.15
        const val PLANE_MIN_G = 0.2
        const val FILTER_TAU_S = 0.5
        const val GRAVITY_TIMEOUT_S = 1.0
        const val OFF_AXIS_FRACTION = 0.20
        const val OFF_AXIS_TIMEOUT_S = 0.5
        const val TRIAL_RETURN_DEG = 10.0
    }

    data class HingeAxis(val index: Int, val sign: Int)
    data class BoardSegment(
        var bias: List<Double>,
        var reference: Double,
        var tilt: Double,
        var gravityT: Long,
        var offT: Long?
    )

    var segments: List<BoardSegment>? = null
    var angle: Double? = null
    var polarity: Int? = null
    var motionEnergy: Double = 0.0
    var offEnergy: Double = 0.0

    fun reset() {
        segments = null
        angle = null
        polarity = null
        motionEnergy = 0.0
        offEnergy = 0.0
    }

    fun initFromStanding(
        thighAccelMean: List<Double>,
        thighGyroMean: List<Double>,
        thighAxis: HingeAxis,
        shinAccelMean: List<Double>,
        shinGyroMean: List<Double>,
        shinAxis: HingeAxis,
        t: Long
    ) {
        val thighRef = DspMath.gravityTilt(thighAccelMean, thighAxis.index, thighAxis.sign)
        val shinRef = DspMath.gravityTilt(shinAccelMean, shinAxis.index, shinAxis.sign)

        segments = listOf(
            BoardSegment(thighGyroMean, thighRef, thighRef, t, null),
            BoardSegment(shinGyroMean, shinRef, shinRef, t, null)
        )
        angle = 0.0
        polarity = null
        motionEnergy = 0.0
        offEnergy = 0.0
    }

    fun estimate(
        boards: List<Pair<List<Double>, List<Double>>>,
        t: Long,
        dt: Double,
        thighAxis: HingeAxis,
        shinAxis: HingeAxis,
        isMovementState: Boolean,
        trialArmed: Boolean
    ): String? {
        val segs = segments ?: return null
        val axes = listOf(thighAxis, shinAxis)
        var totalStepEnergy = 0.0
        var offStepEnergy = 0.0

        for (b in 0..1) {
            val segment = segs[b]
            val axis = axes[b]
            val (accel, gyro) = boards[b]
            val i = axis.index

            val corrected = List(3) { j -> gyro[j] - segment.bias[j] }
            val totalPower = corrected[0] * corrected[0] + corrected[1] * corrected[1] + corrected[2] * corrected[2]
            val offPower = totalPower - corrected[i] * corrected[i]

            totalStepEnergy += totalPower * dt
            offStepEnergy += offPower * dt

            if (totalPower > GYRO_NOISE_DPS * GYRO_NOISE_DPS && (offPower / totalPower) > OFF_AXIS_FRACTION) {
                if (segment.offT == null) {
                    segment.offT = t
                } else if ((t - segment.offT!!) / 1e6 > OFF_AXIS_TIMEOUT_S) {
                    return "Excessive off-axis movement; check mounting and repeat calibration."
                }
            } else {
                segment.offT = null
            }

            segment.tilt += axis.sign * corrected[i] * dt

            val magnitude = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
            var sumOtherSq = 0.0
            for (j in 0..2) {
                if (j != i) sumOtherSq += accel[j] * accel[j]
            }
            val projection = sqrt(sumOtherSq)

            if (magnitude in GRAVITY_MIN_G..GRAVITY_MAX_G && projection >= PLANE_MIN_G) {
                val measuredTilt = DspMath.gravityTilt(accel, axis.index, axis.sign)
                val innovation = DspMath.wrap(measuredTilt - segment.tilt)
                segment.tilt += (1.0 - exp(-dt / FILTER_TAU_S)) * innovation
                segment.gravityT = t
            } else if ((t - segment.gravityT) / 1e6 > GRAVITY_TIMEOUT_S) {
                return "Gravity correction unavailable; check placement and repeat calibration."
            }
        }

        motionEnergy += totalStepEnergy
        offEnergy += offStepEnergy

        val relative = DspMath.wrap((segs[0].tilt - segs[0].reference) - (segs[1].tilt - segs[1].reference))

        if (isMovementState && trialArmed && polarity == null && abs(relative) > TRIAL_RETURN_DEG) {
            polarity = if (relative > 0) 1 else -1
        }

        angle = relative * (polarity ?: 1)

        if (isMovementState && polarity != null && angle!! < -TRIAL_RETURN_DEG) {
            return "Bend direction inconsistent; check signed axes and repeat calibration."
        }

        return null
    }
}
