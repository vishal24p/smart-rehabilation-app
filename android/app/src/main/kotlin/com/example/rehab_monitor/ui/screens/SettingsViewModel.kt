package com.example.rehab_monitor.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.data.DefaultRehabRepository
import com.example.rehab_monitor.data.RehabRepository
import com.example.rehab_monitor.data.db.Converters
import com.example.rehab_monitor.data.db.UserSettingsEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class SettingsUiState(
    val injuredLeg: String? = null,
    val repTargets: Map<String, Int> = mapOf("squat" to 10, "sit_to_stand" to 10),
    val heelZeroBaseline: Map<String, Any>? = null,
    val isSoundFeedbackEnabled: Boolean = true,
    val isScaleConfirmationEnabled: Boolean = true,
    val wifiSsid: String = "REHAB",
    val wifiPassphrase: String = "rehab1234",
    val wearableIp: String = "192.168.4.1",
    val wearablePort: Int = 5000,
    val diagnosticLogs: List<String> = emptyList(),
    val isCapturingBaseline: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null
)

class SettingsViewModel(
    private val connectionManager: WearableConnectionManager,
    private val repository: RehabRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val logFileReader: (() -> List<String>)? = null
) : ViewModel() {

    constructor(
        connectionManager: WearableConnectionManager,
        store: ExerciseReferenceStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        logFileReader: (() -> List<String>)? = null
    ) : this(
        connectionManager = connectionManager,
        repository = DefaultRehabRepository.fromStore(store),
        dispatcher = dispatcher,
        logFileReader = logFileReader
    )

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        observeSettingsFlow()
        loadSettings()
        loadLogs()
    }

    private fun observeSettingsFlow() {
        viewModelScope.launch(dispatcher) {
            runCatching {
                repository.userSettingsFlow.collect { settings ->
                    if (settings != null) {
                        val leg = settings.injuredLeg
                        val targets = settings.getRepTargets()
                        val heel = settings.calibrationBaselineJson?.let {
                            runCatching { Converters().jsonToMap(it) }.getOrNull()
                        }
                        _uiState.update {
                            it.copy(
                                injuredLeg = leg,
                                repTargets = if (targets.isNotEmpty()) targets else it.repTargets,
                                heelZeroBaseline = heel ?: it.heelZeroBaseline
                            )
                        }
                    }
                }
            }
        }
    }

    fun loadSettings() {
        viewModelScope.launch(dispatcher) {
            runCatching {
                val settings = repository.getUserSettings()
                    ?: throw IllegalStateException("Settings could not be loaded")
                val leg = settings.injuredLeg
                val targets = settings.getRepTargets()
                val heel = settings.calibrationBaselineJson?.let {
                    runCatching { Converters().jsonToMap(it) }.getOrNull()
                }

                _uiState.update {
                    it.copy(
                        injuredLeg = leg,
                        repTargets = if (targets.isNotEmpty()) targets else mapOf("squat" to 10, "sit_to_stand" to 10),
                        heelZeroBaseline = heel
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(errorMessage = "Could not load settings: ${error.message}") }
            }
        }
    }

    fun updateInjuredLeg(leg: String) {
        viewModelScope.launch(dispatcher) {
            runCatching {
                val current = repository.getUserSettings() ?: UserSettingsEntity()
                val updated = current.copy(injuredLeg = leg, updatedAt = System.currentTimeMillis())
                repository.saveUserSettings(updated)
                _uiState.update {
                    it.copy(
                        injuredLeg = leg,
                        errorMessage = null,
                        feedbackMessage = "Injured leg set to $leg."
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(errorMessage = "Settings not saved. Retry saving.") }
            }
        }
    }

    fun updateRepTarget(exercise: String, target: Int) {
        if (target !in 1..1000) {
            _uiState.update { it.copy(errorMessage = "Targets must be whole numbers from 1 to 1000.") }
            return
        }

        viewModelScope.launch(dispatcher) {
            runCatching {
                val current = repository.getUserSettings() ?: UserSettingsEntity()
                val currentTargets = current.getRepTargets().toMutableMap()
                currentTargets[exercise] = target
                val targetsJson = Converters().fromRepTargetsMap(currentTargets)
                val updated = current.copy(repTargetsJson = targetsJson, updatedAt = System.currentTimeMillis())
                repository.saveUserSettings(updated)

                val newMap = _uiState.value.repTargets.toMutableMap()
                newMap[exercise] = target
                _uiState.update {
                    it.copy(
                        repTargets = newMap,
                        errorMessage = null,
                        feedbackMessage = "Updated target for $exercise to $target."
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(errorMessage = "Settings not saved. Retry saving.") }
            }
        }
    }

    fun toggleSoundFeedback(enabled: Boolean) {
        _uiState.update { it.copy(isSoundFeedbackEnabled = enabled) }
    }

    fun toggleScaleConfirmation(enabled: Boolean) {
        _uiState.update { it.copy(isScaleConfirmationEnabled = enabled) }
    }

    fun updateWifiCredentials(ssid: String, pass: String, ip: String, port: Int) {
        _uiState.update {
            it.copy(
                wifiSsid = ssid,
                wifiPassphrase = pass,
                wearableIp = ip,
                wearablePort = port,
                feedbackMessage = "Wi-Fi configuration saved."
            )
        }
    }

    fun captureHeelZero() {
        _uiState.update { it.copy(isCapturingBaseline = true, feedbackMessage = "Capturing unloaded heel sensors…") }
        connectionManager.activeConnection?.sessionCommand("heel_zero") { result ->
            val error = result.exceptionOrNull()
            _uiState.update {
                it.copy(
                    isCapturingBaseline = false,
                    feedbackMessage = if (error == null) "Heel baseline captured successfully!" else "Capture failed: ${error.message}",
                    errorMessage = error?.message
                )
            }
            if (error == null) {
                loadSettings()
            }
        }
    }

    fun loadLogs(context: Context? = null) {
        viewModelScope.launch(dispatcher) {
            val lines = if (logFileReader != null) {
                logFileReader.invoke()
            } else if (context != null) {
                val logFile = File(context.filesDir, "wearable-connection.log")
                if (logFile.exists()) {
                    runCatching { logFile.readLines().takeLast(50) }.getOrDefault(emptyList())
                } else emptyList()
            } else emptyList()

            _uiState.update { it.copy(diagnosticLogs = lines) }
        }
    }

    fun clearLogs(context: Context? = null) {
        viewModelScope.launch(dispatcher) {
            if (context != null) {
                val logFile = File(context.filesDir, "wearable-connection.log")
                if (logFile.exists()) {
                    runCatching { logFile.writeText("") }
                }
            }
            _uiState.update { it.copy(diagnosticLogs = emptyList(), feedbackMessage = "Diagnostic logs cleared.") }
        }
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return SettingsViewModel(
                        connectionManager = WearableConnectionManager.getInstance(appContext),
                        repository = DefaultRehabRepository.getInstance(appContext),
                        logFileReader = {
                            val file = File(appContext.filesDir, "wearable-connection.log")
                            if (file.exists()) file.readLines().takeLast(50) else emptyList()
                        }
                    ) as T
                }
            }
    }
}
