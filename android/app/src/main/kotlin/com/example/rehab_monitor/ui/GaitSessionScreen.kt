package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.*
import kotlinx.coroutines.launch

@Composable fun GaitSessionScreen(connection: WearableController, store: RehabStore, onBack: () -> Unit) {
    val form = remember(connection, store) { GaitSessionState(connection, store::loadGait, store::saveGait) }
    LaunchedEffect(form) { form.load() }
    DisposableEffect(form) { onDispose { form.dispose() } }
    RouteConnectionEffect(connection)
    GaitSessionContent(connection, form, onBack)
}

// The shell owns scrolling and insets; this route owns its standalone acquisition.
@Composable internal fun GaitSessionContent(connection: WearableController, form: GaitSessionState, onBack: () -> Unit) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(connection) { mutableStateOf(true) }
    val busy = sensor.commandPending || form.saving
    val back: () -> Unit = { if (!busy) scope.launch { connection.disconnect(); onBack() }; Unit }
    BackHandler(onBack = back)
    val gait = form.analytics
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Back to Home") }
        Text("Gait analysis", style = MaterialTheme.typography.headlineMedium)
        Text("Right thigh and shin IMUs; one FSR under the ball of each foot. Compare a walk with your recorded baseline.")
        Text("A baseline is a reference walk, not proof of healthy gait. Record a new forefoot baseline; heel baselines cannot be used. Keep placement and walking conditions consistent.")
        SensorConnectionControls(connection, scaleConfirmed = true, busy = form.saving)
        if (!form.channelsPresent && sensor.latest != null) Text("Both IMUs and both forefoot signals are required.")
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) { Text("Gait sensor setup") }
        if (expanded) GaitSetup(form)
        if (form.calibrating) {
            LinearProgressIndicator(progress = { gait?.progress?.toFloat() ?: 0f }, modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = "Gait calibration progress" })
            StatusText(when (form.state) {
                "forefoot_unloaded" -> "Keep pressure off both forefoot sensors and hold still."
                "forefoot_loaded" -> "Press both forefoot sensors steadily and hold still."
                else -> "Hold your comfortable upright standing pose still. Movement restarts calibration."
            })
            Text("Hold the instructed position until calibration finishes. Walking starts only when you press Start.")
            TextButton(onClick = { scope.launch { form.cancelCalibration() } }, enabled = form.enabled) { Text("Cancel calibration") }
        }
        gait?.reason?.let { StatusText(it) }
        sensor.commandError?.let { StatusText(it) }
        if (sensor.commandPending) StatusText("Sending gait command…")
        OutlinedTextField(value = form.distance, onValueChange = { form.distance = it }, enabled = form.editable,
            label = { Text("Measured walking distance (m)") }, supportingText = { Text("Enter the actual path distance for this trial.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("gait-distance"))
        OutlinedTextField(value = form.tolerance, onValueChange = { form.tolerance = it }, enabled = form.editable,
            label = { Text("Baseline deviation tolerance (%)") },
            supportingText = { Text("Greater than 0, up to 100. Demo setting, not a clinical cutoff.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("gait-tolerance"))
        Text("Each walk needs at least 10 complete strides per foot for comparison. Start at the beginning of the measured path; press Stop at its end. Pauses are included in trial average speed.")
        if (form.loading) StatusText("Loading saved baseline…")
        form.error?.let { StatusText(it) }
        if (form.loadFailed && !form.loading && form.editable) TextButton(onClick = { scope.launch { form.load() } }) { Text("Retry loading baseline") }
        val baseline = form.baseline
        if (baseline == null && !form.loading && !form.loadFailed) Text("No baseline saved. Record and save a baseline first.")
        if (baseline != null) Text("Saved baseline: ${baseline.recordedAt}\n${baseline.rightStrides} right and ${baseline.leftStrides} left complete strides.")
        if (form.walking) {
            StatusText(if (form.state == "recording") "Baseline walk recording" else "Comparison walk recording")
            Button(onClick = { scope.launch { form.stop() } }, enabled = form.enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Stop walk") }
        } else {
            Button(onClick = { scope.launch { form.start(true) } }, enabled = form.startEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (baseline == null) "Start baseline walk" else "Record replacement baseline") }
            OutlinedButton(onClick = { scope.launch { form.start(false) } }, enabled = form.comparisonEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Start comparison walk") }
        }
        gait?.referencePreview?.takeIf { form.state == "reference_ready" }?.let { preview ->
            Text("Baseline preview — save only if this was your intended reference walk.")
            gaitTimingKeys.forEach { key -> GaitMetric(gaitMetricLabels.getValue(key), gaitMetricValue(key, preview.metrics[key], false)) }
            Button(onClick = { scope.launch { form.savePreview() } }, enabled = form.saveEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(if (form.saving) "Saving baseline…" else if (baseline == null) "Save baseline" else "Replace saved baseline")
            }
        }
        val summary = gait?.summary
        if (gait != null && (form.walking || summary != null)) {
            HorizontalDivider()
            Text(if (form.walking) "Live walk measurements" else if (summary!!.interrupted) "Interrupted walk summary" else "Walk summary",
                style = MaterialTheme.typography.titleMedium)
            if (!form.walking && summary != null) {
                StatusText(gaitComparisonText(summary.comparison))
                summary.deviations.forEach { Text(gaitDeviationText(it)) }
            }
            (if (form.walking) gait.metrics else summary!!.metrics).values.forEach { (key, value) ->
                GaitMetric(gaitMetricLabels.getValue(key), gaitMetricValue(key, value, form.walking))
            }
        }
        Text("Timing uses forefoot loading events, not heel strikes. Forefoot loaded/unloaded durations are local contact proxies, not exact toe-off. True stance, swing and double support are unavailable with forefoot-only FSRs. Lengths are distance-derived averages. Right-leg excursion is a prototype estimate, not a validated knee angle.")
        SensorDetails(connection, gaitMode = true)
    }
}

@Composable private fun GaitSetup(form: GaitSessionState) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoardAxisGuide()
        SignedAxisSelector("Thigh hinge axis", form.thighAxis, mapOf(0 to "X", 1 to "Y", 2 to "Z"), form.editable) { form.chooseAxis(true, it) }
        SignedAxisSelector("Shin hinge axis", form.shinAxis, mapOf(0 to "X", 1 to "Y", 2 to "Z"), form.editable) { form.chooseAxis(false, it) }
        SignedAxisSelector("Thigh axis direction", form.thighSign, mapOf(1 to "Positive (+)", -1 to "Negative (−)"), form.editable) { form.chooseSign(true, it) }
        SignedAxisSelector("Shin axis direction", form.shinSign, mapOf(1 to "Positive (+)", -1 to "Negative (−)"), form.editable) { form.chooseSign(false, it) }
        SetupCheckbox("IMUs use ±2g and ±250°/s; FSR values use 0–4095", "Verify both board ranges and forefoot ADC range.",
            form.rangesConfirmed, form.editable, form::confirmRanges)
        SetupCheckbox("Right-leg mounting and signed axes verified", "Check each board’s markings and physical hinge direction; matching letters alone do not prove alignment.",
            form.mountingConfirmed, form.editable, form::confirmMounting)
        SetupCheckbox("Left/right forefoot labels verified by loading each sensor", "Load each sensor separately and confirm its physical side.",
            form.mappingConfirmed, form.editable, form::confirmMapping)
        OutlinedButton(onClick = { scope.launch { form.configure() } }, enabled = form.enabled && form.editable && form.setupValid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Confirm gait setup") }
        GaitCalibrationAction("Capture unloaded forefeet", "gait_forefoot_unloaded", form)
        Text("With both feet supported, keep pressure off both FSRs for the unloaded capture. Then press both sensors steadily for the loaded capture.")
        GaitCalibrationAction("Capture loaded forefeet", "gait_forefoot_loaded", form)
        GaitCalibrationAction("Calibrate standing", "gait_standing", form)
    }
}

@Composable private fun GaitCalibrationAction(label: String, action: String, form: GaitSessionState) {
    val scope = rememberCoroutineScope()
    OutlinedButton(onClick = { scope.launch { form.calibrate(action) } }, enabled = form.canCalibrate,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
}
@Composable private fun GaitMetric(label: String, value: String) {
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label: ${if (value == "—") "unavailable" else value}" },
        verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(label); Text(value, style = MaterialTheme.typography.titleLarge) }
}
