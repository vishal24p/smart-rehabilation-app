package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rehab_monitor.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.floor

internal fun sessionZeroNumber(progress: Double) = (3 - floor(progress.coerceIn(0.0, 1.0) * 3).toInt()).coerceIn(1, 3)

internal fun workoutThighSnapshot(live: ThighAnalytics?, completedAttempt: WorkoutAttempt?): ThighAnalytics? {
    val result = completedAttempt?.result ?: return live
    return ThighAnalytics(if (result.outcome == "interrupted") "interrupted" else "ended", completedAttempt.exerciseId,
        reason = live?.reason, tiltDeg = live?.tiltDeg, referencePeakDeg = result.referencePeakDeg,
        latestPeakDeg = result.latestPeakDeg, differenceDeg = result.differenceDeg,
        repetitions = result.repetitions, result = result)
}

internal class InlineReferenceReturnState {
    var returning by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    fun canLeave(connection: WearableController, busy: Boolean) = !busy && !returning && !connection.state.value.commandPending
    suspend fun leave(connection: WearableController, busy: Boolean): Boolean {
        if (!canLeave(connection, busy)) return false
        returning = true; error = null
        return try {
            if (connection.state.value.thigh?.state in setOf("zeroing", "recording", "reference_ready")) {
                connection.sendSessionCommand("thigh_cancel")
                if (connection.state.value.commandError != null) return false
                if (connection.state.value.thigh?.state in setOf("zeroing", "recording", "reference_ready")) {
                    error = "Recording not cancelled. Retry returning."
                    return false
                }
            }
            true
        } finally { returning = false }
    }
}

@Composable fun SessionZeroCountdown(progress: Double) {
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Setting session zero", style = MaterialTheme.typography.titleLarge)
        Text(sessionZeroNumber(progress).toString(), fontSize = 80.sp, fontWeight = FontWeight.SemiBold)
        Text("Stand still")
    }
}

