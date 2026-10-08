package com.example.rehab_monitor.ui

import androidx.compose.runtime.*
import com.example.rehab_monitor.*
import kotlinx.coroutines.CancellationException
import java.util.Locale

internal class GaitSessionState(
    private val connection: WearableController,
    private val loadBaseline: suspend () -> GaitReference?,
    private val saveBaseline: suspend (GaitReference) -> GaitReference,
) {
    var distance by mutableStateOf("")
    var tolerance by mutableStateOf("20")
    var thighAxis by mutableStateOf<Int?>(null); private set
    var shinAxis by mutableStateOf<Int?>(null); private set
    var thighSign by mutableStateOf<Int?>(null); private set
    var shinSign by mutableStateOf<Int?>(null); private set
    var rangesConfirmed by mutableStateOf(false); private set
    var mountingConfirmed by mutableStateOf(false); private set
    var mappingConfirmed by mutableStateOf(false); private set
    var configured by mutableStateOf(false); private set
    var baseline by mutableStateOf<GaitReference?>(null); private set
    var loading by mutableStateOf(true); private set
    var loadFailed by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    private var frozenSummary by mutableStateOf<GaitSummary?>(null)
    private var request = 0
    private var disposed = false
    private var loadBusy = false
    private val sensor get() = connection.state.value
    val analytics get() = gaitPanelAnalytics(sensor)?.let { it.copy(summary = it.summary ?: frozenSummary) }
    val state get() = analytics?.state ?: "setup"
    val walking get() = state in setOf("recording", "active")
    val calibrating get() = state in setOf("forefoot_unloaded", "forefoot_loaded", "standing")
    val enabled get() = !disposed && sensor.status == WearableStatus.live && sensor.latest != null && !sensor.commandPending
    val editable get() = !disposed && !walking && !calibrating && !sensor.commandPending && !saving
    val channelsPresent get() = sensor.latest?.thighAccel != null && sensor.latest?.shinAccel != null && sensor.latest?.fsrLeft != null
    val setupValid get() = channelsPresent && rangesConfirmed && mountingConfirmed && mappingConfirmed &&
        thighAxis in 0..2 && shinAxis in 0..2 && thighSign in setOf(1, -1) && shinSign in setOf(1, -1)
    val canCalibrate get() = enabled && editable && configured
    val startEnabled get() = enabled && editable && configured && state in setOf("ready", "ended", "reference_ready") &&
        !loading && !loadFailed && positive(distance) != null && positive(tolerance, 100.0) != null
    val comparisonEnabled get() = startEnabled && baseline != null
    val saveEnabled get() = editable && !loading && !loadFailed && state == "reference_ready" &&
        analytics?.referencePreview?.let { it.recordedAt != baseline?.recordedAt } == true
    private var sensorConditions = Triple(sensor.status, channelsPresent, sensor.gait?.state)
    private val listener: (WearableState) -> Unit = { value ->
        val conditions = Triple(value.status, channelsPresent, value.gait?.state)
        if (conditions != sensorConditions &&
            (value.status != WearableStatus.live || !channelsPresent || value.gait?.state == "interrupted")) invalidate()
        sensorConditions = conditions
        value.gait?.summary?.let { frozenSummary = it }
    }
    init { frozenSummary = sensor.gait?.summary; connection.addListener(listener) }

    private fun invalidate() { configured = false; request++ }
    fun chooseAxis(thigh: Boolean, index: Int) {
        require(index in 0..2)
        if (thigh) thighAxis = index else shinAxis = index
        mountingConfirmed = false; invalidate()
    }
    fun chooseSign(thigh: Boolean, sign: Int) {
        require(sign in setOf(1, -1))
        if (thigh) thighSign = sign else shinSign = sign
        mountingConfirmed = false; invalidate()
    }
    fun confirmRanges(value: Boolean) { rangesConfirmed = value; invalidate() }
    fun confirmMounting(value: Boolean) { mountingConfirmed = value; invalidate() }
    fun confirmMapping(value: Boolean) { mappingConfirmed = value; invalidate() }

    suspend fun configure() {
        if (!enabled || !editable || !setupValid) return
        val current = ++request
        connection.sendSessionCommand("gait_configure", mapOf("ranges_confirmed" to rangesConfirmed,
            "mounting_confirmed" to mountingConfirmed, "forefoot_mapping_confirmed" to mappingConfirmed,
            "thigh_axis" to mapOf("index" to thighAxis, "sign" to thighSign),
            "shin_axis" to mapOf("index" to shinAxis, "sign" to shinSign)))
        if (!disposed && current == request && enabled && setupValid && sensor.commandError == null && sensor.gait?.reason == null) configured = true
    }
    suspend fun calibrate(action: String) {
        require(action in setOf("gait_forefoot_unloaded", "gait_forefoot_loaded", "gait_standing"))
        if (canCalibrate) connection.sendSessionCommand(action)
    }
    suspend fun cancelCalibration() {
        if (!enabled || !calibrating) return
        invalidate()
        connection.sendSessionCommand("gait_cancel")
    }
    suspend fun start(reference: Boolean) {
        if (!startEnabled || (!reference && !comparisonEnabled)) return
        connection.sendSessionCommand(if (reference) "gait_reference_begin" else "gait_session_begin",
            buildMap {
                put("distance_m", positive(distance)!!); put("tolerance_pct", positive(tolerance, 100.0)!!)
                if (!reference) put("reference", baseline!!.toJson())
            })
        if (!disposed && enabled && sensor.commandError == null && sensor.gait?.reason == null && walking) frozenSummary = null
    }
    suspend fun stop() {
        if (enabled && walking) connection.sendSessionCommand(if (state == "recording") "gait_reference_finish" else "gait_session_end")
    }
    suspend fun load() {
        if (disposed || loadBusy || saving) return
        loadBusy = true; loading = true; loadFailed = false; error = null
        try {
            val saved = loadBaseline()
            if (!disposed) baseline = saved?.let { GaitReference.fromJson(it.toJson()) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (!disposed) { loadFailed = true; error = "Could not load baseline. Retry loading before replacing it." }
        } finally { loading = false; loadBusy = false }
    }
    suspend fun savePreview() {
        if (!saveEnabled) return
        val preview = analytics!!.referencePreview!!
        saving = true; error = null
        try {
            val saved = saveBaseline(GaitReference.fromJson(preview.toJson()))
            if (!disposed) baseline = GaitReference.fromJson(saved.toJson())
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (!disposed) error = "Baseline was not saved. Your previous baseline is retained. Retry."
        } finally { saving = false }
    }
    fun dispose() { disposed = true; invalidate(); connection.removeListener(listener) }
}

private fun positive(text: String, maximum: Double = Double.MAX_VALUE): Double? =
    text.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it <= maximum }

internal fun gaitPanelAnalytics(sensor: WearableState): GaitAnalytics? = sensor.gait?.let {
    if (sensor.status == WearableStatus.live && sensor.latest != null) it else it.unavailable(sensor.message)
}
internal fun gaitMetricValue(key: String, value: Number?, walking: Boolean): String = when {
    walking && key in setOf("speed_mps", "average_step_length_m", "average_stride_length_m") -> "After Stop"
    value == null -> "—"
    key.endsWith("_steps") || key.endsWith("_strides") -> value.toInt().toString()
    else -> String.format(Locale.US, "%.2f", value.toDouble())
}
internal fun gaitComparisonText(value: String?) = when (value) {
    "within_reference" -> "Within reference"
    "outside_reference" -> "Outside reference"
    "insufficient_data" -> "Insufficient data — repeat the walk after checking setup and complete strides."
    else -> "Reference walk captured; no comparison made."
}
internal fun gaitDeviationText(value: GaitDeviation) =
    "${gaitMetricLabels.getValue(value.metric)} differs by ${String.format(Locale.US, "%.1f", value.percent)}%."
