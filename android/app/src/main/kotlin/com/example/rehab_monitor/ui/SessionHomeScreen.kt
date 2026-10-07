package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.WeekFields
import java.util.Locale

internal class SessionHistoryState(
    private val loadSessions: suspend () -> List<WorkoutSession>,
    today: LocalDate = LocalDate.now(), val zone: ZoneId = ZoneId.systemDefault(),
) {
    var day by mutableStateOf(today); private set
    var month by mutableStateOf(YearMonth.from(today)); private set
    var sessions by mutableStateOf<List<WorkoutSession>>(emptyList()); private set
    var loading by mutableStateOf(true); private set
    var error by mutableStateOf<String?>(null); private set
    val selected get() = sessions.filter { it.startedAt.atZone(zone).toLocalDate() == day }
    fun count(date: LocalDate) = sessions.count { it.startedAt.atZone(zone).toLocalDate() == date }
    fun choose(date: LocalDate) { day = date; month = YearMonth.from(date) }
    fun changeMonth(offset: Long) { month = month.plusMonths(offset); day = month.atDay(1) }
    suspend fun load() {
        loading = true; error = null
        try { sessions = loadSessions().sortedByDescending { it.startedAt } }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "History unavailable. Retry loading."
        } finally { loading = false }
    }
}

@Composable fun SessionHomeScreen(connection: WearableController, store: RehabStore,
    onWorkout: (WorkoutController) -> Unit, onGait: () -> Unit,
    onReviewingChanged: (Boolean) -> Unit = {}, onRouteChanged: () -> Unit = {}) {
    var chosenDay by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val history = remember(store) { SessionHistoryState(store::loadSessions, LocalDate.parse(chosenDay)) }
    var detail by remember { mutableStateOf<WorkoutSession?>(null) }
    var starting by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val reviewingChanged by rememberUpdatedState(onReviewingChanged)
    DisposableEffect(detail != null) {
        reviewingChanged(detail != null)
        onDispose { reviewingChanged(false) }
    }
    LaunchedEffect(history) { history.load() }
    LaunchedEffect(history.day) { chosenDay = history.day.toString() }
    detail?.let { session ->
        SessionDetail(session, store::saveSession, onBack = { detail = null; onRouteChanged(); scope.launch { history.load() } })
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Your session", style = MaterialTheme.typography.headlineLarge)
        Text("Choose your exercises, one at a time. Your results are saved here.")
        Button(onClick = {
            starting = true; startError = null
            scope.launch {
                var owner: WorkoutController? = null
                try {
                    val settings = store.loadSettings()
                    val workoutScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                    owner = WorkoutController(connection, settings.repTargets, store::saveSession, workoutScope)
                    owner.start()
                    onWorkout(owner)
                    owner = null
                } catch (failure: Exception) {
                    owner?.let { it.dispose(); it.scope.cancel() }
                    if (failure is CancellationException) throw failure
                    startError = "Could not start session. Check saved settings and retry."
                } finally { starting = false }
            }
        }, enabled = !starting, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (starting) "Starting session…" else "Start session")
        }
        FilledTonalButton(onClick = onGait, enabled = !starting,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Gait analysis") }
        startError?.let { StatusText(it) }
        Spacer(Modifier.height(8.dp))
        Text("Session history", style = MaterialTheme.typography.titleLarge)
        SessionHistoryContent(history, onOpen = { detail = it; onRouteChanged() }, onReload = { scope.launch { history.load() } })
    }
}

