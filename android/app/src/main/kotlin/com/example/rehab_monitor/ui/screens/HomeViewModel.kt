package com.example.rehab_monitor.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.WearableForegroundService
import com.example.rehab_monitor.data.DefaultRehabRepository
import com.example.rehab_monitor.data.DefaultWorkoutSessionRepository
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.data.RehabRepository
import com.example.rehab_monitor.data.WorkoutSessionRecord
import com.example.rehab_monitor.data.WorkoutSessionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

enum class WearableStatus {
    IDLE, CONNECTING, LIVE, ERROR, DISCONNECTED
}

data class HomeUiState(
    val connectionState: WearableStatus = WearableStatus.IDLE,
    val connectionMessage: String = "Wearable disconnected",
    val isConnecting: Boolean = false,
    val selectedExerciseId: String = "squat",
    val sessions: List<WorkoutSessionRecord> = emptyList(),
    val filteredSessions: List<WorkoutSessionRecord> = emptyList(),
    val selectedYear: Int = Calendar.getInstance().get(Calendar.YEAR),
    val selectedMonth: Int = Calendar.getInstance().get(Calendar.MONTH), // 0-based
    val selectedDay: Int = Calendar.getInstance().get(Calendar.DAY_OF_MONTH),
    val sessionCountsByDate: Map<String, Int> = emptyMap(), // "yyyy-MM-dd" -> count
    val repTargets: Map<ExerciseType, Int> = ExerciseType.entries.associateWith { it.defaultTarget },
    val isLoadingHistory: Boolean = false,
    val historyError: String? = null,
    val selectedSessionForDetail: WorkoutSessionRecord? = null,
    val isStartingSession: Boolean = false,
    val startError: String? = null
) {
    val selectedDateKey: String
        get() = String.format(Locale.ROOT, "%04d-%02d-%02d", selectedYear, selectedMonth + 1, selectedDay)
}

