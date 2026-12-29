package com.example.rehab_monitor.dsp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.*

class GaitSessionEngine {

    companion object {
        const val MIN_STRIDES = 10
        const val CONTACT_DWELL_S = 0.060
        const val ACCEL_DIVISOR = 16384.0
        const val GYRO_DIVISOR = 131.0
        const val MAX_GAP_S = 0.250
        const val FILTER_TAU_S = 0.5
        const val GRAVITY_MIN_G = 0.85
        const val GRAVITY_MAX_G = 1.15
        const val PLANE_MIN_G = 0.2
        const val GYRO_NOISE_DPS = 3.0
        const val ACCEL_NOISE_G = 0.03

        val GAIT_ACTIONS = setOf(
            "gait_configure", "gait_forefoot_unloaded", "gait_forefoot_loaded",
            "gait_standing", "gait_reference_begin", "gait_reference_finish",
            "gait_session_begin", "gait_session_end", "gait_cancel"
        )
        val COMPARED_METRICS = listOf(
            "cadence_spm", "right_step_time_s", "left_step_time_s",
            "right_stride_time_s", "left_stride_time_s"
        )
        val RUNNING = setOf("recording", "active")
        val CALIBRATING = setOf("forefoot_unloaded", "forefoot_loaded", "standing")
        val METRIC_KEYS = listOf(
            "duration_s", "distance_m", "right_steps", "left_steps",
            "right_strides", "left_strides",
            "cadence_spm", "right_step_time_s", "left_step_time_s",
            "right_stride_time_s", "left_stride_time_s",
            "timing_asymmetry_pct", "right_forefoot_loaded_s", "left_forefoot_loaded_s",
            "right_forefoot_unloaded_s", "left_forefoot_unloaded_s",
            "right_leg_excursion_deg", "speed_mps",
            "average_step_length_m", "average_stride_length_m"
        )

        fun positive(value: Any?): Boolean {
            if (value !is Number) return false
            val d = value.toDouble()
            return d.isFinite() && d > 0.0
        }

        fun validReference(reference: Map<*, *>?): Boolean {
            if (reference == null) return false
            val expectedKeys = setOf(
                "measurement_version", "placement", "recorded_at",
                "right_strides", "left_strides", "metrics"
            )
            val actualKeys = reference.keys.map { it.toString() }.toSet()
            if (actualKeys != expectedKeys) return false

            if (reference["measurement_version"] != "gait_forefoot_timing_v1" ||
                reference["placement"] != "right_thigh_shin_bilateral_forefeet"
            ) {
                return false
            }
            val rightStrides = reference["right_strides"]
            val leftStrides = reference["left_strides"]
            if (rightStrides !is Int || rightStrides < MIN_STRIDES ||
                leftStrides !is Int || leftStrides < MIN_STRIDES
            ) {
                return false
            }
            val metrics = reference["metrics"]
            if (metrics !is Map<*, *>) return false
            val metricKeys = metrics.keys.map { it.toString() }.toSet()
            if (metricKeys != COMPARED_METRICS.toSet()) return false
            if (metrics.values.any { !positive(it) }) return false

            val dateStr = reference["recorded_at"]
            if (dateStr !is String) return false
            val regex = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,6})?Z$""")
            if (!regex.matches(dateStr)) return false

            return try {
                val clean = dateStr.removeSuffix("Z")
                val format = if (clean.contains('.')) {
                    val dotIdx = clean.indexOf('.')
                    val fracLen = clean.length - dotIdx - 1
                    val pattern = "yyyy-MM-dd'T'HH:mm:ss." + "S".repeat(min(fracLen, 3))
                    SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                } else {
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                }
                format.parse(clean) != null
            } catch (_: Exception) {
                false
            }
        }
    }

    var state: String = "setup"
    var reason: String? = null
    var progress: Double = 0.0
    var config: Map<String, Any?>? = null
    var lastT: Long? = null
    var capture = mutableListOf<Pair<Long, Any>>()

    data class Baseline(val center: Double, val noise: Double)
    data class Threshold(val on: Double, val off: Double, val direction: Int)
    data class Segment(var tilt: Double, var reference: Double, var bias: List<Double>)

    var baselines: MutableMap<String, Baseline>? = null
    var thresholds: MutableMap<String, Threshold>? = null
    var segments: List<Segment>? = null

    var reference: Map<String, Any?>? = null
    var referencePreview: Map<String, Any?>? = null
    var summary: Map<String, Any?>? = null
    var comparison: String? = null
    var deviations = mutableListOf<Map<String, Any?>>()
    var distance: Double? = null
    var startT: Long? = null
    var tolerance: Double = 20.0

    val steps = mutableMapOf("right" to 0, "left" to 0)
    val stepTimes = mutableMapOf<String, MutableList<Double>>("right" to mutableListOf(), "left" to mutableListOf())
    val strideTimes = mutableMapOf<String, MutableList<Double>>("right" to mutableListOf(), "left" to mutableListOf())
    val forefootTimes = mutableMapOf<String, MutableMap<Boolean, MutableList<Double>>>(
        "right" to mutableMapOf(true to mutableListOf(), false to mutableListOf()),
        "left" to mutableMapOf(true to mutableListOf(), false to mutableListOf())
    )
    val contacts = mutableMapOf<String, Boolean?>("right" to null, "left" to null)
    val candidates = mutableMapOf<String, Boolean?>("right" to null, "left" to null)
    val candidateT = mutableMapOf<String, Long?>("right" to null, "left" to null)
    val contactT = mutableMapOf<String, Long?>("right" to null, "left" to null)
    val armed = mutableMapOf("right" to false, "left" to false)
    var lastEvent: Pair<String, Long>? = null
    val sideEvent = mutableMapOf<String, Long?>("right" to null, "left" to null)
    var angleMin: Double? = null
    var angleMax: Double? = null

    fun resetTrial() {
        steps["right"] = 0
        steps["left"] = 0
        stepTimes["right"] = mutableListOf()
        stepTimes["left"] = mutableListOf()
        strideTimes["right"] = mutableListOf()
        strideTimes["left"] = mutableListOf()
        forefootTimes["right"] = mutableMapOf(true to mutableListOf(), false to mutableListOf())
        forefootTimes["left"] = mutableMapOf(true to mutableListOf(), false to mutableListOf())
        contacts["right"] = null
        contacts["left"] = null
        candidates["right"] = null
        candidates["left"] = null
        candidateT["right"] = null
        candidateT["left"] = null
        contactT["right"] = null
        contactT["left"] = null
        armed["right"] = false
        armed["left"] = false
        lastEvent = null
        sideEvent["right"] = null
        sideEvent["left"] = null
        angleMin = null
        angleMax = null
    }

    private fun error(errReason: String): Map<String, Any?> {
        reason = errReason
        return snapshot()
    }

    fun command(action: String, cfg: Map<*, *>? = null): Map<String, Any?> {
        if (action !in GAIT_ACTIONS) {
            return error("Choose a supported gait action.")
        }
        if (action == "gait_cancel") {
            if (state in RUNNING) {
                return interrupt("Gait trial cancelled; repeat calibration.")
            }
            resetAll()
            return snapshot()
        }
        if (state in RUNNING && action !in listOf("gait_reference_finish", "gait_session_end")) {
            return error("Stop the current walk before changing gait setup.")
        }

        when (action) {
            "gait_configure" -> {
                val required = listOf("ranges_confirmed", "mounting_confirmed", "forefoot_mapping_confirmed")
                if (cfg == null) return error("Confirm ranges, mounting, forefoot sides and signed axes.")
                val actualKeys = cfg.keys.map { it.toString() }.toSet()
                val expectedKeys = (required + listOf("thigh_axis", "shin_axis")).toSet()
                if (actualKeys != expectedKeys) {
                    return error("Confirm ranges, mounting, forefoot sides and signed axes.")
                }
                if (required.any { cfg[it] !is Boolean }) {
                    return error("Gait confirmations must be boolean values.")
                }
                for (key in listOf("thigh_axis", "shin_axis")) {
                    val axis = cfg[key]
                    if (axis !is Map<*, *>) return error("Select both signed board axes.")
                    val axisKeys = axis.keys.map { it.toString() }.toSet()
                    if (axisKeys != setOf("index", "sign")) return error("Select both signed board axes.")
                    val idx = axis["index"]
                    val sign = axis["sign"]
                    if (idx !is Int || idx !in 0..2 || sign !is Int || sign !in listOf(-1, 1)) {
                        return error("Select both signed board axes.")
                    }
                }
                @Suppress("UNCHECKED_CAST")
                config = LinkedHashMap(cfg as Map<String, Any?>)
                baselines = null
                thresholds = null
                segments = null
                state = "setup"
                progress = 0.0
            }
            "gait_forefoot_unloaded", "gait_forefoot_loaded", "gait_standing" -> {
                val currentConfig = config
                if (currentConfig == null ||
                    currentConfig["ranges_confirmed"] != true ||
                    currentConfig["mounting_confirmed"] != true ||
                    currentConfig["forefoot_mapping_confirmed"] != true
                ) {
                    return error("Confirm gait sensor setup before calibration.")
                }
                if (action == "gait_forefoot_loaded" && baselines == null) {
                    return error("Capture both unloaded forefeet first.")
                }
                if (action == "gait_standing" && thresholds == null) {
                    return error("Capture valid unloaded and loaded forefeet first.")
                }
                capture.clear()
                progress = 0.0
                state = action.removePrefix("gait_")
                segments = null
                if (state != "standing") {
                    thresholds = null
                    if (state == "forefoot_unloaded") {
                        baselines = null
                    }
                }
            }
            "gait_reference_begin", "gait_session_begin" -> {
                val expected = if (action == "gait_session_begin") {
                    setOf("distance_m", "tolerance_pct", "reference")
                } else {
                    setOf("distance_m", "tolerance_pct")
                }
                if (cfg == null || cfg.keys.map { it.toString() }.toSet() != expected) {
                    return error("Enter positive distance and tolerance greater than 0 and at most 100%.")
                }
                val dist = cfg["distance_m"]
                val tol = cfg["tolerance_pct"]
                if (!positive(dist) || !positive(tol) || (tol as Number).toDouble() > 100.0) {
                    return error("Enter positive distance and tolerance greater than 0 and at most 100%.")
                }
                if (action == "gait_session_begin") {
                    val ref = cfg["reference"] as? Map<*, *>
                    if (!validReference(ref)) {
                        return error("Record a forefoot baseline with ten strides per foot; heel baselines cannot be compared.")
                    }
                }
                if (state !in listOf("ready", "reference_ready", "ended") || segments == null || lastT == null) {
                    return error("Finish forefoot and standing calibration before starting a walk.")
                }
                distance = (dist as Number).toDouble()
                tolerance = (tol as Number).toDouble()
                @Suppress("UNCHECKED_CAST")
                reference = (cfg["reference"] as? Map<String, Any?>)?.let { LinkedHashMap(it) }
                referencePreview = null
                summary = null
                comparison = null
                deviations.clear()
                startT = lastT
                resetTrial()
                state = if (action == "gait_reference_begin") "recording" else "active"
            }
            "gait_reference_finish", "gait_session_end" -> {
                val requiredState = if (action == "gait_reference_finish") "recording" else "active"
                if (state != requiredState) {
                    return error("Start the matching gait walk before stopping it.")
                }
                freeze(false)
                val summ = summary!!
                @Suppress("UNCHECKED_CAST")
                val metrics = summ["metrics"] as Map<String, Any?>
                if (requiredState == "recording" && usable(metrics)) {
                    val nowIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.format(Date())
                    val compMap = LinkedHashMap<String, Any?>()
                    for (k in COMPARED_METRICS) {
                        compMap[k] = metrics[k]
                    }
                    referencePreview = mapOf(
                        "measurement_version" to "gait_forefoot_timing_v1",
                        "placement" to "right_thigh_shin_bilateral_forefeet",
                        "recorded_at" to nowIso,
                        "right_strides" to metrics["right_strides"],
                        "left_strides" to metrics["left_strides"],
                        "metrics" to compMap
                    )
                    state = "reference_ready"
                } else {
                    state = "ended"
                }
                reason = if (comparison == "insufficient_data") {
                    "Insufficient usable data; need ten complete strides per foot and finite metrics."
                } else null
                return snapshot()
            }
        }
        reason = null
        return snapshot()
    }

    private fun resetAll() {
        state = "setup"
        reason = null
        progress = 0.0
        config = null
        lastT = null
        capture.clear()
        baselines = null
        thresholds = null
        segments = null
        reference = null
        referencePreview = null
        summary = null
        comparison = null
        deviations.clear()
        distance = null
        startT = null
        tolerance = 20.0
        resetTrial()
    }

    fun interrupt(interruptReason: String): Map<String, Any?> {
        if (state in RUNNING) {
            freeze(true)
        }
        if (state != "setup" || config != null) {
            state = "interrupted"
            reason = interruptReason
        }
        segments = null
        baselines = null
        thresholds = null
        referencePreview = null
        capture.clear()
        progress = 0.0
        lastT = null
        return snapshot()
    }

    fun usable(metrics: Map<String, Any?>): Boolean {
        val rStrides = metrics["right_strides"] as? Int ?: 0
        val lStrides = metrics["left_strides"] as? Int ?: 0
        if (rStrides < MIN_STRIDES || lStrides < MIN_STRIDES) return false
        return COMPARED_METRICS.all { positive(metrics[it]) }
    }

    fun metrics(): Map<String, Any?> {
        val summ = summary
        if (summ != null && state !in RUNNING) {
            @Suppress("UNCHECKED_CAST")
            return LinkedHashMap(summ["metrics"] as Map<String, Any?>)
        }
        val result = LinkedHashMap<String, Any?>()
        for (k in METRIC_KEYS) result[k] = null

        val dur = if (lastT != null && startT != null) max(0.0, (lastT!! - startT!!) / 1e6) else 0.0
        result["duration_s"] = dur
        result["distance_m"] = distance

        for (side in listOf("right", "left")) {
            result[side + "_steps"] = steps[side]
            result[side + "_strides"] = strideTimes[side]!!.size
            val sTimes = stepTimes[side]!!
            val stTimes = strideTimes[side]!!
            val fLoaded = forefootTimes[side]!![true]!!
            val fUnloaded = forefootTimes[side]!![false]!!

            result[side + "_step_time_s"] = if (sTimes.isNotEmpty()) DspMath.mean(sTimes) else null
            result[side + "_stride_time_s"] = if (stTimes.isNotEmpty()) DspMath.mean(stTimes) else null
            result[side + "_forefoot_loaded_s"] = if (fLoaded.isNotEmpty()) DspMath.mean(fLoaded) else null
            result[side + "_forefoot_unloaded_s"] = if (fUnloaded.isNotEmpty()) DspMath.mean(fUnloaded) else null
        }

        val intervals = stepTimes["right"]!! + stepTimes["left"]!!
        if (intervals.isNotEmpty()) {
            result["cadence_spm"] = 60.0 / DspMath.mean(intervals)
        }

        val rightStep = result["right_step_time_s"] as? Double
        val leftStep = result["left_step_time_s"] as? Double
        if (rightStep != null && leftStep != null) {
            val stepMean = (rightStep + leftStep) / 2.0
            result["timing_asymmetry_pct"] = 100.0 * abs(rightStep - leftStep) / stepMean
        }

        if (angleMin != null && angleMax != null) {
            result["right_leg_excursion_deg"] = angleMax!! - angleMin!!
        }

        if (distance != null && dur > 0.0) {
            result["speed_mps"] = distance!! / dur
        }

        val totalSteps = steps.values.sum()
        if (distance != null && totalSteps > 0) {
            val avgStep = distance!! / totalSteps
            result["average_step_length_m"] = avgStep
            result["average_stride_length_m"] = 2.0 * avgStep
        }

        for (k in METRIC_KEYS) {
            val v = result[k]
            if (v is Double && (!v.isFinite() || v.isNaN())) {
                result[k] = null
            }
        }
        return result
    }

    private fun freeze(interrupted: Boolean) {
        val mets = metrics()
        comparison = null
        deviations.clear()

        if (interrupted || !usable(mets)) {
            comparison = "insufficient_data"
        } else if (reference != null) {
            @Suppress("UNCHECKED_CAST")
            val refMetrics = reference!!["metrics"] as Map<String, Any?>
            for (key in COMPARED_METRICS) {
                val baseline = (refMetrics[key] as Number).toDouble()
                val current = (mets[key] as Number).toDouble()
                val dev = 100.0 * (abs(current - baseline) / baseline)
                if (!dev.isFinite()) {
                    comparison = "insufficient_data"
                    deviations.clear()
                    break
                }
                if (dev > tolerance && !DspMath.isClose(dev, tolerance, 1e-12, 1e-12)) {
                    deviations.add(mapOf("metric" to key, "deviation_pct" to dev))
                }
            }
            if (comparison != "insufficient_data") {
                comparison = if (deviations.isNotEmpty()) "outside_reference" else "within_reference"
            }
        }

        summary = mapOf(
            "metrics" to mets,
            "comparison" to comparison,
            "deviations" to deviations.map { LinkedHashMap(it) },
            "interrupted" to interrupted
        )
    }

    fun snapshot(): Map<String, Any?> {
        return mapOf(
            "state" to state,
            "reason" to reason,
            "progress" to progress,
            "metrics" to metrics(),
            "comparison" to comparison,
            "deviations" to deviations.map { LinkedHashMap(it) },
            "reference_preview" to referencePreview?.let { LinkedHashMap(it) },
            "summary" to summary?.let {
                val copy = LinkedHashMap(it)
                @Suppress("UNCHECKED_CAST")
                val devs = (it["deviations"] as? List<Map<String, Any?>>)?.map { d -> LinkedHashMap(d) }
                copy["deviations"] = devs
                copy
            }
        )
    }

    private fun parseChannels(sample: Map<String, Any?>): Pair<Map<String, Int>, List<Pair<List<Double>, List<Double>>>>? {
        val forefeet = mutableMapOf<String, Int>()
        for ((side, key) in listOf("right" to "fsr", "left" to "fsr_left")) {
            val v = sample[key]
            if (v !is Int || v !in 0..4095) return null
            val unloaded = baselines?.get(side)?.center?.toInt()
            if (state != "forefoot_unloaded" && (v == 0 || v == 4095) && v != unloaded) {
                return null
            }
            forefeet[side] = v
        }

        val boards = mutableListOf<Pair<List<Double>, List<Double>>>()
        val scaled = sample["scaled"] as? Boolean ?: false
        val accelDiv = if (scaled) 1.0 else ACCEL_DIVISOR
        val gyroDiv = if (scaled) 1.0 else GYRO_DIVISOR

        for (name in listOf("thigh", "shin")) {
            val aRaw = sample[name + "_accel"] as? List<*>
            val gRaw = sample[name + "_gyro"] as? List<*>
            if (aRaw == null || gRaw == null || aRaw.size != 3 || gRaw.size != 3) return null
            if (aRaw.any { it !is Number || !it.toDouble().isFinite() } ||
                gRaw.any { it !is Number || !it.toDouble().isFinite() }
            ) {
                return null
            }
            val accel = aRaw.map { (it as Number).toDouble() / accelDiv }
            val gyro = gRaw.map { (it as Number).toDouble() / gyroDiv }

            if (accel.any { it <= -2.0 || it >= 32767.0 / ACCEL_DIVISOR } ||
                gyro.any { it <= -32768.0 / GYRO_DIVISOR || it >= 32767.0 / GYRO_DIVISOR }
            ) {
                return null
            }
            boards.add(Pair(accel, gyro))
        }
        return Pair(forefeet, boards)
    }

    fun process(sample: Map<String, Any?>): Map<String, Any?> {
        if (state !in CALIBRATING && state !in RUNNING && state !in listOf("ready", "reference_ready", "ended")) {
            return snapshot()
        }
        val tVal = sample["time_us"]
        if (tVal !is Number || tVal.toLong() < 0 || tVal.toLong() > 0xFFFFFFFFL || sample["restart"] == true) {
            return interrupt("Invalid gait timestamp or device restart; repeat calibration.")
        }
        val t = tVal.toLong()
        if (t == lastT) return snapshot()
        if (lastT != null && (t < lastT!! || (t - lastT!!) / 1e6 > MAX_GAP_S)) {
            return interrupt("Gait sample gap or timestamp reset; repeat calibration.")
        }

        val channels = parseChannels(sample)
            ?: return interrupt("Gait channels missing, invalid, clipped or saturated; repeat calibration.")
        val (forefeet, boards) = channels
        val dt = if (lastT == null) 0.0 else (t - lastT!!) / 1e6
        lastT = t

        when (state) {
            "forefoot_unloaded", "forefoot_loaded" -> captureForefeet(forefeet, t)
            "standing" -> captureStanding(boards, t)
            else -> {
                if (segments != null) {
                    val angle = estimateAngle(boards, dt)
                    if (state in RUNNING) {
                        angleMin = if (angleMin == null) angle else min(angleMin!!, angle)
                        angleMax = if (angleMax == null) angle else max(angleMax!!, angle)
                        for (side in listOf("right", "left")) {
                            updateContact(side, forefeet[side]!!, t)
                            if (state == "interrupted") break
                        }
                    }
                }
            }
        }
        return snapshot()
    }

    private fun captureForefeet(forefeet: Map<String, Int>, t: Long) {
        capture.add(Pair(t, forefeet))
        progress = minOf(1.0, (t - capture[0].first) / 2e6, capture.size / 30.0)
        if (progress < 1.0) return

        val values = mutableMapOf<String, Baseline>()
        for (side in listOf("right", "left")) {
            @Suppress("UNCHECKED_CAST")
            val readings = capture.map { (it.second as Map<String, Int>)[side]!! }
            val center = DspMath.medianInt(readings)
            val noise = DspMath.madInt(readings, center)
            values[side] = Baseline(center, noise)
        }

        if (state == "forefoot_unloaded") {
            baselines = values
        } else {
            val thres = mutableMapOf<String, Threshold>()
            for (side in listOf("right", "left")) {
                val loaded = values[side]!!
                val unloaded = baselines!![side]!!
                val delta = loaded.center - unloaded.center
                val noise = max(loaded.noise, unloaded.noise)

                if (abs(delta) < max(50.0, 6.0 * noise) ||
                    noise > max(12.0, 0.08 * abs(delta)) ||
                    loaded.center == 0.0 || loaded.center == 4095.0
                ) {
                    state = "setup"
                    progress = 0.0
                    capture.clear()
                    reason = "Forefoot readings overlap or are noisy; repeat both forefoot captures."
                    return
                }
                val dir = if (delta > 0) 1 else -1
                thres[side] = Threshold(unloaded.center + 0.65 * delta, unloaded.center + 0.35 * delta, dir)
            }
            thresholds = thres
        }
        state = "setup"
        capture.clear()
        reason = null
    }

    private fun captureStanding(boards: List<Pair<List<Double>, List<Double>>>, t: Long) {
        val stable = boards.all { (accel, gyro) ->
            val aMag = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
            val gMag = sqrt(gyro[0] * gyro[0] + gyro[1] * gyro[1] + gyro[2] * gyro[2])
            aMag in GRAVITY_MIN_G..GRAVITY_MAX_G && gMag <= GYRO_NOISE_DPS
        }
        if (!stable) {
            capture.clear()
            progress = 0.0
            reason = "Stand still to restart gait standing calibration."
            return
        }
        capture.add(Pair(t, boards))
        progress = minOf(1.0, (t - capture[0].first) / 3e6, capture.size / 60.0)
        if (progress < 1.0) return

        val segs = mutableListOf<Segment>()
        val cfg = config!!

        for ((index, name) in listOf("thigh", "shin").withIndex()) {
            @Suppress("UNCHECKED_CAST")
            val readings = capture.map { (it.second as List<Pair<List<Double>, List<Double>>>)[index] }
            for (axis in 0..2) {
                if (DspMath.pstdev(readings.map { it.first[axis] }) > ACCEL_NOISE_G) {
                    capture.clear()
                    progress = 0.0
                    reason = "Movement detected; stand still for gait calibration."
                    return
                }
            }
            val accelMean = List(3) { axis -> DspMath.mean(readings.map { it.first[axis] }) }
            val gyroMean = List(3) { axis -> DspMath.mean(readings.map { it.second[axis] }) }
            @Suppress("UNCHECKED_CAST")
            val axisConfig = cfg[name + "_axis"] as Map<String, Any>
            val axisIdx = (axisConfig["index"] as Number).toInt()
            val axisSign = (axisConfig["sign"] as Number).toInt()

            var sumOtherSq = 0.0
            for (j in 0..2) {
                if (j != axisIdx) sumOtherSq += accelMean[j] * accelMean[j]
            }
            if (sqrt(sumOtherSq) < PLANE_MIN_G) {
                state = "setup"
                capture.clear()
                progress = 0.0
                reason = "Gravity is parallel to a selected hinge; check signed axes."
                return
            }
            val tilt = DspMath.gravityTilt(accelMean, axisIdx, axisSign)
            segs.add(Segment(tilt, tilt, gyroMean))
        }
        segments = segs
        state = "ready"
        capture.clear()
        reason = null
    }

    private fun estimateAngle(boards: List<Pair<List<Double>, List<Double>>>, dt: Double): Double {
        val segs = segments!!
        val cfg = config!!
        val boardNames = listOf("thigh", "shin")

        for (i in 0..1) {
            val segment = segs[i]
            val name = boardNames[i]
            val (accel, gyro) = boards[i]
            @Suppress("UNCHECKED_CAST")
            val axisConfig = cfg[name + "_axis"] as Map<String, Any>
            val axisIdx = (axisConfig["index"] as Number).toInt()
            val axisSign = (axisConfig["sign"] as Number).toInt()

            segment.tilt += axisSign * (gyro[axisIdx] - segment.bias[axisIdx]) * dt
            val magnitude = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
            var sumOtherSq = 0.0
            for (j in 0..2) {
                if (j != axisIdx) sumOtherSq += accel[j] * accel[j]
            }
            val projection = sqrt(sumOtherSq)

            if (magnitude in GRAVITY_MIN_G..GRAVITY_MAX_G && projection >= PLANE_MIN_G) {
                val measuredTilt = DspMath.gravityTilt(accel, axisIdx, axisSign)
                segment.tilt += (1.0 - exp(-dt / FILTER_TAU_S)) * DspMath.wrap(measuredTilt - segment.tilt)
            }
        }
        return DspMath.wrap((segs[0].tilt - segs[0].reference) - (segs[1].tilt - segs[1].reference))
    }

    private fun updateContact(side: String, reading: Int, t: Long) {
        val thresh = thresholds?.get(side) ?: return
        var candidate = contacts[side]
        if ((reading - thresh.on) * thresh.direction >= 0) {
            candidate = true
        } else if ((reading - thresh.off) * thresh.direction <= 0) {
            candidate = false
        }
        if (candidate == null) return

        if (candidate != candidates[side]) {
            candidates[side] = candidate
            candidateT[side] = t
        }

        val candT = candidateT[side]
        if (candidate == contacts[side] || candT == null || (t - candT) / 1e6 < CONTACT_DWELL_S) {
            return
        }

        val eventT = candT
        val previous = contacts[side]
        contacts[side] = candidate

        val contactSince = contactT[side]
        if (previous != null && contactSince != null) {
            forefootTimes[side]!![previous]!!.add((eventT - contactSince) / 1e6)
        }
        contactT[side] = if (previous != null) eventT else null

        if (!candidate) {
            armed[side] = true
        } else if (armed[side] == true) {
            armed[side] = false
            if (lastEvent != null && lastEvent!!.first == side) {
                interrupt("Repeated same-side forefoot event; gait alternation lost. Repeat calibration.")
                return
            }
            if (lastEvent != null && eventT <= lastEvent!!.second) {
                interrupt("Simultaneous forefoot events cannot establish gait timing. Repeat calibration.")
                return
            }
            steps[side] = steps[side]!! + 1
            if (lastEvent != null) {
                stepTimes[side]!!.add((eventT - lastEvent!!.second) / 1e6)
            }
            val sidePrev = sideEvent[side]
            if (sidePrev != null) {
                strideTimes[side]!!.add((eventT - sidePrev) / 1e6)
            }
            sideEvent[side] = eventT
            lastEvent = Pair(side, eventT)
        }
    }
}
