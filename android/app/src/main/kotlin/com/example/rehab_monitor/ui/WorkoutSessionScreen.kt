package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.rehab_monitor.*
import kotlinx.coroutines.*
import kotlin.math.abs

@Composable fun WorkoutSessionScreen(controller: WorkoutController, store: RehabStore, onFinished: () -> Unit,
    onRouteChanged: () -> Unit = {}) {
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var exerciseId by remember(controller) { mutableStateOf<String?>(null) }
    var reference by remember(controller, exerciseId) { mutableStateOf<ExerciseReference?>(null) }
    var asking by remember(controller) { mutableStateOf(false) }
    var confirmEnd by remember(controller) { mutableStateOf(false) }
    var finishing by remember(controller) { mutableStateOf(false) }
    LaunchedEffect(controller) { onRouteChanged() }
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.scope.launch(start = CoroutineStart.UNDISPATCHED) { controller.interrupt() }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            controller.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try { controller.interrupt() }
                finally { controller.dispose(); controller.scope.cancel() }
            }
        }
    }
    fun finish() {
        if (finishing || controller.busy || controller.needsRetry) return
        finishing = true
        scope.launch {
            try { if (controller.record?.status == "ended" || controller.finish()) onFinished() }
            finally { finishing = false }
        }
    }
    fun returnExercise() {
        if (controller.busy || controller.needsRetry || controller.connection.state.value.commandPending) { asking = false; return }
        scope.launch {
            try { if (!controller.hasAttempt || controller.endExercise()) { exerciseId = null; onRouteChanged() } }
            finally { asking = false }
        }
    }
    fun exerciseBack() {
        if (asking || controller.busy || controller.needsRetry || controller.connection.state.value.commandPending) return
        asking = true
        if (controller.hasAttempt && controller.connection.state.value.thigh?.state == "active") confirmEnd = true else returnExercise()
    }
    BackHandler { if (exerciseId == null) finish() else exerciseBack() }
    if (confirmEnd) AlertDialog(onDismissRequest = { confirmEnd = false; asking = false },
        title = { Text("End exercise early?") },
        text = { Text("Completed repetitions will be saved. An unfinished repetition will not count.") },
        dismissButton = { TextButton(onClick = { confirmEnd = false; asking = false }) { Text("Keep exercising") } },
        confirmButton = { Button(onClick = { confirmEnd = false; returnExercise() }) { Text("End exercise") } })

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (exerciseId == null) {
            Text("Your session", style = MaterialTheme.typography.headlineMedium)
            Text("Choose an exercise", style = MaterialTheme.typography.headlineMedium)
            Text("Complete one exercise, then choose another or end your session.")
            exerciseNames.forEach { (id, name) ->
                FilledTonalButton(onClick = { if (controller.canChoose) { exerciseId = id; onRouteChanged() } }, enabled = state.canChoose && !finishing,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(name, style = MaterialTheme.typography.titleLarge)
                        Text("${controller.targets[id]} repetitions")
                    }
                }
            }
            if (state.preview?.exercises?.isNotEmpty() == true) {
                Text("Saved exercises", style = MaterialTheme.typography.titleLarge)
                state.preview!!.exercises.forEach { attempt ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(exerciseNames.getValue(attempt.exerciseId), style = MaterialTheme.typography.titleMedium)
                        Text("${workoutOutcome(attempt.result)} · ${attempt.result.repetitions} / ${attempt.result.repTarget}")
                    }
                }
            }
            if (state.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); StatusText("Saving session…") }
            state.error?.let { StatusText(it) }
            if (state.needsRetry) TextButton(onClick = { scope.launch { controller.retry() } }, enabled = !finishing) { Text("Retry saving") }
            OutlinedButton(onClick = { finish() }, enabled = state.canChoose && !finishing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("End session") }
        } else key(exerciseId) {
            val previousAttemptCount = remember { state.preview?.exercises?.size ?: 0 }
            val completedAttempt = state.preview?.exercises?.getOrNull(previousAttemptCount)?.takeIf { it.exerciseId == exerciseId }
            // Dispatch through BackHandler so the inline recorder gets the same cancellation barrier.
            TextButton(onClick = { back?.onBackPressed() ?: exerciseBack() }) { Text("Back to session") }
            Text(exerciseNames.getValue(exerciseId!!), style = MaterialTheme.typography.headlineMedium)
            WorkoutConnection(controller)
            ThighSessionPanel(controller.connection, exerciseId!!, reference, controller.targets[exerciseId],
                onStart = { reference?.let { controller.beginExercise(exerciseId!!, it) } ?: false },
                onEnd = controller::endExercise, store = store,
                hasAttempt = state.hasAttempt, busy = state.busy, needsRetry = state.needsRetry,
                canChoose = state.canChoose, error = state.error,
                onRetry = { scope.launch { controller.retry() } }, onReturn = { exerciseBack() },
                onReferenceChanged = { reference = it }, completedAttempt = completedAttempt)
            HeelPressure(controller.connection, store)
        }
    }
}

