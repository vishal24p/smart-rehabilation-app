package com.example.rehab_monitor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WearableState(
    val latest: SensorSample? = null, val analytics: RehabAnalytics? = null, val history: List<HeelPoint> = emptyList(),
    val status: WearableStatus = WearableStatus.idle,
    val message: String = "Connect your wearable to start receiving readings.",
    val commandPending: Boolean = false, val commandError: String? = null,
) {
    val thigh: ThighAnalytics? get() = analytics?.thigh
    val gait: GaitAnalytics? get() = analytics?.gait
    val active: Boolean get() = status in setOf(WearableStatus.connecting, WearableStatus.receiving, WearableStatus.live, WearableStatus.reconnecting)
}

class WearableController(
    private val scope: CoroutineScope,
    private val connectNative: (Boolean) -> Unit,
    private val disconnectNative: suspend () -> String?,
    private val commandNative: suspend (Map<String, Any?>) -> String,
    private val openWifiSettingsNative: () -> Unit,
    private val nowMillis: () -> Long,
) {
    private val mutableState = MutableStateFlow(WearableState())
    val state: StateFlow<WearableState> = mutableState.asStateFlow()
    private val listeners = mutableSetOf<(WearableState) -> Unit>()
    private var snapshot: WearableState
        get() = mutableState.value
        set(value) {
            mutableState.value = value
            listeners.toList().forEach { it(value) }
        }
    // Commands and callbacks run on Main; orchestration needs every transition, even between UI frames.
    fun addListener(listener: (WearableState) -> Unit) { listeners.add(listener) }
    fun removeListener(listener: (WearableState) -> Unit) { listeners.remove(listener) }
    private var generation = 0L
    private var acceptingEvents = false
    private var disconnecting: Deferred<Unit>? = null

    fun connect(scaleConfirmed: Boolean = false) {
        if (state.value.active || disconnecting != null) return
        generation++
        acceptingEvents = true
        snapshot = state.value.copy(commandPending = false, commandError = null)
        setStatus(WearableStatus.connecting, "Connecting to REHAB…")
        try { connectNative(scaleConfirmed) }
        catch (error: Exception) {
            if (error is CancellationException) throw error
            setStatus(WearableStatus.error, error.message ?: "Unable to connect. Check Wi-Fi and retry.")
        }
    }

    fun acceptEvent(json: String) {
        if (!acceptingEvents) return
        try {
            val value = decodeJson(json)
            when (value["type"]) {
                "status" -> {
                    val status = WearableStatus.entries.firstOrNull { it.name == value["status"] }
                        ?: throw IllegalArgumentException("Invalid wearable status.")
                    setStatus(if (status == WearableStatus.live && state.value.latest == null) WearableStatus.receiving else status,
                        value["message"] as? String ?: defaultMessage(status))
                }
                "sample" -> {
                    val sample = SensorSample.fromJson(value)
                    val analytics = if (value.containsKey("analytics")) retainedAnalytics(RehabAnalytics.fromJson(jsonMap(value["analytics"]))) else state.value.analytics
                    val now = nowMillis()
                    val history = if (sample.restart || state.value.latest?.let { sample.timeUs < it.timeUs } == true) emptyList() else state.value.history
                    snapshot = state.value.copy(latest = sample, analytics = analytics, status = WearableStatus.live,
                        message = "Receiving live sensor readings", history = immutable((history.filter { now - it.receivedAt <= 10000 } + HeelPoint(now, sample.fsr, sample.fsrLeft)).takeLast(100)))
                }
                "analytics" -> acceptAnalytics(RehabAnalytics.fromJson(jsonMap(value["analytics"])))
                else -> throw IllegalArgumentException("Invalid event type.")
            }
        } catch (_: IllegalArgumentException) {
            setStatus(WearableStatus.error, "Unsupported sensor data. Check the wearable firmware.")
        } catch (_: org.json.JSONException) {
            setStatus(WearableStatus.error, "Unsupported sensor data. Check the wearable firmware.")
        }
    }

    private fun retainedAnalytics(value: RehabAnalytics) = value.copy(summary = value.summary ?: state.value.analytics?.summary)
    private fun acceptAnalytics(value: RehabAnalytics) { snapshot = state.value.copy(analytics = retainedAnalytics(value)) }

    suspend fun sendSessionCommand(action: String, config: Map<String, Any?>? = null) {
        if (state.value.commandPending || disconnecting != null) return
        if (state.value.status != WearableStatus.live) {
            snapshot = state.value.copy(commandError = "Connect and wait for live readings before calibration.")
            return
        }
        val token = generation
        snapshot = state.value.copy(commandPending = true, commandError = null)
        // Caller cancellation cannot cancel an already-submitted native command or release exclusion.
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                val payload = buildMap<String, Any?> { put("action", action); if (config != null) put("config", config) }
                val response = commandNative(payload)
                if (token != generation) return@async
                acceptAnalytics(RehabAnalytics.fromJson(decodeJson(response)))
                if (action == "start" && state.value.analytics?.state == RehabState.active) {
                    snapshot = state.value.copy(analytics = state.value.analytics?.copy(summary = null))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (token == generation) snapshot = state.value.copy(commandError = error.message ?: "Session command failed. Check readings and retry.")
            } finally {
                if (token == generation) snapshot = state.value.copy(commandPending = false)
            }
        }.await()
    }

    suspend fun disconnect() {
        disconnecting?.let { it.await(); return }
        val token = ++generation
        acceptingEvents = false
        snapshot = state.value.copy(commandPending = true, commandError = null)
        setStatus(WearableStatus.disconnected, "Wearable disconnected.")
        val pending = scope.async(start = CoroutineStart.LAZY) {
            val frozenSnapshot = disconnectNative()
            if (token == generation && frozenSnapshot != null) {
                try {
                    acceptAnalytics(RehabAnalytics.fromJson(decodeJson(frozenSnapshot)))
                    snapshot = state.value.copy(analytics = state.value.analytics?.unavailable("Readings stopped. Repeat calibration before starting."))
                } catch (_: IllegalArgumentException) {
                    snapshot = state.value.copy(commandError = "Session summary unavailable. Repeat calibration after reconnecting.")
                } catch (_: org.json.JSONException) {
                    snapshot = state.value.copy(commandError = "Session summary unavailable. Repeat calibration after reconnecting.")
                }
            }
        }
        disconnecting = pending
        pending.invokeOnCompletion {
            if (disconnecting === pending) {
                disconnecting = null
                if (token == generation) snapshot = state.value.copy(commandPending = false)
            }
        }
        try { pending.await() }
        finally {
            if (pending.isCompleted && disconnecting === pending) {
                disconnecting = null
                if (token == generation) snapshot = state.value.copy(commandPending = false)
            }
        }
    }

    fun openWifiSettings() {
        try { openWifiSettingsNative() }
        catch (error: Exception) {
            if (error is CancellationException) throw error
            setStatus(WearableStatus.error, "Open Wi-Fi settings on your phone and join REHAB.")
        }
    }

    private fun setStatus(status: WearableStatus, message: String) {
        snapshot = if (status == WearableStatus.live) state.value.copy(status = status, message = message)
        else state.value.copy(status = status, message = message, latest = null, history = emptyList(), analytics = state.value.analytics?.unavailable(message))
    }
    private fun defaultMessage(status: WearableStatus) = when (status) {
        WearableStatus.receiving -> "Connected. Waiting for a valid sensor sample…"
        WearableStatus.reconnecting -> "Readings stopped. Reconnecting…"
        WearableStatus.disconnected -> "Wearable disconnected. Connect to try again."
        WearableStatus.connecting -> "Connecting to REHAB…"
        WearableStatus.live -> "Receiving live sensor readings"
        else -> "Check the wearable connection and retry."
    }
}
