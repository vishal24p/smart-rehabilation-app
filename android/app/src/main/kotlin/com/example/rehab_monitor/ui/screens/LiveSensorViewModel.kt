package com.example.rehab_monitor.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.roundToInt

data class LiveSensorUiState(
    val fsrLeftRaw: Int = 0,
    val fsrRightRaw: Int = 0,
    val fsrLeftNorm: Float = 0f,
    val fsrRightNorm: Float = 0f,
    val fsrLeftTimeline: List<Float> = emptyList(),
    val fsrRightTimeline: List<Float> = emptyList(),
    val angleDeg: Float = 0f,
    val batteryMv: Int = 0,
    val batteryPercent: Int = 0,
    val wifiRssi: Int = 0,
    val wifiSignalText: String = "--",
    val thighAccel: Triple<Float, Float, Float>? = null,
    val thighGyro: Triple<Float, Float, Float>? = null,
    val shinAccel: Triple<Float, Float, Float>? = null,
    val shinGyro: Triple<Float, Float, Float>? = null,
    val heelShareBalance: String = "Same (50% / 50%)",
    val isRecalibrating: Boolean = false,
    val recalibrateMessage: String? = null,
    val connectionStatus: WearableStatus = WearableStatus.IDLE
)

class LiveSensorViewModel(
    private val connectionManager: WearableConnectionManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val throttleIntervalMs: Long = 0L
) : ViewModel() {

    private val _uiState = MutableStateFlow(LiveSensorUiState())
    val uiState: StateFlow<LiveSensorUiState> = _uiState.asStateFlow()

    private val ringCapacity = 64
    private val leftBuffer = ArrayDeque<Float>(ringCapacity)
    private val rightBuffer = ArrayDeque<Float>(ringCapacity)

    private var lastSampleProcessTimeMs = 0L

    init {
        observeEvents()
    }

    private fun observeEvents() {
        viewModelScope.launch(dispatcher) {
            connectionManager.eventFlow.collect { rawJson ->
                runCatching {
                    val json = JSONObject(rawJson)
                    when (json.optString("type")) {
                        "sample" -> processSamplePacket(json)
                        "status" -> {
                            val statusStr = json.optString("status")
                            val newStatus = when (statusStr) {
                                "live" -> WearableStatus.LIVE
                                "connecting" -> WearableStatus.CONNECTING
                                "error" -> WearableStatus.ERROR
                                else -> WearableStatus.IDLE
                            }
                            _uiState.update { it.copy(connectionStatus = newStatus) }
                        }
                        "analytics" -> processAnalyticsPacket(json)
                    }
                }
            }
        }
    }

    private fun processSamplePacket(json: JSONObject) {
        val now = System.currentTimeMillis()
        val fsrLeft = json.optInt("fsr_left", json.optInt("heel_left", 0))
        val fsrRight = json.optInt("fsr_right", json.optInt("heel_right", 0))
        val angle = json.optDouble("angle_deg", json.optDouble("thigh_tilt", 0.0)).toFloat()

        val leftNorm = (fsrLeft.toFloat() / 1023f).coerceIn(0f, 1f)
        val rightNorm = (fsrRight.toFloat() / 1023f).coerceIn(0f, 1f)

        // Ring buffer updates (drop oldest when full)
        if (leftBuffer.size >= ringCapacity) leftBuffer.removeFirst()
        leftBuffer.addLast(leftNorm)

        if (rightBuffer.size >= ringCapacity) rightBuffer.removeFirst()
        rightBuffer.addLast(rightNorm)

        val battMv = json.optInt("battery_mv", 0)
        val battPct = if (battMv > 0) {
            ((battMv - 3100) * 100 / 1000).coerceIn(0, 100)
        } else {
            _uiState.value.batteryPercent
        }

        val rssi = json.optInt("rssi", _uiState.value.wifiRssi)
        val signalText = when {
            rssi == 0 -> "--"
            rssi >= -65 -> "Good ($rssi dBm)"
            rssi >= -75 -> "Fair ($rssi dBm)"
            else -> "Weak ($rssi dBm)"
        }

        // Throttled UI State Emission
        if (throttleIntervalMs == 0L || now - lastSampleProcessTimeMs >= throttleIntervalMs || _uiState.value.fsrLeftTimeline.isEmpty()) {
            lastSampleProcessTimeMs = now

            // Balance calculation
            val sum = fsrLeft + fsrRight
            val balance = if (sum > 50) {
                val leftPct = (fsrLeft * 100f / sum).roundToInt()
                val rightPct = 100 - leftPct
                when {
                    abs(leftPct - rightPct) <= 10 -> "Same ($leftPct% / $rightPct%)"
                    leftPct > rightPct -> "Left leg more ($leftPct% / $rightPct%)"
                    else -> "Right leg more ($rightPct% / $leftPct%)"
                }
            } else {
                "Unweighted"
            }

            _uiState.update {
                it.copy(
                    fsrLeftRaw = fsrLeft,
                    fsrRightRaw = fsrRight,
                    fsrLeftNorm = leftNorm,
                    fsrRightNorm = rightNorm,
                    fsrLeftTimeline = leftBuffer.toList(),
                    fsrRightTimeline = rightBuffer.toList(),
                    angleDeg = angle,
                    batteryMv = if (battMv > 0) battMv else it.batteryMv,
                    batteryPercent = battPct,
                    wifiRssi = rssi,
                    wifiSignalText = signalText,
                    heelShareBalance = balance,
                    connectionStatus = WearableStatus.LIVE
                )
            }
        }
    }

    private fun processAnalyticsPacket(json: JSONObject) {
        val analytics = json.optJSONObject("analytics") ?: return
        val thigh = analytics.optJSONObject("thigh")
        if (thigh != null) {
            val tilt = thigh.optDouble("tilt_deg", _uiState.value.angleDeg.toDouble()).toFloat()
            _uiState.update { it.copy(angleDeg = tilt) }
        }
    }

    fun triggerRecalibrate() {
        _uiState.update { it.copy(isRecalibrating = true, recalibrateMessage = "Recalibrating heel baseline…") }
        val conn = connectionManager.activeConnection
        if (conn != null) {
            conn.sessionCommand("heel_zero") { result ->
                _uiState.update {
                    it.copy(
                        isRecalibrating = false,
                        recalibrateMessage = if (result.isSuccess) "Recalibration complete." else "Failed: ${result.exceptionOrNull()?.message ?: "error"}"
                    )
                }
            }
        } else {
            _uiState.update {
                it.copy(
                    isRecalibrating = false,
                    recalibrateMessage = "Wearable disconnected."
                )
            }
        }
    }

    fun recalibrateIMU() {
        _uiState.update { it.copy(isRecalibrating = true, recalibrateMessage = "Zeroing IMU standing orientation…") }
        connectionManager.activeConnection?.sessionCommand("standing") { result ->
            _uiState.update {
                it.copy(
                    isRecalibrating = false,
                    recalibrateMessage = if (result.isSuccess) "IMU orientation zeroed." else "Failed: ${result.exceptionOrNull()?.message ?: "error"}"
                )
            }
        }
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return LiveSensorViewModel(
                        connectionManager = WearableConnectionManager.getInstance(appContext),
                        throttleIntervalMs = 33L
                    ) as T
                }
            }
    }
}
