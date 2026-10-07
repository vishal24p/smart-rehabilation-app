package com.example.rehab_monitor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun sample(time: Long = 1, restart: Boolean = false) = mapOf<String, Any?>(
    "type" to "sample", "time_us" to time, "restart" to restart,
    "thigh_accel" to listOf(1, 2, 3), "thigh_gyro" to listOf(4, 5, 6),
    "shin_accel" to listOf(7, 8, 9), "shin_gyro" to listOf(10, 11, 12),
    "fsr" to 1200, "scaled" to false,
)

internal fun analytics(state: String = "setup") = mapOf<String, Any?>(
    "state" to state, "reason" to "Follow the calibration instructions.", "progress" to 0.0,
    "angle_deg" to null, "rom_deg" to null, "cycles" to null, "last_cycle_s" to null,
    "heel_contact" to null, "heel_saturated" to false, "summary" to null,
)

internal fun summary() = mapOf("cycles" to 2, "rom_deg" to 60.0, "active_s" to 12.0,
    "cycle_times_s" to listOf(2.1, 2.2), "interrupted" to true)

internal fun json(value: Map<String, Any?>): String {
    fun wrap(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply { value.forEach { (key, item) -> put(key as String, wrap(item)) } }
        is List<*> -> org.json.JSONArray().apply { value.forEach { put(wrap(it)) } }
        else -> value
    }
    return wrap(value).toString()
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WearableControllerTest {
    @Test fun cancelledCommandCallerKeepsExclusionUntilNativeCompletion() = runTest {
        val native = CompletableDeferred<String>()
        var submissions = 0
        val controller = WearableController(this, {}, { null }, { submissions++; native.await() }, {}, { 0 })
        controller.connect()
        controller.acceptEvent(json(sample()))
        val caller = launch { controller.sendSessionCommand("standing") }
        runCurrent()
        caller.cancel()
        caller.join()
        assertTrue(caller.isCancelled)
        assertTrue(controller.state.value.commandPending)
        controller.sendSessionCommand("standing")
        assertEquals(1, submissions)
        native.complete(json(analytics("ready")))
        runCurrent()
        assertFalse(controller.state.value.commandPending)
        assertEquals(RehabState.ready, controller.state.value.analytics?.state)
        assertTrue(caller.isCancelled)
    }

    @Test fun orchestrationObservesEveryRapidAnalyticsTransition() = runTest {
        val controller = WearableController(this, {}, { null }, { json(analytics()) }, {}, { 0 })
        val transitions = mutableListOf<String>()
        val listener: (WearableState) -> Unit = { it.thigh?.let { transitions.add(it.state) } }
        controller.addListener(listener)
        controller.connect()
        for (state in listOf("zeroing", "active", "ended")) {
            controller.acceptEvent(json(mapOf("type" to "analytics", "analytics" to (analytics() +
                ("thigh" to mapOf("state" to state, "exercise_id" to "squat", "reason" to null, "zero_progress" to 0.0, "repetitions" to 0))))))
        }
        assertEquals(listOf("zeroing", "active", "ended"), transitions)
        controller.removeListener(listener)
    }

    @Test fun cancelledDisconnectWaiterDoesNotBlockNextConnection() = runTest {
        val stop = CompletableDeferred<String?>()
        var connects = 0
        val controller = WearableController(this, { connects++ }, { stop.await() }, { json(analytics()) }, {}, { 0 })
        controller.connect()
        val waiter = launch { controller.disconnect() }
        runCurrent()
        waiter.cancel()
        stop.complete(null)
        runCurrent()
        controller.connect()
        assertEquals(2, connects)
    }

    @Test fun receivingBeforeSampleAndStoppedReadingsClear() = runTest {
        val controller = WearableController(this, {}, { null }, { json(analytics()) }, {}, { 0 })
        controller.connect()
        controller.acceptEvent("""{"type":"status","status":"live"}""")
        assertEquals(WearableStatus.receiving, controller.state.value.status)
        assertNull(controller.state.value.latest)
        controller.acceptEvent(json(sample()))
        assertEquals(1200, controller.state.value.latest?.fsr)
        controller.acceptEvent("""{"type":"status","status":"reconnecting"}""")
        assertNull(controller.state.value.latest)
        assertTrue(controller.state.value.history.isEmpty())
    }

    @Test fun historyBoundsAndTimestampRestart() = runTest {
        var now = 0L
        val controller = WearableController(this, {}, { null }, { json(analytics()) }, {}, { now })
        controller.connect()
        repeat(115) { now = it * 100L; controller.acceptEvent(json(sample(it + 1L))) }
        assertEquals(100, controller.state.value.history.size)
        now += 11000
        controller.acceptEvent(json(sample(200)))
        assertEquals(1, controller.state.value.history.size)
        controller.acceptEvent(json(sample(1)))
        assertEquals(1, controller.state.value.history.size)
        controller.acceptEvent(json(sample(2, true)))
        assertEquals(1, controller.state.value.history.size)
    }

    @Test fun summaryRetainedUntilSuccessfulLegacyStart() = runTest {
        val controller = WearableController(this, {}, { null }, { json(analytics("active")) }, {}, { 0 })
        controller.connect()
        controller.acceptEvent(json(sample() + ("analytics" to (analytics("ended") + ("summary" to summary())))))
        val previous = controller.state.value.analytics?.summary
        controller.acceptEvent(json(mapOf("type" to "analytics", "analytics" to analytics("ready"))))
        assertEquals(previous, controller.state.value.analytics?.summary)
        controller.sendSessionCommand("start")
        assertNull(controller.state.value.analytics?.summary)
    }

    @Test fun disconnectCoalescesAndRejectsLateEventsAndCommands() = runTest {
        val command = CompletableDeferred<String>()
        val stop = CompletableDeferred<String?>()
        var connects = 0
        var commands = 0
        var stops = 0
        val controller = WearableController(this, { connects++ }, { stops++; stop.await() },
            { commands++; command.await() }, {}, { 0 })
        controller.connect()
        controller.acceptEvent(json(sample()))
        val first = launch { controller.sendSessionCommand("standing") }
        runCurrent()
        controller.sendSessionCommand("standing")
        assertEquals(1, commands)
        val disconnect = launch { controller.disconnect() }
        runCurrent()
        val duplicate = launch { controller.disconnect() }
        runCurrent()
        controller.connect()
        assertEquals(1, connects)
        assertEquals(1, stops)
        assertTrue(controller.state.value.commandPending)
        controller.acceptEvent(json(sample(2)))
        assertNull(controller.state.value.latest)
        command.completeExceptionally(IllegalStateException("old failure"))
        stop.complete(json(analytics("interrupted") + ("summary" to summary())))
        first.join(); disconnect.join(); duplicate.join()
        assertNull(controller.state.value.commandError)
        assertEquals(2, controller.state.value.analytics?.summary?.cycles)
        assertFalse(controller.state.value.commandPending)
        controller.connect()
        controller.acceptEvent(json(sample(3)))
        assertEquals(3L, controller.state.value.latest?.timeUs)
    }

    @Test fun malformedEventClearsLiveValues() = runTest {
        val controller = WearableController(this, {}, { null }, { json(analytics()) }, {}, { 0 })
        controller.connect()
        controller.acceptEvent(json(sample()))
        controller.acceptEvent(json(sample(2) + ("fsr" to 4096)))
        assertEquals(WearableStatus.error, controller.state.value.status)
        assertNull(controller.state.value.latest)
        assertTrue(controller.state.value.history.isEmpty())
    }

    @Test fun oldCommandCannotMutateReconnectedGeneration() = runTest {
        val response = CompletableDeferred<String>()
        val controller = WearableController(this, {}, { null }, { response.await() }, {}, { 0 })
        controller.connect()
        controller.acceptEvent(json(sample()))
        val command = launch { controller.sendSessionCommand("standing") }
        runCurrent()
        controller.disconnect()
        controller.connect()
        controller.acceptEvent(json(sample(20) + ("analytics" to analytics("ready"))))
        response.complete(json(analytics("active")))
        command.join()
        assertEquals(20L, controller.state.value.latest?.timeUs)
        assertEquals(RehabState.ready, controller.state.value.analytics?.state)
        assertNull(controller.state.value.commandError)
    }
}