class HomeViewModel(
    private val connectionManager: WearableConnectionManager,
    private val repository: WorkoutSessionRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        observeEvents()
        observeSessions()
        observeUserSettings()
        loadHistory()
        loadRepTargets()
    }

    private fun observeEvents() {
        viewModelScope.launch(dispatcher) {
            connectionManager.eventFlow.collect { rawPayload ->
                runCatching {
                    val json = JSONObject(rawPayload)
                    when (json.optString("type")) {
                        "status" -> {
                            val statusStr = json.optString("status")
                            val message = json.optString("message", "Status updated")
                            val newStatus = when (statusStr) {
                                "connecting" -> WearableStatus.CONNECTING
                                "live" -> WearableStatus.LIVE
                                "error" -> WearableStatus.ERROR
                                "disconnected" -> WearableStatus.DISCONNECTED
                                else -> WearableStatus.IDLE
                            }
                            _uiState.update {
                                it.copy(
                                    connectionState = newStatus,
                                    connectionMessage = message,
                                    isConnecting = (newStatus == WearableStatus.CONNECTING)
                                )
                            }
                        }
                        "sample" -> {
                            if (_uiState.value.connectionState != WearableStatus.LIVE) {
                                _uiState.update {
                                    it.copy(
                                        connectionState = WearableStatus.LIVE,
                                        connectionMessage = "Wearable live",
                                        isConnecting = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun observeSessions() {
        viewModelScope.launch(dispatcher) {
            runCatching {
                repository.sessionsFlow.collect { loadedSessions ->
                    val sorted = loadedSessions.sortedByDescending { it.startedAt }
                    val counts = sorted.groupingBy { it.startedAt.take(10) }.eachCount()
                    val currentKey = _uiState.value.selectedDateKey
                    val filtered = sorted.filter { it.startedAt.startsWith(currentKey) }

                    _uiState.update {
                        it.copy(
                            sessions = sorted,
                            filteredSessions = if (filtered.isNotEmpty()) filtered else sorted,
                            sessionCountsByDate = counts,
                            isLoadingHistory = false,
                            historyError = null
                        )
                    }
                }
            }
        }
    }

    private fun observeUserSettings() {
        val rehabRepo = repository as? RehabRepository ?: return
        viewModelScope.launch(dispatcher) {
            runCatching {
                rehabRepo.userSettingsFlow.collect { userSettings ->
                    if (userSettings != null) {
                        val targetsMap = userSettings.getRepTargets()
                        val parsed = ExerciseType.entries.associateWith { ex ->
                            targetsMap[ex.id] ?: ex.defaultTarget
                        }
                        _uiState.update { it.copy(repTargets = parsed) }
                    }
                }
            }
        }
    }

    fun loadHistory() {
        _uiState.update { it.copy(isLoadingHistory = true, historyError = null) }
        viewModelScope.launch(dispatcher) {
            val result = repository.getSessions()
            result.onSuccess { loadedSessions ->
                val sorted = loadedSessions.sortedByDescending { it.startedAt }
                val counts = sorted.groupingBy { it.startedAt.take(10) }.eachCount()
                val currentKey = _uiState.value.selectedDateKey
                val filtered = sorted.filter { it.startedAt.startsWith(currentKey) }

                _uiState.update {
                    it.copy(
                        sessions = sorted,
                        filteredSessions = if (filtered.isNotEmpty()) filtered else sorted,
                        sessionCountsByDate = counts,
                        isLoadingHistory = false,
                        historyError = null
                    )
                }
            }.onFailure {
                _uiState.update {
                    it.copy(
                        isLoadingHistory = false,
                        historyError = "History unavailable. Retry loading."
                    )
                }
            }
        }
    }

    private fun loadRepTargets() {
        viewModelScope.launch(dispatcher) {
            val targetsMap = repository.getRepTargets()
            val parsed = ExerciseType.entries.associateWith { ex ->
                targetsMap[ex.id] ?: ex.defaultTarget
            }
            _uiState.update { it.copy(repTargets = parsed) }
        }
    }

    fun selectDate(year: Int, month: Int, day: Int) {
        val dateKey = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)
        val filtered = _uiState.value.sessions.filter { it.startedAt.startsWith(dateKey) }
        _uiState.update {
            it.copy(
                selectedYear = year,
                selectedMonth = month,
                selectedDay = day,
                filteredSessions = filtered
            )
        }
    }

    fun changeMonth(offset: Int) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, _uiState.value.selectedYear)
            set(Calendar.MONTH, _uiState.value.selectedMonth)
            set(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.MONTH, offset)
        }
        val newYear = cal.get(Calendar.YEAR)
        val newMonth = cal.get(Calendar.MONTH)
        _uiState.update {
            it.copy(
                selectedYear = newYear,
                selectedMonth = newMonth
            )
        }
    }

    fun selectExercise(exerciseId: String) {
        _uiState.update { it.copy(selectedExerciseId = exerciseId) }
    }

    fun selectSessionDetail(session: WorkoutSessionRecord?) {
        _uiState.update { it.copy(selectedSessionForDetail = session) }
    }

    fun closeUnfinishedSession(session: WorkoutSessionRecord) {
        viewModelScope.launch(dispatcher) {
            repository.closeSession(session.id).onSuccess {
                loadHistory()
                _uiState.update { it.copy(selectedSessionForDetail = null) }
            }.onFailure { error ->
                _uiState.update { it.copy(historyError = "Failed to close session: ${error.message}") }
            }
        }
    }

    fun toggleConnection(context: Context) {
        val current = _uiState.value.connectionState
        if (current == WearableStatus.LIVE || current == WearableStatus.CONNECTING) {
            connectionManager.disconnect("manual_disconnect") {
                _uiState.update {
                    it.copy(
                        connectionState = WearableStatus.DISCONNECTED,
                        connectionMessage = "Disconnected from wearable",
                        isConnecting = false
                    )
                }
            }
        } else {
            _uiState.update {
                it.copy(
                    connectionState = WearableStatus.CONNECTING,
                    connectionMessage = "Connecting to REHAB…",
                    isConnecting = true
                )
            }
            connectionManager.activeConnection?.connect(true)
        }
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return HomeViewModel(
                        connectionManager = WearableConnectionManager.getInstance(appContext),
                        repository = DefaultRehabRepository.getInstance(appContext)
                    ) as T
                }
            }
    }
}
