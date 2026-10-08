package com.example.rehab_monitor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.*
import kotlinx.coroutines.launch
import java.util.Locale

internal class LegacySetupState(private val connection: WearableController) {
    private var ranges by mutableStateOf(false)
    var rangesConfirmed: Boolean
        get() = ranges
        set(value) { if (ranges != value) { ranges = value; invalidate() } }
    var thighAxis by mutableStateOf<Int?>(null); private set
    var shinAxis by mutableStateOf<Int?>(null); private set
    var thighSign by mutableStateOf<Int?>(null); private set
    var shinSign by mutableStateOf<Int?>(null); private set
    var mountingConfirmed by mutableStateOf(false); private set
    var configured by mutableStateOf(false); private set
    private var request = 0
    private var disposed = false
    private val sensor get() = connection.state.value
    val motionPresent get() = sensor.latest?.thighAccel != null && sensor.latest?.shinAccel != null
    val dualHeel get() = sensor.latest?.fsrLeft != null
    val enabled get() = sensor.status == WearableStatus.live && !sensor.commandPending
    val setupValid get() = motionPresent && rangesConfirmed && mountingConfirmed &&
        thighAxis in 0..2 && shinAxis in 0..2 && thighSign in setOf(1, -1) && shinSign in setOf(1, -1)
    val canCalibrateMotion get() = enabled && configured && setupValid
    private var sensorConditions = Triple(sensor.status, motionPresent, sensor.analytics?.state)
    private val listener: (WearableState) -> Unit = { value ->
        val conditions = Triple(value.status, motionPresent, value.analytics?.state)
        if (conditions != sensorConditions && (value.status != WearableStatus.live || !motionPresent ||
            value.analytics?.state in setOf(RehabState.interrupted, RehabState.needsCalibration))) invalidate()
        sensorConditions = conditions
    }
    init { connection.addListener(listener) }

    private fun invalidate() { configured = false; request++ }
    fun chooseAxis(thigh: Boolean, index: Int?) {
        require(index == null || index in 0..2)
        if (thigh) thighAxis = index else shinAxis = index
        mountingConfirmed = false; invalidate()
    }
    fun chooseSign(thigh: Boolean, sign: Int?) {
        require(sign == null || sign in setOf(1, -1))
        if (thigh) thighSign = sign else shinSign = sign
        mountingConfirmed = false; invalidate()
    }
    fun confirmMounting(value: Boolean) { mountingConfirmed = value; invalidate() }
    suspend fun configure() {
        if (disposed || !enabled || !setupValid) return
        val current = ++request
        connection.sendSessionCommand("configure", mapOf("ranges_confirmed" to rangesConfirmed,
            "mounting_confirmed" to mountingConfirmed, "thigh_axis" to mapOf("index" to thighAxis, "sign" to thighSign),
            "shin_axis" to mapOf("index" to shinAxis, "sign" to shinSign)))
        if (!disposed && current == request && sensor.commandError == null &&
            sensor.status == WearableStatus.live && setupValid) configured = true
    }
    fun dispose() { disposed = true; invalidate(); connection.removeListener(listener) }
}

@Composable fun RehabSessionPanel(connection: WearableController, rangesConfirmed: Boolean = false) {
    val form = remember(connection) { LegacySetupState(connection) }
    DisposableEffect(form) { onDispose { form.dispose() } }
    LaunchedEffect(form, rangesConfirmed) { form.rangesConfirmed = rangesConfirmed }
    RehabSessionContent(connection, form)
}

