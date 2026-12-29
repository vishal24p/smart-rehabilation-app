package com.example.rehab_monitor.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.rehab_monitor.ExerciseReferencePayload
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.data.WorkoutSessionRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.max

sealed class ReferenceRecordingState {
    data object Idle : ReferenceRecordingState()
    data class Zeroing(val progress: Float) : ReferenceRecordingState()
    data class Recording(val currentTiltDeg: Float, val recordedPeakDeg: Float) : ReferenceRecordingState()
    data class ReferenceReady(val recordedPeakDeg: Float) : ReferenceRecordingState()
    data class Saved(val reference: Map<String, Any>) : ReferenceRecordingState()
}

data class ExerciseReferenceUiState(
    val exerciseId: String = "squat",
    val targetRomAngle: Float = 80f,
    val targetRepetitions: Int = 10,
    val holdDurationSec: Float = 0.5f,
    val savedPeakDeg: Float? = null,
    val recordingState: ReferenceRecordingState = ReferenceRecordingState.Idle,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isSaving: Boolean = false
)

class ExerciseReferenceViewModel(
    val initialExerciseId: String = "squat",
    private val connectionManager: WearableConnectionManager,
    private val store: ExerciseReferenceStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ExerciseReferenceUiState(exerciseId = initialExerciseId)
    )
    val uiState: StateFlow<ExerciseReferenceUiState> = _uiState.asStateFlow()

    private var currentRecordedPeak: Float = 0f

    init {
        loadSavedReference(initialExerciseId)
        observeEvents()
    }

    private fun loadSavedReference(exerciseId: String) {
        viewModelScope.launch(dispatcher) {
            runCatching {
                val refs = store.load()
                val found = refs.firstOrNull { it["exercise_id"] == exerciseId }
                val peak = (found?.get("reference_peak_deg") as? Number)?.toFloat()
                _uiState.update {
                    it.copy(
                        exerciseId = exerciseId,
                        savedPeakDeg = peak,
                        targetRomAngle = peak ?: it.targetRomAngle
                    )
                }
            }
        }
    }

    private fun observeEvents() {
        viewModelScope.launch(dispatcher) {
            connectionManager.eventFlow.collect { rawJson ->
                runCatching {
                    val json = JSONObject(rawJson)
                    if (json.optString("type") == "analytics") {
                        val analytics = json.optJSONObject("analytics") ?: return@collect
                        val thigh = analytics.optJSONObject("thigh") ?: return@collect
                        processThighAnalytics(thigh)
                    }
                }
            }
        }
    }

    private fun processThighAnalytics(thigh: JSONObject) {
        val state = thigh.optString("state")
        val currentRecordingState = _uiState.value.recordingState
        when (state) {
            "zeroing" -> {
                if (currentRecordingState !is ReferenceRecordingState.Zeroing) return
                val progress = thigh.optDouble("zero_progress", 0.0).toFloat()
                _uiState.update { it.copy(recordingState = ReferenceRecordingState.Zeroing(progress)) }
            }
            "recording", "active" -> {
                if (currentRecordingState !is ReferenceRecordingState.Zeroing &&
                    currentRecordingState !is ReferenceRecordingState.Recording
                ) return

                val tilt = thigh.optDouble("tilt_deg", 0.0).toFloat()
                val peak = thigh.optDouble("cycle_peak_deg", 0.0).toFloat()
                currentRecordedPeak = max(currentRecordedPeak, peak)
                _uiState.update {
                    it.copy(
                        recordingState = ReferenceRecordingState.Recording(
                            currentTiltDeg = tilt,
                            recordedPeakDeg = currentRecordedPeak
                        )
                    )
                }
            }
        }
    }

    fun selectExercise(exerciseId: String) {
        _uiState.update { it.copy(exerciseId = exerciseId) }
        loadSavedReference(exerciseId)
    }

    fun updateTargetRomAngle(angle: Float) {
        _uiState.update { it.copy(targetRomAngle = angle.coerceIn(20f, 160f)) }
    }

    fun updateTargetRepetitions(reps: Int) {
        _uiState.update { it.copy(targetRepetitions = reps.coerceIn(1, 1000)) }
    }

    fun updateHoldDuration(seconds: Float) {
        _uiState.update { it.copy(holdDurationSec = seconds.coerceIn(0.1f, 5.0f)) }
    }

    fun startRecording() {
        currentRecordedPeak = 0f
        val exercise = _uiState.value.exerciseId
        val conn = connectionManager.activeConnection
        if (conn != null) {
            conn.sessionCommand("thigh_reference_begin", mapOf("exercise_id" to exercise)) { result ->
                result.onFailure { error ->
                    _uiState.update { it.copy(errorMessage = error.message) }
                }
            }
        }
        _uiState.update {
            it.copy(
                recordingState = ReferenceRecordingState.Zeroing(0f),
                errorMessage = null,
                statusMessage = "Zeroing sensor. Stand still on healthy leg."
            )
        }
    }

    fun finishRecording() {
        val peak = if (currentRecordedPeak > 10f) currentRecordedPeak else _uiState.value.targetRomAngle
        _uiState.update {
            it.copy(
                recordingState = ReferenceRecordingState.ReferenceReady(peak),
                statusMessage = "Movement captured (${peak.toInt()}°). Review and save."
            )
        }
    }

    fun saveReference() {
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch(dispatcher) {
            val exercise = _uiState.value.exerciseId
            val peak = when (val s = _uiState.value.recordingState) {
                is ReferenceRecordingState.ReferenceReady -> s.recordedPeakDeg.toDouble()
                is ReferenceRecordingState.Recording -> s.recordedPeakDeg.toDouble()
                else -> _uiState.value.targetRomAngle.toDouble()
            }

            val upright = (peak * 0.2).coerceAtLeast(5.0)
            val bend = (peak * 0.5).coerceAtLeast(upright + 5.0)

            val payload = mapOf(
                "exercise_id" to exercise,
                "measurement_version" to "thigh_tilt_v1",
                "reference_peak_deg" to peak,
                "bend_threshold_deg" to bend,
                "upright_band_deg" to upright,
                "placement" to "front_thigh",
                "recorded_at" to WorkoutSessionRecord.currentIsoUtcString()
            )

            runCatching {
                val validated = ExerciseReferencePayload.validate(payload)
                store.save(validated)
                connectionManager.activeConnection?.sessionCommand("thigh_cancel") {}
                _uiState.update {
                    it.copy(
                        savedPeakDeg = peak.toFloat(),
                        recordingState = ReferenceRecordingState.Saved(validated),
                        isSaving = false,
                        statusMessage = "Reference saved successfully!"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = "Reference not saved: ${error.message}"
                    )
                }
            }
        }
    }

    fun cancelRecording() {
        connectionManager.activeConnection?.sessionCommand("thigh_cancel") {}
        _uiState.update {
            it.copy(
                recordingState = ReferenceRecordingState.Idle,
                statusMessage = "Recording cancelled.",
                errorMessage = null
            )
        }
    }

    companion object {
        fun provideFactory(context: Context, exerciseId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return ExerciseReferenceViewModel(
                        initialExerciseId = exerciseId,
                        connectionManager = WearableConnectionManager.getInstance(appContext),
                        store = ExerciseReferenceStore(appContext)
                    ) as T
                }
            }
    }
}
