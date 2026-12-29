package com.example.rehab_monitor.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.WearableForegroundService
import com.example.rehab_monitor.data.DefaultRehabRepository
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.data.ExerciseResultRecord
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.data.RehabRepository
import com.example.rehab_monitor.data.WorkoutAttemptRecord
import com.example.rehab_monitor.data.WorkoutSessionRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

sealed class WorkoutStage {
    data object Selection : WorkoutStage()
    data class Calibrating(
        val progress: Float,
        val secondsRemaining: Int = 3,
        val prompt: String = "Stand still"
    ) : WorkoutStage()

    data class Active(
        val repetitions: Int,
        val target: Int,
        val currentAngleDeg: Float,
        val peakAngleDeg: Float,
        val referencePeakDeg: Float,
        val phase: String,
        val movementCue: String
    ) : WorkoutStage()

    data class Completed(
        val totalReps: Int,
        val targetReps: Int,
        val peakAngleDeg: Float,
        val durationSeconds: Long
    ) : WorkoutStage()

    data object Saving : WorkoutStage()

    data class Summary(
        val session: WorkoutSessionRecord
    ) : WorkoutStage()
}

data class WorkoutSessionUiState(
    val stage: WorkoutStage = WorkoutStage.Selection,
    val session: WorkoutSessionRecord? = null,
    val exerciseId: String = "squat",
    val repTarget: Int = 10,
    val showExitConfirmation: Boolean = false,
    val showSessionSummary: Boolean = false,
    val errorMessage: String? = null,
    val isBusy: Boolean = false
)