@Composable internal fun RehabSessionContent(connection: WearableController, form: LegacySetupState) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    val analytics = legacyPanelAnalytics(sensor)
    val state = analytics?.state ?: RehabState.setup
    val setup = state in setOf(RehabState.setup, RehabState.interrupted, RehabState.needsCalibration)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sit-to-stand session", style = MaterialTheme.typography.titleLarge)
        Text("Knee bend and detected cycles are prototype estimates. Use only the instructed stand → sit → stand exercise; they are not a clinical assessment.")
        if (sensor.latest != null && !form.motionPresent) Text("Knee metrics need readings from both thigh and shin IMUs. Heel comparison remains available.")
        StatusText(legacyInstructions(state, form.dualHeel))
        analytics?.reason?.let { StatusText(it) }
        sensor.commandError?.let { StatusText(it) }
        if (sensor.commandPending) StatusText("Sending session command…")
        if (state in setOf(RehabState.heelUnloaded, RehabState.heelLoaded, RehabState.standing, RehabState.movement)) {
            LinearProgressIndicator(progress = { analytics?.progress?.toFloat() ?: 0f }, modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = "Calibration progress" })
        }
        if (setup) {
            BoardAxisGuide()
            Text(if (form.rangesConfirmed) "IMU ranges confirmed: ±2g and ±250°/s."
                else "Confirm ±2g and ±250°/s IMU ranges before connecting. Reconnect if needed.")
            val editable = form.enabled && form.motionPresent
            SignedAxisSelector("Thigh hinge axis", form.thighAxis, mapOf(0 to "X", 1 to "Y", 2 to "Z"), editable) { form.chooseAxis(true, it) }
            SignedAxisSelector("Thigh axis direction", form.thighSign, mapOf(1 to "Positive (+)", -1 to "Negative (−)"), editable) { form.chooseSign(true, it) }
            SignedAxisSelector("Shin hinge axis", form.shinAxis, mapOf(0 to "X", 1 to "Y", 2 to "Z"), editable) { form.chooseAxis(false, it) }
            SignedAxisSelector("Shin axis direction", form.shinSign, mapOf(1 to "Positive (+)", -1 to "Negative (−)"), editable) { form.chooseSign(false, it) }
            SetupCheckbox("Mounting and signed axes verified",
                "Both selected axes are parallel to the knee hinge and point to the same physical side. Check each board’s markings; matching letters alone do not prove alignment.",
                form.mountingConfirmed, editable, form::confirmMounting)
            Button(onClick = { scope.launch { form.configure() } }, enabled = form.enabled && form.setupValid,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Confirm setup") }
            LegacyAction(if (form.dualHeel) "Capture unloaded heels" else "Capture unloaded heel", "heel_unloaded", form.enabled, connection)
            LegacyAction(if (form.dualHeel) "Capture loaded heels" else "Capture loaded heel", "heel_loaded", form.enabled, connection)
            Text(if (form.dualHeel) "Keep both heel sensors unloaded for the first capture, then load both steadily for the second. Capture two stable seconds each; no body weight is needed."
                else "Capture unloaded first, then loaded, for two stable seconds each. Heel contact can remain unavailable while motion calibration continues.")
            LegacyAction("Ready for standing reference", "standing", form.canCalibrateMotion, connection)
        }
        if (state == RehabState.movementReady) LegacyAction("Ready for movement check", "movement", form.enabled, connection)
        if (state == RehabState.movement) LegacyAction("Finish movement check", "finish_movement", form.enabled, connection)
        LegacyAction("Start session", "start", form.canCalibrateMotion && state in setOf(RehabState.ready, RehabState.ended), connection)
        if (state == RehabState.active) LegacyAction("End session", "end", form.enabled, connection)
        if (state != RehabState.setup && state != RehabState.active) OutlinedButton(onClick = { scope.launch { connection.sendSessionCommand("retry") } },
            enabled = form.enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Retry calibration") }
        Text("Current metrics", style = MaterialTheme.typography.titleMedium)
        LegacyMetric("Estimated knee bend from standing", legacyNumber(analytics?.angleDeg, "°"))
        LegacyMetric("Detected sit-to-stand cycles", analytics?.cycles?.toString() ?: "—")
        LegacyMetric(if (form.dualHeel) "Right heel sensor contact" else "Heel sensor contact", contact(analytics?.heelContact))
        if (form.dualHeel) LegacyMetric("Left heel sensor contact", contact(analytics?.leftHeelContact))
        if (analytics?.heelSaturated == true) Text("Heel ADC is saturated; changing load magnitude is unavailable.")
        if (analytics?.leftHeelSaturated == true) Text("Left heel ADC is saturated; comparison is unavailable.")
        LegacyMetric("Session ROM", legacyNumber(analytics?.romDeg, "°"))
        LegacyMetric("Last cycle duration", legacyNumber(analytics?.lastCycleS, " s"))
        analytics?.summary?.let { summary ->
            HorizontalDivider()
            Text(if (summary.interrupted) "Interrupted session summary" else "Session summary", style = MaterialTheme.typography.titleMedium)
            Text("${summary.cycles} completed cycles")
            LegacyMetric("Summary ROM", legacyNumber(summary.romDeg, "°"))
            LegacyMetric("Active time", legacyNumber(summary.activeS, " s"))
            if (summary.cycleTimesS.isNotEmpty()) Text("Completed cycle durations: ${summary.cycleTimesS.joinToString(", ") { legacyNumber(it, " s") }}")
            Text("Partial cycles are excluded. Summary stays in memory until a successful new session starts.")
        }
    }
}