@Composable private fun WorkoutConnection(controller: WorkoutController) {
    val connection = controller.connection
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    var help by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusText(when (sensor.status) {
            WearableStatus.idle -> "Ready to connect"
            WearableStatus.connecting -> "Connecting"
            WearableStatus.receiving -> "Waiting for readings"
            WearableStatus.live -> "Live"
            WearableStatus.reconnecting -> "Reconnecting"
            WearableStatus.disconnected -> "Disconnected"
            WearableStatus.error -> "Connection needs attention"
            WearableStatus.unsupported -> "Android app required"
        })
        Button(onClick = { scope.launch { if (sensor.active) controller.interrupt() else connection.connect(scaleConfirmed = true) } },
            enabled = !sensor.commandPending && !controller.busy && sensor.status != WearableStatus.unsupported,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (sensor.active) "Disconnect" else if (sensor.status == WearableStatus.idle) "Connect wearable" else "Retry connection")
        }
        if (sensor.status != WearableStatus.live) Text(sensor.message)
        if (!sensor.active) {
            TextButton(onClick = { help = !help }) { Text("Connection help") }
            if (help) TextButton(onClick = connection::openWifiSettings) { Text("Open Wi-Fi settings") }
        }
    }
}

internal fun heelPressureComparison(sensor: WearableState): String? {
    if (sensor.latest == null) return null
    val left = sensor.analytics?.heelShareLeft ?: return null
    val right = sensor.analytics?.heelShareRight ?: return null
    val larger = maxOf(left, right)
    if (larger <= 0.0) return null
    return if (abs(left - right) <= 0.1 * larger) "Same" else if (left > right) "Left leg more" else "Right leg more"
}

@Composable internal fun HeelPressure(connection: WearableController, store: RehabStore) {
    val sensor by connection.state.collectAsState()
    var leg by remember(store) { mutableStateOf<String?>(null) }
    var error by remember(store) { mutableStateOf<String?>(null) }
    var reload by remember(store) { mutableIntStateOf(0) }
    LaunchedEffect(store, reload) {
        try { leg = store.loadSettings().injuredLeg; error = null }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Could not load injured-leg setting."
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Heel pressure", style = MaterialTheme.typography.titleLarge)
        val pressure = heelPressureComparison(sensor)
        if (pressure != null) StatusText(pressure)
        else Text(if (sensor.latest == null) "No sensors connected"
            else if (sensor.analytics?.heelShareReason == "Capture unloaded and loaded heels first") "Capture unloaded sensors in Settings first"
            else sensor.analytics?.heelShareReason ?: "Capture unloaded sensors in Settings first")
        leg?.let { Text("${if (it == "left") "Left" else "Right"} injured leg") }
        Text("Based on heel sensor signals.")
        error?.let { TextButton(onClick = { reload++ }) { Text("$it Retry") } }
    }
}
