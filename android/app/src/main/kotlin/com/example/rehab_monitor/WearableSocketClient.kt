package com.example.rehab_monitor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.Socket
import java.net.SocketTimeoutException

sealed interface SocketConnectionState {
    object Idle : SocketConnectionState
    object Connecting : SocketConnectionState
    object Receiving : SocketConnectionState
    data class Reconnecting(val attempt: Int, val delayMs: Long, val reason: String) : SocketConnectionState
    data class Closed(val reason: String) : SocketConnectionState
    data class Error(val code: String, val message: String) : SocketConnectionState
}

class WearableSocketClient(
    private val socketProvider: suspend () -> Socket,
    private val parserFactory: () -> ((String) -> String?),
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val delayProvider: suspend (Long) -> Unit = { delay(it) },
    private val interruptSession: suspend () -> Unit = {},
    private val diagnostic: ((String) -> Unit)? = null,
    private val channelCapacity: Int = 64,
    private val backoffSchedule: LongArray = longArrayOf(1000L, 2000L, 5000L),
    private val sampleThrottleMs: Long = 100L
) {
    class ProtocolException(message: String) : IOException(message)

    private val _events = MutableSharedFlow<String>(
        replay = 1,
        extraBufferCapacity = channelCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _connectionState = MutableStateFlow<SocketConnectionState>(SocketConnectionState.Idle)
    val connectionState: StateFlow<SocketConnectionState> = _connectionState.asStateFlow()

    @Volatile private var activeSocket: Socket? = null
    @Volatile private var running = false
    private var workerJob: Job? = null

    val isRunning: Boolean
        get() = running

    fun start() = synchronized(this) {
        if (running) return
        running = true
        _connectionState.value = SocketConnectionState.Connecting
        workerJob = scope.launch { runLoop() }
    }

    fun stop(reason: String = "client_stopped") {
        synchronized(this) {
            if (!running && workerJob == null) return
            running = false
        }
        workerJob?.cancel()
        workerJob = null
        try {
            activeSocket?.close()
        } catch (_: IOException) {}
        activeSocket = null
        if (_connectionState.value !is SocketConnectionState.Error) {
            _connectionState.value = SocketConnectionState.Closed(reason)
        }
    }

    private suspend fun runLoop() {
        var retry = 0
        while (running && currentCoroutineContext().isActive) {
            var connected: Socket? = null
            try {
                _connectionState.value = SocketConnectionState.Connecting
                connected = withContext(ioDispatcher) { socketProvider() }
                synchronized(this) {
                    if (!running) {
                        connected.close()
                        return
                    }
                    activeSocket = connected
                }
                connected.soTimeout = 1000
                _connectionState.value = SocketConnectionState.Receiving
                emitStatus("receiving", "waiting_for_samples", "Connected to Wi-Fi. Waiting for sensor readings.")

                read(connected, parserFactory()) { retry = 0 }

                if (running) throw IOException("Wearable closed stream")
            } catch (_: CancellationException) {
                break
            } catch (error: ProtocolException) {
                diagnose("transport_failure kind=protocol exception=${error.javaClass.simpleName}")
                _connectionState.value = SocketConnectionState.Error("invalid_protocol", error.message ?: "Invalid protocol")
                emitStatus("error", "invalid_protocol", "Wearable data format is unsupported. Check the firmware CSV header.")
                break
            } catch (error: ConnectException) {
                if (!running) break
                diagnose("transport_failure kind=connect exception=${error.javaClass.simpleName}")
                runCatching { interruptSession() }
                val delayMs = backoffSchedule[minOf(retry, backoffSchedule.lastIndex)]
                _connectionState.value = SocketConnectionState.Reconnecting(retry + 1, delayMs, "connection_refused")
                emitStatus("reconnecting", "connection_refused", "Wearable TCP connection refused. Check power and firmware port 5000. Retrying.")
            } catch (error: IOException) {
                if (!running) break
                val reason = when {
                    error is SocketTimeoutException -> "timeout"
                    error.message == "Wearable closed stream" -> "peer_closed"
                    else -> "socket_io"
                }
                diagnose("transport_failure kind=io reason=$reason exception=${error.javaClass.simpleName}")
                runCatching { interruptSession() }
                val delayMs = backoffSchedule[minOf(retry, backoffSchedule.lastIndex)]
                _connectionState.value = SocketConnectionState.Reconnecting(retry + 1, delayMs, reason)
                emitStatus("reconnecting", "connection_lost", "Sensor readings stopped. Check wearable power. Reconnecting.")
            } catch (error: RuntimeException) {
                diagnose("transport_failure kind=processing exception=${error.javaClass.simpleName}")
                _connectionState.value = SocketConnectionState.Error("processing_failed", error.message ?: "Processing failed")
                emitStatus("error", "processing_failed", "Sensor processing failed. Disconnect and retry.")
                break
            } finally {
                withContext(NonCancellable) {
                    try { connected?.close() } catch (_: IOException) {}
                    synchronized(this@WearableSocketClient) {
                        if (activeSocket === connected) activeSocket = null
                    }
                }
            }

            if (running && currentCoroutineContext().isActive) {
                val delayMs = backoffSchedule[minOf(retry++, backoffSchedule.lastIndex)]
                try {
                    delayProvider(delayMs)
                } catch (_: CancellationException) {
                    break
                }
            }
        }
        synchronized(this) {
            running = false
            if (_connectionState.value !is SocketConnectionState.Error && _connectionState.value !is SocketConnectionState.Closed) {
                _connectionState.value = SocketConnectionState.Closed("loop_ended")
            }
        }
    }

    private suspend fun read(connected: Socket, parse: (String) -> String?, valid: () -> Unit) = withContext(ioDispatcher) {
        val input = connected.getInputStream()
        val buffer = ByteArray(512)
        val frame = ByteArrayOutputStream(513)
        var lastValid = clock()
        var lastEmission: Long? = null
        var receivedFrames = false
        var receivedValid = false
        var pendingRestart = false

        fun checkDeadline() {
            val idleMs = clock() - lastValid
            if (idleMs >= 10000) {
                if (receivedFrames && !receivedValid) throw ProtocolException("No valid samples")
                throw SocketTimeoutException("Sensor readings stale")
            }
        }

        while (running && currentCoroutineContext().isActive) {
            val count = try { input.read(buffer) } catch (_: SocketTimeoutException) { 0 }
            checkDeadline()
            if (count < 0) throw IOException("Wearable closed stream")

            for (i in 0 until count) {
                if (!running || !currentCoroutineContext().isActive) return@withContext
                val byte = buffer[i]
                if (byte == '\n'.code.toByte()) {
                    val line = frame.toString(Charsets.UTF_8.name()).removeSuffix("\r")
                    frame.reset()
                    receivedFrames = true
                    if (line.toByteArray(Charsets.UTF_8).size > 512) throw ProtocolException("Frame too long")

                    val sample = parse(line)
                    if (sample != null) {
                        receivedValid = true
                        lastValid = clock()
                        valid()
                        pendingRestart = pendingRestart || sample.contains("\"restart\":true")
                        if (lastEmission == null || lastValid - lastEmission >= sampleThrottleMs) {
                            val emitted = if (pendingRestart) sample.replace("\"restart\":false", "\"restart\":true") else sample
                            pendingRestart = false
                            lastEmission = lastValid
                            _events.tryEmit(emitted)
                        }
                    }
                } else {
                    if (frame.size() >= 513) throw ProtocolException("Frame too long")
                    frame.write(byte.toInt())
                }
                checkDeadline()
            }
            checkDeadline()
        }
    }

    private fun emitStatus(state: String, code: String, message: String) {
        val json = "{\"type\":\"status\",\"status\":\"$state\",\"code\":\"$code\",\"message\":\"$message\"}"
        diagnose(json)
        _events.tryEmit(json)
    }

    private fun diagnose(message: String) {
        runCatching { diagnostic?.invoke(message) }
    }
}