class WorkoutSessionViewModel(
    val initialExerciseId: String = "squat",
    private val connectionManager: WearableConnectionManager,
    private val repository: RehabRepository,
    private val startForegroundService: () -> Unit = {},
    private val stopForegroundService: () -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : ViewModel() {

    constructor(
        initialExerciseId: String = "squat",
        connectionManager: WearableConnectionManager,
        store: ExerciseReferenceStore,
        startForegroundService: () -> Unit = {},
        stopForegroundService: () -> Unit = {},
        dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
    ) : this(
        initialExerciseId = initialExerciseId,
        connectionManager = connectionManager,
        repository = DefaultRehabRepository.fromStore(store),
        startForegroundService = startForegroundService,
        stopForegroundService = stopForegroundService,
        dispatcher = dispatcher
    )

    private val _uiState = MutableStateFlow(
        WorkoutSessionUiState(
            exerciseId = initialExerciseId,
            stage = WorkoutStage.Selection
        )
    )
    val uiState: StateFlow<WorkoutSessionUiState> = _uiState.asStateFlow()

    private var activeAttemptStartMs: Long = 0L
    private var activeAttemptStartIso: String = ""
    private var lastRecordedPeakDeg: Double = 0.0
    private var activeReferencePeakDeg: Double = 75.0

    init {
        initSession()
        observeEvents()
    }

    private fun initSession() {
        val sessionId = "session-" + UUID.randomUUID().toString().take(8)
        val startedAt = WorkoutSessionRecord.currentIsoUtcString()
        val newSession = WorkoutSessionRecord.createNew(sessionId, startedAt)
        _uiState.update { it.copy(session = newSession) }

        // Load configured target for initial exercise
        viewModelScope.launch(dispatcher) {
            runCatching {
                val targets = repository.getRepTargets()
                val target = targets[initialExerciseId] ?: 10
                _uiState.update { it.copy(repTarget = target) }
            }
        }
    }

    private fun observeEvents() {
        viewModelScope.launch(dispatcher) {
            connectionManager.eventFlow.collect { rawJson ->
                runCatching {
                    val json = JSONObject(rawJson)
                    when (json.optString("type")) {
                        "analytics" -> {
                            val analytics = json.optJSONObject("analytics") ?: return@collect
                            val thigh = analytics.optJSONObject("thigh") ?: return@collect
                            processThighAnalytics(thigh)
                        }
                        "status" -> {
                            val status = json.optString("status")
                            if (status == "error" || status == "disconnected") {
                                handleInterruption("Wearable connection lost: ${json.optString("message")}")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun processThighAnalytics(thigh: JSONObject) {
        val state = thigh.optString("state")
        val currentStage = _uiState.value.stage
        when (state) {
            "zeroing" -> {
                if (currentStage !is WorkoutStage.Calibrating) return
                val progress = thigh.optDouble("zero_progress", 0.0).toFloat()
                val secondsRemaining = kotlin.math.ceil(3.0 - (progress * 3.0)).toInt().coerceIn(1, 3)
                _uiState.update {
                    it.copy(
                        stage = WorkoutStage.Calibrating(
                            progress = progress,
                            secondsRemaining = secondsRemaining,
                            prompt = "Stand still. Setting session zero."
                        )
                    )
                }
            }
            "active" -> {
                if (currentStage !is WorkoutStage.Calibrating && currentStage !is WorkoutStage.Active) return
                val reps = thigh.optInt("repetitions", 0)
                val target = _uiState.value.repTarget
                val tilt = thigh.optDouble("tilt_deg", 0.0).toFloat()
                val peak = thigh.optDouble("cycle_peak_deg", 0.0).toFloat()
                val phase = thigh.optString("rep_phase", "active")
                lastRecordedPeakDeg = peak.toDouble()

                val cue = when (phase) {
                    "flexion" -> "Bend knee smoothly"
                    "extension" -> "Return to upright standing"
                    "upright" -> "Stand tall"
                    else -> "Perform movement"
                }

                _uiState.update {
                    it.copy(
                        stage = WorkoutStage.Active(
                            repetitions = reps,
                            target = target,
                            currentAngleDeg = tilt,
                            peakAngleDeg = peak,
                            referencePeakDeg = activeReferencePeakDeg.toFloat(),
                            phase = phase,
                            movementCue = cue
                        )
                    )
                }
            }
            "completed" -> {
                if (currentStage !is WorkoutStage.Calibrating && currentStage !is WorkoutStage.Active) return
                val reps = thigh.optInt("repetitions", _uiState.value.repTarget)
                val peak = thigh.optDouble("cycle_peak_deg", lastRecordedPeakDeg).toFloat()
                concludeExercise(
                    outcome = ExerciseOutcome.TARGET_REACHED,
                    repetitions = reps,
                    peakDeg = peak.toDouble()
                )
            }
            "interrupted" -> {
                if (currentStage !is WorkoutStage.Calibrating && currentStage !is WorkoutStage.Active) return
                handleInterruption("Exercise interrupted by sensor movement.")
            }
        }
    }

    fun startSession() {
        startExercise(_uiState.value.exerciseId)
    }

    fun startExercise(exerciseId: String) {
        _uiState.update { it.copy(exerciseId = exerciseId, isBusy = true) }
        startForegroundService()

        viewModelScope.launch(dispatcher) {
            // Fetch reference if available
            var refMap: Map<String, Any>? = null
            runCatching {
                val entity = repository.getExerciseReference(exerciseId)
                refMap = entity?.toLegacyMap()
            }
            activeReferencePeakDeg = (refMap?.get("reference_peak_deg") as? Number)?.toDouble() ?: 75.0

            val target = _uiState.value.repTarget
            val beginConfig = mapOf(
                "exercise_id" to exerciseId,
                "rep_target" to target,
                "reference" to (refMap ?: defaultReference(exerciseId))
            )

            val conn = connectionManager.activeConnection
            if (conn != null) {
                conn.sessionCommand("thigh_session_begin", beginConfig) { result ->
                    result.onFailure { error ->
                        _uiState.update { it.copy(errorMessage = error.message, isBusy = false) }
                    }
                }
            }

            activeAttemptStartMs = System.currentTimeMillis()
            activeAttemptStartIso = WorkoutSessionRecord.currentIsoUtcString()

            _uiState.update {
                it.copy(
                    stage = WorkoutStage.Calibrating(progress = 0f, secondsRemaining = 3),
                    isBusy = false,
                    errorMessage = null
                )
            }
        }
    }

    private fun defaultReference(exerciseId: String): Map<String, Any> {
        return mapOf(
            "exercise_id" to if (exerciseId == "knee_extension") "squat" else exerciseId,
            "measurement_version" to "thigh_tilt_v1",
            "reference_peak_deg" to 75.0,
            "bend_threshold_deg" to 40.0,
            "upright_band_deg" to 15.0,
            "placement" to "front_thigh",
            "recorded_at" to WorkoutSessionRecord.currentIsoUtcString()
        )
    }

    fun requestExit() {
        _uiState.update { it.copy(showExitConfirmation = true) }
    }

    fun dismissExitConfirmation() {
        _uiState.update { it.copy(showExitConfirmation = false) }
    }

    fun confirmExit() {
        _uiState.update { it.copy(showExitConfirmation = false) }
        when (val currentStage = _uiState.value.stage) {
            is WorkoutStage.Calibrating -> {
                connectionManager.activeConnection?.sessionCommand("thigh_cancel") {}
                stopForegroundService()
                finishWorkoutSession()
            }
            is WorkoutStage.Active -> {
                connectionManager.activeConnection?.sessionCommand("thigh_session_end") {}
                concludeExercise(
                    outcome = ExerciseOutcome.ENDED_EARLY,
                    repetitions = currentStage.repetitions,
                    peakDeg = currentStage.peakAngleDeg.toDouble()
                )
                stopForegroundService()
                finishWorkoutSession()
            }
            else -> {
                stopForegroundService()
                finishWorkoutSession()
            }
        }
        connectionManager.disconnect("workout_exit") {}
    }

    private fun handleInterruption(reason: String) {
        val currentStage = _uiState.value.stage
        if (currentStage is WorkoutStage.Active) {
            concludeExercise(
                outcome = ExerciseOutcome.INTERRUPTED,
                repetitions = currentStage.repetitions,
                peakDeg = currentStage.peakAngleDeg.toDouble()
            )
        }
        _uiState.update { it.copy(errorMessage = reason) }
    }

    fun endExerciseEarly() {
        val currentStage = _uiState.value.stage
        if (currentStage is WorkoutStage.Active) {
            connectionManager.activeConnection?.sessionCommand("thigh_session_end") {}
            concludeExercise(
                outcome = ExerciseOutcome.ENDED_EARLY,
                repetitions = currentStage.repetitions,
                peakDeg = currentStage.peakAngleDeg.toDouble()
            )
        } else if (currentStage is WorkoutStage.Calibrating) {
            connectionManager.activeConnection?.sessionCommand("thigh_cancel") {}
            _uiState.update { it.copy(stage = WorkoutStage.Selection) }
        }
    }

    private fun concludeExercise(
        outcome: ExerciseOutcome,
        repetitions: Int,
        peakDeg: Double
    ) {
        val currentStage = _uiState.value.stage
        if (currentStage !is WorkoutStage.Calibrating && currentStage !is WorkoutStage.Active) {
            return
        }
        val durationSec = max(1.0, (System.currentTimeMillis() - activeAttemptStartMs) / 1000.0)
        val endIso = WorkoutSessionRecord.currentIsoUtcString()
        val diffDeg = peakDeg - activeReferencePeakDeg

        val resultRecord = ExerciseResultRecord(
            repetitions = repetitions,
            repTarget = _uiState.value.repTarget,
            activeSeconds = durationSec,
            latestPeakDeg = peakDeg,
            referencePeakDeg = activeReferencePeakDeg,
            differenceDeg = diffDeg,
            outcome = outcome
        )

        val attemptRecord = WorkoutAttemptRecord(
            id = "attempt-" + UUID.randomUUID().toString().take(8),
            exerciseId = _uiState.value.exerciseId,
            exerciseName = ExerciseType.fromId(_uiState.value.exerciseId).displayName,
            startedAt = activeAttemptStartIso.ifEmpty { endIso },
            endedAt = endIso,
            result = resultRecord
        )

        val currentSession = _uiState.value.session
        val updatedSession = currentSession?.copy(
            exercises = currentSession.exercises + attemptRecord
        ) ?: WorkoutSessionRecord(
            id = "session-" + UUID.randomUUID().toString().take(8),
            startedAt = activeAttemptStartIso,
            endedAt = null,
            status = "active",
            exercises = listOf(attemptRecord)
        )

        // Persist attempt into session
        viewModelScope.launch(dispatcher) {
            runCatching {
                repository.saveSession(updatedSession)
            }
        }

        _uiState.update {
            it.copy(
                session = updatedSession,
                stage = WorkoutStage.Completed(
                    totalReps = repetitions,
                    targetReps = _uiState.value.repTarget,
                    peakAngleDeg = peakDeg.toFloat(),
                    durationSeconds = durationSec.toLong()
                )
            )
        }
    }

    fun finishWorkoutSession() {
        val currentSession = _uiState.value.session
        val finished = currentSession?.copy(
            status = "ended",
            endedAt = WorkoutSessionRecord.currentIsoUtcString()
        )
        if (finished != null) {
            viewModelScope.launch(dispatcher) {
                runCatching { repository.saveSession(finished) }
            }
            _uiState.update {
                it.copy(
                    session = finished,
                    stage = WorkoutStage.Summary(finished),
                    showSessionSummary = true
                )
            }
        }
        stopForegroundService()
    }

    fun dismissSummary() {
        _uiState.update { it.copy(showSessionSummary = false) }
    }

    companion object {
        fun provideFactory(context: Context, exerciseId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return WorkoutSessionViewModel(
                        initialExerciseId = exerciseId,
                        connectionManager = WearableConnectionManager.getInstance(appContext),
                        repository = DefaultRehabRepository.getInstance(appContext),
                        startForegroundService = { WearableForegroundService.start(appContext) },
                        stopForegroundService = { WearableForegroundService.stop(appContext) }
                    ) as T
                }
            }
    }
}
