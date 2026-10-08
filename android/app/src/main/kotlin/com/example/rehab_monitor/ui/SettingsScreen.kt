package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.*
import kotlinx.coroutines.*

internal class SettingsScreenState(private val loadSettings: suspend () -> AppSettings,
    private val saveSettings: suspend (AppSettings) -> AppSettings) {
    var settings by mutableStateOf(AppSettings()); private set
    var targets by mutableStateOf(mapOf("squat" to "10", "sit_to_stand" to "10")); private set
    var loading by mutableStateOf(true); private set
    var saving by mutableStateOf(false); private set
    var capturing by mutableStateOf(false); private set
    var sawCapture by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    var targetFeedback by mutableStateOf(false); private set
    var unsaved by mutableStateOf<AppSettings?>(null); private set
    private var captureStart: RehabAnalytics? = null
    private var success = "Settings saved"
    val busy get() = loading || saving || capturing
    val saveEnabled get() = !busy && error == null && targets.values.all { validTarget(it) != null }
    fun editTarget(id: String, text: String) { targets = targets + (id to text) }
    fun validTarget(text: String): Int? = text.trim().takeIf { it.matches(Regex("[0-9]+")) }?.toIntOrNull()?.takeIf { it in 1..1000 }
    suspend fun load() {
        loading = true; error = null
        try {
            settings = loadSettings()
            targets = settings.repTargets.mapValues { it.value.toString() }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Settings unavailable. Retry loading."
        } finally { loading = false }
    }
    private suspend fun save(candidate: AppSettings, successMessage: String, forTargets: Boolean = false) {
        if (busy) return
        saving = true; unsaved = candidate; error = null; message = null; targetFeedback = forTargets; success = successMessage
        try { settings = saveSettings(candidate); unsaved = null; message = successMessage }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Settings not saved. Retry saving."
        } finally { saving = false }
    }
    suspend fun saveLeg(leg: String) { if (error == null) save(settings.copy(injuredLeg = leg), "Injured leg saved") }
    suspend fun saveTargets() {
        if (!saveEnabled) return
        save(settings.copy(repTargets = targets.mapValues { validTarget(it.value)!! }), "Repetition targets saved", true)
    }
    suspend fun saveBaseline(zero: Map<String, Any?>) { save(settings.copy(heelZero = validateHeelZero(zero)), "Baseline saved") }
    suspend fun retry() {
        val candidate = unsaved
        if (candidate != null) save(candidate, success, targetFeedback)
        else if (error == "Settings unavailable. Retry loading.") load()
        else error = null
    }
    fun beginCapture(current: RehabAnalytics?) {
        capturing = true; sawCapture = false; captureStart = current; error = null; message = null; targetFeedback = false
    }
    // Called synchronously for every connection transition, including command responses before a UI frame.
    fun observeCapture(sensor: WearableState): Map<String, Any?>? {
        if (!capturing) return null
        val snapshot = sensor.analytics
        if (sensor.status != WearableStatus.live || sensor.commandError != null || snapshot?.state == RehabState.interrupted) {
            capturing = false; error = sensor.commandError ?: "Capture stopped. Reconnect and retry."
        } else {
            if (snapshot?.state == RehabState.heelZero && snapshot !== captureStart) sawCapture = true
            else if (sawCapture && snapshot != null && snapshot.state != RehabState.heelZero) {
                capturing = false
                if (snapshot.state == RehabState.setup && snapshot.heelZero != null && snapshot.progress == 1.0) return snapshot.heelZero
                error = snapshot.reason ?: "Capture failed. Keep both sensors unloaded and retry."
            }
        }
        return null
    }
    fun captureAcknowledged(sensor: WearableState) {
        if (!capturing) return
        if (sensor.commandError != null) { capturing = false; error = sensor.commandError }
        else if (!sawCapture) { capturing = false; error = sensor.analytics?.reason ?: "Capture did not start. Retry capture." }
    }
}

@Composable fun SettingsScreen(connection: WearableController, store: RehabStore,
    onRegistrationChanged: (Boolean) -> Unit = {}, onRouteChanged: () -> Unit = {}) {
    val form = remember(connection, store) { SettingsScreenState(store::loadSettings, store::saveSettings) }
    LaunchedEffect(form) { form.load() }
    RouteConnectionEffect(connection)
    SettingsRouteContent(connection, form,
        { ReferenceScreenState(exerciseNames.keys.first(), store::loadReferences, store::saveReference) },
        onRegistrationChanged, onRouteChanged)
}