@Composable fun ThighSessionPanel(connection: WearableController, exerciseId: String,
    reference: ExerciseReference?, repTarget: Int? = null,
    onStart: (suspend () -> Boolean)? = null, onEnd: (suspend () -> Boolean)? = null,
    store: RehabStore? = null, hasAttempt: Boolean = false, busy: Boolean = false,
    needsRetry: Boolean = false, canChoose: Boolean = true, error: String? = null,
    onRetry: (() -> Unit)? = null, onReturn: (() -> Unit)? = null,
    onReferenceChanged: ((ExerciseReference?) -> Unit)? = null,
    completedAttempt: WorkoutAttempt? = null) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    val managed = onStart != null
    var savedReference by remember(exerciseId) { mutableStateOf(reference) }
    var loading by remember(exerciseId, store) { mutableStateOf(store != null) }
    var loadError by remember(exerciseId) { mutableStateOf<String?>(null) }
    var reload by remember(exerciseId) { mutableIntStateOf(0) }
    var began by remember(exerciseId) { mutableStateOf(false) }
    var starting by remember(exerciseId) { mutableStateOf(false) }
    var settingReference by remember(exerciseId) { mutableStateOf(false) }
    val referenceReturn = remember(exerciseId) { InlineReferenceReturnState() }
    LaunchedEffect(reference) { savedReference = reference }
    LaunchedEffect(store, exerciseId, reload) {
        if (store != null) {
            loading = true; loadError = null
            try { savedReference = store.loadReferences().firstOrNull { it.exerciseId == exerciseId }; onReferenceChanged?.invoke(savedReference) }
            catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                loadError = "Reference unavailable. Retry loading."
            } finally { loading = false }
        }
    }
    val snapshot = sensor.thigh
    LaunchedEffect(hasAttempt, busy, needsRetry, snapshot, starting, completedAttempt) {
        if (managed && began && !starting && !hasAttempt && !busy && !needsRetry && snapshot?.result == null && completedAttempt == null) began = false
    }
    if (settingReference && store != null) {
        val form = remember(connection, store, exerciseId) { ReferenceScreenState(exerciseId, store::loadReferences, store::saveReference) }
        LaunchedEffect(form) { form.load() }
        RouteConnectionEffect(connection, disconnectOnDispose = false)
        fun leaveReference() {
            scope.launch {
                if (referenceReturn.leave(connection, busy || starting || form.loading || form.saving)) {
                    settingReference = false; reload++
                }
            }
        }
        // Consume Back while work is pending, using the same decision as the visible Return button.
        BackHandler { leaveReference() }
        OutlinedButton(onClick = { leaveReference() },
            enabled = referenceReturn.canLeave(connection, busy || starting || form.loading || form.saving),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Return to exercise") }
        referenceReturn.error?.let { StatusText(it) }
        ReferenceContent(connection, form)
        return
    }
    val current = workoutThighSnapshot(snapshot?.takeIf { it.exerciseId == exerciseId && (!managed || began ||
        (it.state == "interrupted" && it.result == null) || (starting && it.state in setOf("zeroing", "active"))) }, completedAttempt)
    val state = current?.state
    val pending = sensor.commandPending || starting || busy || referenceReturn.returning
    val live = sensor.status == WearableStatus.live
    val hasThigh = sensor.latest?.thighAccel != null
    val running = state in setOf("zeroing", "active")
    val result = current?.result
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Thigh movement · not knee angle")
        Column(Modifier.clearAndSetSemantics { contentDescription = "Completed repetitions: ${current?.repetitions ?: 0}${if (managed && repTarget != null) " of $repTarget" else ""}" }) {
            Text("Repetitions")
            Text("${current?.repetitions ?: 0}${if (managed && repTarget != null) " / $repTarget" else ""}", style = MaterialTheme.typography.displaySmall)
        }
        if (loading) CircularProgressIndicator()
        if (loadError != null) {
            StatusText(loadError!!)
            TextButton(onClick = { reload++ }, enabled = !pending) { Text("Retry loading reference") }
        } else if (!loading && savedReference == null) {
            Text("Counting has not started. Set a movement reference first.")
            FilledTonalButton(onClick = { settingReference = true }, enabled = !pending && store != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Set movement reference") }
        } else if (savedReference != null) {
            ThighMetric("Saved range", savedReference!!.peakDeg)
            if (state == "zeroing") SessionZeroCountdown(current!!.zeroProgress)
            if (state == "active" && current.reason == null) StatusText("Zero set. Begin your exercise.")
            current?.reason?.let { StatusText(it) }
            sensor.commandError?.let { StatusText(it) }
            error?.let {
                StatusText(it)
                if (needsRetry) TextButton(onClick = { onRetry?.invoke() }, enabled = !busy && onRetry != null) { Text("Retry saving") }
            }
            if (live && !hasThigh) Text("Thigh readings unavailable. Check the sensor.")
            result?.let { StatusText(when (it.outcome) {
                "target_reached" -> "Exercise completed"
                "ended_early" -> "Exercise ended early"
                else -> "Exercise interrupted"
            }) }
            if (!managed || (!began && completedAttempt == null)) Button(onClick = {
                starting = true
                scope.launch {
                    try {
                        began = if (onStart != null) onStart() else {
                            connection.sendSessionCommand("thigh_session_begin", buildMap {
                                put("exercise_id", exerciseId); put("reference", savedReference!!.toJson())
                                if (repTarget != null) put("rep_target", repTarget)
                            })
                            connection.state.value.commandError == null
                        }
                    } finally { starting = false }
                }
            }, enabled = !loading && loadError == null && live && hasThigh && !pending && !running && (!managed || canChoose),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Start exercise") }
            if (running) OutlinedButton(onClick = { scope.launch {
                if (onEnd != null) onEnd() else connection.sendSessionCommand(if (state == "active") "thigh_session_end" else "thigh_cancel")
            } }, enabled = !pending, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (state == "active") "End exercise" else "Cancel") }
            HorizontalDivider()
            ThighMetric("Thigh tilt", current?.tiltDeg)
            ThighMetric("Latest range", current?.latestPeakDeg)
            ThighMetric("Reference difference", current?.differenceDeg)
            if (managed && (began || completedAttempt != null) && !hasAttempt) Button(onClick = { onReturn?.invoke() }, enabled = !pending && !needsRetry && onReturn != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Return to session") }
            if (busy) StatusText("Saving exercise…")
        }
    }
}

@Composable private fun ThighMetric(label: String, value: Double?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.Top) {
        Text(label, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text(degrees(value), fontWeight = FontWeight.SemiBold)
    }
}
