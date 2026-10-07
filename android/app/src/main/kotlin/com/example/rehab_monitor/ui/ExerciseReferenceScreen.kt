package com.example.rehab_monitor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.rehab_monitor.*
import kotlinx.coroutines.*
import java.time.Instant

internal class ReferenceScreenState(
    initialExerciseId: String,
    private val loadReferences: suspend () -> List<ExerciseReference>,
    private val saveReference: suspend (ExerciseReference) -> ExerciseReference,
) {
    var exerciseId by mutableStateOf(initialExerciseId)
    var references by mutableStateOf<Map<String, ExerciseReference>>(emptyMap()); private set
    var loading by mutableStateOf(true); private set
    var saving by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set

    suspend fun load() {
        loading = true; error = null
        try { references = loadReferences().associateBy { it.exerciseId } }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "References unavailable. Retry loading."
        } finally { loading = false }
    }
    fun choose(id: String) { exerciseId = id; message = null }
    fun begin() { message = null }
    suspend fun save(peak: Double): Boolean {
        if (saving) return false
        saving = true; error = null; message = null
        return try {
            val reference = ExerciseReference.fromJson(ExerciseReference(exerciseId, peak, peak, 10.0, utcString(Instant.now())).toJson())
            val saved = saveReference(reference)
            references = references + (saved.exerciseId to saved); message = "Reference saved"
            true
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Reference not saved. Previous reference kept. Retry saving."
            false
        } finally { saving = false }
    }
}

@Composable fun ExerciseReferenceScreen(connection: WearableController, store: RehabStore,
    exerciseId: String? = null, disconnectOnDispose: Boolean = true) {
    val form = remember(connection, store, exerciseId) { ReferenceScreenState(exerciseId ?: exerciseNames.keys.first(), store::loadReferences, store::saveReference) }
    LaunchedEffect(form) { form.load() }
    RouteConnectionEffect(connection, disconnectOnDispose)
    ReferenceContent(connection, form)
}

// Screens live in the app's scroll container; embedded recorders use their parent's scroll container too.
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReferenceContent(connection: WearableController, form: ReferenceScreenState) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    val current = sensor.thigh?.takeIf { it.exerciseId == form.exerciseId }
    val state = current?.state
    val capturing = state in setOf("zeroing", "recording", "reference_ready")
    val pending = sensor.commandPending || form.saving
    val live = sensor.status == WearableStatus.live
    val available = sensor.latest?.thighAccel != null
    val saved = form.references[form.exerciseId]
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text("Register exercise", style = MaterialTheme.typography.titleLarge)
        Text("Place the sensor on your healthy thigh. Record one complete movement.")
        ExposedDropdownMenuBox(expanded && !capturing && !pending, onExpandedChange = { if (!capturing && !pending) expanded = it }) {
            OutlinedTextField(value = exerciseNames.getValue(form.exerciseId), onValueChange = {}, readOnly = true,
                enabled = !capturing && !pending, label = { Text("Exercise") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable))
            ExposedDropdownMenu(expanded && !capturing && !pending, onDismissRequest = { expanded = false }) {
                exerciseNames.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { form.choose(id); expanded = false }) }
            }
        }
        if (form.loading) CircularProgressIndicator()
        else Text(if (saved == null) "Not recorded" else "Saved reference: ${degrees(saved.peakDeg)}", style = MaterialTheme.typography.titleMedium)
        form.message?.let { StatusText(it) }
        form.error?.let {
            StatusText(it)
            if (!capturing) TextButton(onClick = { scope.launch { form.load() } }, enabled = !form.loading && !pending) { Text("Retry loading references") }
        }
        Text(if (live) "Wearable connected" else sensor.message)
        Button(onClick = { scope.launch { if (live) connection.disconnect() else connection.connect(scaleConfirmed = true) } },
            enabled = !pending && (live || !sensor.active), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (live) "Disconnect wearable" else "Connect wearable")
        }
        if (live && !available) Text("Thigh readings unavailable. Check the sensor.")
        if (state == "zeroing") SessionZeroCountdown(current!!.zeroProgress)
        if (state == "recording") {
            if (current?.reason == null) StatusText(if (current?.recordedPeakDeg == null)
                "Zero set. Perform one complete movement and return standing." else "Movement captured. Ready to finish.")
            Text("Thigh tilt: ${degrees(current?.tiltDeg)}")
            Text("Captured range: ${degrees(current?.recordedPeakDeg)}")
        }
        current?.reason?.let { StatusText(it) }
        sensor.commandError?.let { StatusText(it) }
        if (!capturing) Button(onClick = {
            form.begin(); scope.launch { connection.sendSessionCommand("thigh_reference_begin", mapOf("exercise_id" to form.exerciseId)) }
        }, enabled = live && available && !pending && !form.loading && form.error == null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (saved == null) "Record reference" else "Re-record reference") }
        if (state == "recording") Button(onClick = { scope.launch { connection.sendSessionCommand("thigh_reference_finish") } },
            enabled = !pending && live && current?.recordedPeakDeg != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Finish recording") }
        if (state == "reference_ready" && current?.recordedPeakDeg != null) {
            Text("Recorded range: ${degrees(current.recordedPeakDeg)}", style = MaterialTheme.typography.headlineSmall)
            Button(onClick = { scope.launch { if (form.save(current.recordedPeakDeg)) connection.sendSessionCommand("thigh_cancel") } },
                enabled = !pending && live, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Save reference") }
        }
        if (capturing) OutlinedButton(onClick = { scope.launch { connection.sendSessionCommand("thigh_cancel") } }, enabled = !pending,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Cancel recording") }
        if (form.saving) StatusText("Saving reference…")
    }
}

@Composable internal fun RouteConnectionEffect(connection: WearableController, disconnectOnDispose: Boolean = true) {
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    DisposableEffect(owner, connection) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) scope.launch { connection.disconnect() } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(connection, disconnectOnDispose) {
        try { awaitCancellation() }
        finally { if (disconnectOnDispose) withContext(NonCancellable) { connection.disconnect() } }
    }
}

@Composable internal fun StatusText(text: String) { Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
internal fun degrees(value: Double?) = value?.let { String.format(java.util.Locale.US, "%.1f°", it) } ?: "—"