@Composable private fun LegacyAction(label: String, action: String, enabled: Boolean, connection: WearableController) {
    val scope = rememberCoroutineScope()
    Button(onClick = { scope.launch { connection.sendSessionCommand(action) } }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
}

@Composable internal fun SetupCheckbox(label: String, description: String, checked: Boolean, enabled: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChecked)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label); Text(description, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SignedAxisSelector(label: String, value: Int?, choices: Map<Int, String>, enabled: Boolean, onSelected: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(value = choices[value] ?: "", onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded && enabled) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded && enabled, onDismissRequest = { expanded = false }) {
            choices.forEach { (choice, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onSelected(choice) }) }
        }
    }
}

@Composable internal fun BoardAxisGuide() {
    val description = "Board axis direction guide. Example board face: positive X right, positive Y up, positive Z out of the face. Negative reverses each arrow. Actual board markings determine axes. Both signed hinge axes must point to the same physical side."
    OutlinedCard(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Board axes · example face")
            Text("+Y ↑", style = MaterialTheme.typography.titleLarge)
            Text("◉ +Z out   → +X", style = MaterialTheme.typography.titleLarge)
            Text("Positive follows the marked arrow; negative reverses it. Use your board’s markings and verify the physical hinge direction.")
        }
    }
}

@Composable private fun LegacyMetric(label: String, value: String) {
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label: ${if (value == "—") "unavailable" else value}" },
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label); Text(value, style = MaterialTheme.typography.headlineSmall)
    }
}

internal fun legacyNumber(value: Double?, unit: String) = value?.let { String.format(Locale.US, "%.1f%s", it, unit) } ?: "—"
internal fun legacyPanelAnalytics(sensor: WearableState): RehabAnalytics? = sensor.analytics?.let {
    if (sensor.status == WearableStatus.live && sensor.latest != null) it else it.unavailable(sensor.message)
}
private fun contact(value: Boolean?) = when (value) { true -> "Pressed"; false -> "Not pressed"; null -> "—" }
private fun legacyInstructions(state: RehabState, dual: Boolean): String = when (state) {
    RehabState.setup -> "Verify setup, capture the heel baselines, then prepare your comfortable upright standing reference."
    RehabState.heelZero -> "Keep both heel sensors free of pressure."
    RehabState.heelUnloaded -> if (dual) "Keep both heel sensors unloaded and still for two seconds." else "Keep the heel sensor unloaded and still for two seconds."
    RehabState.heelLoaded -> if (dual) "Load both heel sensors steadily for two seconds." else "Press the heel sensor steadily for two seconds."
    RehabState.standing -> "Hold your comfortable upright standing pose still for three consecutive seconds. Movement restarts this window."
    RehabState.movementReady -> "Standing reference captured. Get ready for two slow movement trials, starting upright."
    RehabState.movement -> "Hold upright briefly, then perform two slow stand → sit → stand cycles at your own pace. Finish while upright. Calibration cycles do not count."
    RehabState.ready -> "Calibration ready. Start when you are comfortable and ready to exercise."
    RehabState.active -> "Session active. Move at your own pace: stand → sit → stand. Only completed returns count."
    RehabState.ended -> "Session ended. Review the completed cycles below, or start another session with this calibration."
    RehabState.interrupted, RehabState.needsCalibration -> "Readings or calibration were interrupted. Check connection and mounting, then repeat calibration before starting."
}