@Composable internal fun SessionHistoryContent(history: SessionHistoryState, onOpen: (WorkoutSession) -> Unit, onReload: () -> Unit) {
    when {
        history.loading -> CircularProgressIndicator()
        history.error != null -> {
            StatusText(history.error!!)
            TextButton(onClick = onReload) { Text("Retry history") }
        }
        else -> {
            if (history.sessions.isEmpty()) Text("No sessions yet")
            SessionCalendar(history)
            Text(history.day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), style = MaterialTheme.typography.titleMedium)
            Text(if (history.selected.isEmpty()) "No sessions on this day." else "${history.selected.size} ${if (history.selected.size == 1) "session" else "sessions"}")
            history.selected.forEach { session ->
                ElevatedCard(onClick = { onOpen(session) }, modifier = Modifier.fillMaxWidth().testTag("session-${session.id}")) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(session.startedAt.atZone(history.zone).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)))
                        Text("${session.totalReps} repetitions · ${session.exercises.size} exercises${if (session.status == "active") " · Unfinished" else ""}")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SessionCalendar(history: SessionHistoryState) {
    var choosing by remember { mutableStateOf(false) }
    val locale = Locale.getDefault()
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val grid = maxWidth / fontScale >= 336.dp
        Column {
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = { history.changeMonth(-1) }, modifier = Modifier.semantics { contentDescription = "Previous month" }) { Text("‹") }
                Text(history.month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)),
                    Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { history.changeMonth(1) }, modifier = Modifier.semantics { contentDescription = "Next month" }) { Text("›") }
            }
            if (grid) {
                val first = WeekFields.of(locale).firstDayOfWeek
                val offset = (history.month.atDay(1).dayOfWeek.value - first.value + 7) % 7
                Row {
                    repeat(7) { column -> Text(first.plus(column.toLong()).getDisplayName(java.time.format.TextStyle.NARROW, locale),
                        Modifier.weight(1f).padding(vertical = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
                repeat((offset + history.month.lengthOfMonth() + 6) / 7) { week ->
                    Row {
                        repeat(7) { column ->
                            val number = week * 7 + column - offset + 1
                            if (number !in 1..history.month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(56.dp))
                            else {
                                val date = history.month.atDay(number)
                                val count = history.count(date)
                                TextButton(onClick = { history.choose(date) },
                                    colors = ButtonDefaults.textButtonColors(containerColor = if (history.day == date) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent),
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("calendar-$date").semantics {
                                        contentDescription = "${date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))}, $count ${if (count == 1) "session" else "sessions"}"
                                        selected = history.day == date
                                    }) {
                                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                        Text(number.toString()); Text(if (count > 0) "•" else " ", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            } else OutlinedButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Choose date") }
        }
    }
    if (choosing) {
        val earliestYear = minOf(2000, history.day.year, history.sessions.minOfOrNull { it.startedAt.atZone(history.zone).year } ?: 2000)
        val picker = rememberDatePickerState(initialSelectedDateMillis = history.day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = (earliestYear - 1)..(history.day.year + 20))
        DatePickerDialog(onDismissRequest = { choosing = false }, confirmButton = {
            TextButton(onClick = { picker.selectedDateMillis?.let { history.choose(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; choosing = false }) { Text("OK") }
        }, dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } }) { DatePicker(picker) }
    }
}

internal fun workoutOutcome(result: ThighExerciseResult) = when (result.outcome) {
    "target_reached" -> "Exercise completed"
    "ended_early" -> "Ended early"
    else -> "Interrupted"
}

@Composable internal fun SessionDetail(session: WorkoutSession, save: suspend (WorkoutSession) -> WorkoutSession, onBack: () -> Unit) {
    var record by remember(session.id) { mutableStateOf(session) }
    var pending by remember(session.id) { mutableStateOf<WorkoutSession?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler { if (!saving) onBack() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onBack, enabled = !saving) { Text("Back to history") }
        Text("Session results", style = MaterialTheme.typography.headlineMedium)
        Text(record.startedAt.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), style = MaterialTheme.typography.titleLarge)
        Text("${record.totalReps} completed repetitions")
        if (record.status == "active") {
            Text("Unfinished session. Saved exercises are shown below; sensor counting will not resume.")
            Button(onClick = {
                saving = true; error = null
                val candidate = pending ?: record.ended(Instant.now()).also { pending = it }
                scope.launch {
                    try {
                        val saved = save(candidate)
                        require(saved.id == candidate.id) { "Invalid saved session identity." }
                        record = saved; pending = null
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        error = "Session not closed. Retry saving."
                    } finally { saving = false }
                }
            }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(if (saving) "Saving…" else if (error != null) "Retry saving" else "Close session")
            }
        }
        error?.let { StatusText(it) }
        if (record.exercises.isEmpty()) Text("No completed exercises saved.")
        record.exercises.forEach { attempt ->
            HorizontalDivider()
            Text(exerciseNames.getValue(attempt.exerciseId), style = MaterialTheme.typography.titleLarge)
            Text(workoutOutcome(attempt.result))
            ResultMetric("Repetitions", "${attempt.result.repetitions} / ${attempt.result.repTarget ?: "—"}")
            ResultMetric("Active duration", String.format(Locale.US, "%.1f s", attempt.result.activeS))
            ResultMetric("Final thigh range", degrees(attempt.result.latestPeakDeg))
            ResultMetric("Saved reference", degrees(attempt.result.referencePeakDeg))
            ResultMetric("Reference difference", degrees(attempt.result.differenceDeg))
        }
        Text("Thigh movement measurements, not knee angle.")
    }
}

@Composable private fun ResultMetric(label: String, value: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label); Text(value, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}
