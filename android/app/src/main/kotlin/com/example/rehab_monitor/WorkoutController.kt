package com.example.rehab_monitor

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.util.UUID

data class WorkoutState(
    val record: WorkoutSession? = null, val preview: WorkoutSession? = null,
    val hasAttempt: Boolean = false, val needsRetry: Boolean = false,
    val canChoose: Boolean = false, val busy: Boolean = false, val error: String? = null,
)

class WorkoutController(
    val connection: WearableController, targets: Map<String, Int>,
    private val save: suspend (WorkoutSession) -> WorkoutSession,
    internal val scope: CoroutineScope,
    private val now: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    val targets = targets.toMap()
    private val mutableState = MutableStateFlow(WorkoutState())
    val state: StateFlow<WorkoutState> = mutableState.asStateFlow()
    private var saved: WorkoutSession? = null
    private var pending: WorkoutSession? = null
    private var attemptId: String? = null
    private var exerciseId: String? = null
    private var attemptStart: Instant? = null
    private var sawRunning = false
    private var sawActive = false
    private var disposed = false
    private var write: Deferred<Boolean>? = null
    private var interruption: Deferred<Unit>? = null
    private var saving = false
    private var failure: String? = null
    private val listener: (WearableState) -> Unit = ::changed
    init { connection.addListener(listener) }

    val record get() = state.value.record
    val preview get() = state.value.preview
    val hasAttempt get() = state.value.hasAttempt
    val needsRetry get() = state.value.needsRetry
    val canChoose get() = state.value.canChoose
    val busy get() = state.value.busy
    val error get() = state.value.error

    private fun publish() {
        mutableState.value = WorkoutState(saved, pending ?: saved, attemptId != null,
            pending != null && !saving, saved?.status == "active" && attemptId == null && !saving && pending == null,
            saving, failure)
    }

    suspend fun start(): Boolean {
        if (disposed || saved != null || pending != null || saving) return false
        return persist(WorkoutSession(newId(), now())).await()
    }

    // Start undispatched: the final native snapshot must enqueue its write before Activity closes storage.
    private fun persist(value: WorkoutSession): Deferred<Boolean> {
        if (saving) return checkNotNull(write)
        pending = value; saving = true; failure = null; publish()
        return scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = save(value)
                require(result.id == value.id) { "Invalid saved session identity." }
                saved = result; pending = null
                if (result.exercises.any { it.id == attemptId }) attemptId = null
                true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                failure = "Session not saved. Retry before continuing."
                false
            } finally { saving = false; publish() }
        }.also { write = it }
    }

    suspend fun retry(): Boolean = if (disposed) false else pending?.let { persist(it).await() } ?: true

    suspend fun beginExercise(exerciseId: String, reference: ExerciseReference): Boolean {
        if (disposed || !canChoose || connection.state.value.commandPending) return false
        val target = targets[exerciseId]
        if (target == null || target !in 1..1000) {
            failure = "Set the exercise target in Settings."; publish(); return false
        }
        attemptId = newId(); this.exerciseId = exerciseId; attemptStart = now()
        sawRunning = false; sawActive = false; failure = null; publish()
        connection.sendSessionCommand("thigh_session_begin", mapOf("exercise_id" to exerciseId,
            "reference" to reference.toJson(), "rep_target" to target))
        if (connection.state.value.commandError != null || !sawRunning) {
            if (pending == null) attemptId = null
            failure = connection.state.value.commandError ?: connection.state.value.thigh?.reason ?: "Exercise did not start. Retry."
            publish(); return false
        }
        return true
    }

    private fun changed(sensor: WearableState) {
        if (disposed || attemptId == null || pending != null) return
        val thigh = sensor.thigh ?: return
        if (thigh.state == "idle" && sawRunning && !sawActive && thigh.result == null) {
            attemptId = null; publish(); return
        }
        if (thigh.exerciseId != exerciseId) return
        if (thigh.state in setOf("zeroing", "active")) sawRunning = true
        if (thigh.state == "active") sawActive = true
        if (thigh.state in setOf("idle", "interrupted") && thigh.result == null && sawRunning && !sawActive) {
            attemptId = null; publish(); return
        }
        val result = thigh.result ?: return
        if (!sawRunning) return
        val attempt = WorkoutAttempt(checkNotNull(attemptId), checkNotNull(exerciseId), checkNotNull(attemptStart), now(), result)
        persist(checkNotNull(saved).withExercises(checkNotNull(saved).exercises + attempt))
    }

    suspend fun endExercise(): Boolean {
        if (disposed || connection.state.value.commandPending) return false
        if (!hasAttempt) return pending == null
        if (busy) { write?.await(); return !hasAttempt && pending == null }
        val thigh = connection.state.value.thigh?.state
        if (thigh == "zeroing") {
            connection.sendSessionCommand("thigh_cancel")
            connection.state.value.commandError?.let { failure = it; publish(); return false }
        } else if (thigh == "active" && connection.state.value.status == WearableStatus.live) {
            connection.sendSessionCommand("thigh_session_end")
        } else connection.disconnect()
        if (busy) write?.await()
        if (hasAttempt && pending == null) {
            failure = connection.state.value.commandError ?: "Final exercise result unavailable. Retry ending the exercise."
            publish()
        }
        return !hasAttempt && pending == null
    }

    suspend fun interrupt() {
        if (disposed) return
        interruption?.let { it.await(); return }
        val operation = scope.async(start = CoroutineStart.LAZY) {
            if (connection.state.value.active || connection.state.value.commandPending) connection.disconnect()
            if (busy) write?.await()
            if (hasAttempt && !sawActive && pending == null) { attemptId = null; publish() }
        }
        interruption = operation
        try { operation.await() } finally { if (operation.isCompleted && interruption === operation) interruption = null }
    }

    suspend fun finish(): Boolean {
        if (disposed || busy || pending != null || saved == null) return false
        if (saved!!.status == "ended") return true
        if (hasAttempt && !endExercise()) return false
        return persist(checkNotNull(saved).ended(now())).await()
    }

    fun dispose() { disposed = true; connection.removeListener(listener) }
}