@Composable internal fun SettingsRouteContent(connection: WearableController, form: SettingsScreenState,
    referenceForm: () -> ReferenceScreenState, onRegistrationChanged: (Boolean) -> Unit = {}, onRouteChanged: () -> Unit = {}) {
    var registration by remember { mutableStateOf(false) }
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    val registrationChanged by rememberUpdatedState(onRegistrationChanged)
    SideEffect { registrationChanged(registration) }
    DisposableEffect(Unit) { onDispose { registrationChanged(false) } }
    if (registration) {
        val reference = remember(connection, form) { referenceForm() }
        val returning = remember { InlineReferenceReturnState() }
        LaunchedEffect(reference) { reference.load() }
        val busy = reference.loading || reference.saving || sensor.commandPending
        fun leaveReference() {
            scope.launch {
                if (returning.leave(connection, reference.loading || reference.saving)) {
                    registration = false; onRouteChanged()
                }
            }
        }
        BackHandler { leaveReference() }
        OutlinedButton(onClick = { leaveReference() },
            enabled = returning.canLeave(connection, busy),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Back to Settings") }
        returning.error?.let { StatusText(it) }
        ReferenceContent(connection, reference)
    } else {
        SettingsContent(connection, form, onRegister = {
            if (!form.busy && !connection.state.value.commandPending) {
                registration = true; onRouteChanged()
            }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsContent(connection: WearableController, form: SettingsScreenState, onRegister: (() -> Unit)? = null) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val busy = form.busy || sensor.commandPending
    DisposableEffect(connection, form) {
        val listener: (WearableState) -> Unit = { state ->
            form.observeCapture(state)?.let { baseline -> scope.launch(start = CoroutineStart.UNDISPATCHED) { form.saveBaseline(baseline) } }
        }
        connection.addListener(listener)
        onDispose { connection.removeListener(listener) }
    }
    fun submitTargets() { if (!sensor.commandPending) { focus.clearFocus(); scope.launch { form.saveTargets() } } }
    @Composable fun feedback(forTargets: Boolean) {
        if (form.targetFeedback == forTargets) {
            form.message?.let { StatusText(it) }
            form.error?.let {
                StatusText(it)
                TextButton(onClick = { scope.launch { form.retry() } }, enabled = !busy) {
                    Text(if (form.unsaved != null) "Retry saving" else if (it == "Settings unavailable. Retry loading.") "Retry loading" else "Retry capture")
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (onRegister != null) {
            Text("Record healthy-leg exercise references for Squat and Sit-to-stand.")
            FilledTonalButton(onClick = onRegister, enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Register exercise") }
            Spacer(Modifier.height(8.dp))
        }
        Text("Injured leg", style = MaterialTheme.typography.titleLarge)
        Text("Choose the leg to highlight during exercises. You can change it anytime.")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("left", "right").forEachIndexed { index, leg ->
                SegmentedButton(selected = form.settings.injuredLeg == leg,
                    onClick = { scope.launch { form.saveLeg(leg) } }, enabled = !busy && form.error == null,
                    shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(leg.replaceFirstChar { it.uppercase() }) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Repetition targets", style = MaterialTheme.typography.titleLarge)
        Text("Each exercise stops automatically at its target. Changes apply to new exercises.")
        exerciseNames.forEach { (id, name) ->
            val value = form.targets.getValue(id)
            val invalid = form.validTarget(value) == null
            OutlinedTextField(value, { form.editTarget(id, it) }, enabled = !busy && form.error == null,
                label = { Text("$name repetitions") }, isError = invalid,
                supportingText = { Text(if (invalid) "Enter a whole number from 1 to 1000." else "1–1000 repetitions") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (id == "squat") ImeAction.Next else ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitTargets() }), singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("$id-rep-target"))
        }
        FilledTonalButton(onClick = { submitTargets() }, enabled = form.saveEnabled && !sensor.commandPending,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Save targets") }
        feedback(true)
        Spacer(Modifier.height(8.dp))
        Text("Heel-signal setup", style = MaterialTheme.typography.titleLarge)
        Text("Percentages show each heel’s share of the sensor signal. They do not measure body-weight percentage.")
        Text(if (form.settings.heelZero == null) "Capture an unloaded baseline once before using percentages."
            else "Unloaded baseline saved for future sessions. Recapture if the sensor placement changes.")
        Text(sensor.message)
        OutlinedButton(onClick = { scope.launch { if (sensor.active) connection.disconnect() else connection.connect() } }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (sensor.active) "Disconnect wearable" else "Connect wearable") }
        Text("Remove all pressure from both heel sensors, then hold them still for 2 seconds.")
        Button(onClick = {
            form.beginCapture(connection.state.value.analytics)
            scope.launch { connection.sendSessionCommand("heel_zero"); form.captureAcknowledged(connection.state.value) }
        }, enabled = !busy && sensor.status == WearableStatus.live && sensor.latest?.fsrLeft != null && form.error == null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Capture unloaded sensors") }
        if (form.capturing) {
            if (form.sawCapture) LinearProgressIndicator(progress = { sensor.analytics?.progress?.toFloat() ?: 0f }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            StatusText("Capturing… keep both sensors unloaded.")
        }
        if (form.loading || form.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        feedback(false)
    }
}
