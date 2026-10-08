package com.example.rehab_monitor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.example.rehab_monitor.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class LiveSensorScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun store() = RehabStore(ExerciseReferenceStore(InstrumentationRegistry.getInstrumentation().targetContext, "live_${UUID.randomUUID()}.db"))
    private fun response(state: RehabState = RehabState.setup, summary: RehabSummary? = null) =
        JSONObject(RehabAnalytics(state, null, .4, summary = summary).toJson()).toString()
    private fun sample(scaled: Boolean = false, shin: Boolean = true, state: RehabState = RehabState.setup) =
        JSONObject(SensorSample(1, false, if (scaled) listOf(.2, -.3, .4) else listOf(1.0, 2.0, 3.0),
            listOf(4.0, 5.0, 6.0), if (shin) listOf(7.0, 8.0, 9.0) else null,
            if (shin) listOf(10.0, 11.0, 12.0) else null, 1200, 800, scaled).toJson() +
            mapOf("type" to "sample", "analytics" to RehabAnalytics(state, null, .4, heelShareRight = 60.0, heelShareLeft = 40.0).toJson())).toString()

    private fun select(label: String, value: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.onNodeWithText(value).performClick()
    }
    private fun configure() {
        select("Thigh hinge axis", "Y"); select("Shin hinge axis", "Z")
        select("Thigh axis direction", "Positive (+)"); select("Shin axis direction", "Negative (−)")
        compose.onNodeWithText("Mounting and signed axes verified").performScrollTo().performClick()
        compose.onNodeWithText("Confirm setup").performScrollTo().performClick()
    }

    @Test fun rawDetailsPressureAndLossStayHonestWithCollapsedCalibration() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        var scale: Boolean? = null
        val connection = WearableController(scope, { scale = it }, { null }, { response() }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { LiveSensorScreen(connection, store) } } }
            compose.onNodeWithText("No sensors connected").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Connect wearable").performScrollTo().performClick()
            assertEquals(false, scale)
            compose.runOnIdle { connection.acceptEvent(sample(shin = false)) }
            compose.onNodeWithText("Right leg more").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Thigh · MPU 0x69").assertDoesNotExist()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onNodeWithText("Thigh · MPU 0x69").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText("Acceleration · raw counts").assertCountEquals(1)
            compose.onNodeWithText("X  1").assertExists()
            compose.onNodeWithText("Shin · MPU 0x68").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Sensor readings unavailable in this stream").assertExists()
            compose.onNodeWithContentDescription("Heel ADC graph. 1 recent readings; latest 1200 out of 1023.").performScrollTo().assertExists()
            compose.onNodeWithText("Left heel ADC · last 10 seconds").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("ADC: 800 / 1023").assertExists()
            compose.runOnIdle { connection.acceptEvent("""{"type":"status","status":"reconnecting"}""") }
            compose.onNodeWithText("Right leg more").assertDoesNotExist()
            compose.onNodeWithText("No readings yet").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Heel ADC graph has no live readings.").assertExists()
            assertNull(connection.state.value.latest); assertTrue(connection.state.value.history.isEmpty())
        } finally { store.close(); scope.cancel() }
    }

    @Test fun permissionErrorNeedsExplicitRetryAndConfirmedRangesProduceScaledSemanticAxes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val connects = mutableListOf<Boolean>()
        val connection = WearableController(scope, { connects.add(it) }, { null }, { response() }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { LiveSensorScreen(connection, store) } } }
            compose.onNodeWithText("Calibration & setup").performClick()
            compose.onNodeWithText("IMU ranges confirmed").performScrollTo().performClick()
            compose.onNodeWithText("Connect wearable").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent("""{"type":"status","status":"error","message":"Nearby Wi-Fi permission denied. Allow it in Settings."}""") }
            compose.onNodeWithText("Nearby Wi-Fi permission denied. Allow it in Settings.").assertExists()
            assertEquals(listOf(true), connects)
            compose.onNodeWithText("Retry connection").performClick()
            compose.runOnIdle { connection.acceptEvent(sample(scaled = true)) }
            compose.onNodeWithText("IMU ranges confirmed").assertIsNotEnabled()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onAllNodesWithText("Acceleration · g").assertCountEquals(2)
            compose.onAllNodesWithText("Angular velocity · °/s").assertCountEquals(2)
            compose.onNodeWithContentDescription("Thigh · MPU 0x69 Acceleration X 0.20 g").assertExists()
            assertEquals(listOf(true, true), connects)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun fullLegacyFlowCommandsAndFrozenSummaryWithNarrowLargeText() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val commands = mutableListOf<Map<String, Any?>>()
        val connection = WearableController(scope, {}, { null }, {
            commands.add(it)
            response(when (it["action"]) {
                "heel_unloaded" -> RehabState.heelUnloaded; "heel_loaded" -> RehabState.heelLoaded
                "standing" -> RehabState.standing; "movement" -> RehabState.movement
                "finish_movement" -> RehabState.ready; "start" -> RehabState.active; "end" -> RehabState.ended
                else -> RehabState.setup
            }, if (it["action"] == "end") RehabSummary(2, 60.0, 12.0, listOf(2.1, 2.2), false) else null)
        }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(16.dp)) { RehabSessionPanel(connection, rangesConfirmed = true) }
            } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()) }
            compose.onNodeWithContentDescription("Board axis direction guide", substring = true).assertExists()
            compose.onNodeWithText("Ready for standing reference").performScrollTo().assertIsNotEnabled()
            configure()
            compose.onNodeWithText("Capture unloaded heels").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Calibration progress").assertExists()
            compose.runOnIdle { connection.acceptEvent(sample()) }
            compose.onNodeWithText("Capture loaded heels").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample()) }
            compose.onNodeWithText("Ready for standing reference").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(JSONObject(mapOf("type" to "analytics", "analytics" to RehabAnalytics(RehabState.movementReady, null, 1.0).toJson())).toString()) }
            compose.onNodeWithText("Ready for movement check").performScrollTo().performClick()
            compose.onNodeWithText("Finish movement check").performScrollTo().performClick()
            compose.onNodeWithText("Start session").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("End session").performScrollTo().performClick()
            compose.onNodeWithText("Session summary").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("2 completed cycles").assertExists()
            compose.onNodeWithText("Completed cycle durations: 2.1 s, 2.2 s").assertExists()
            assertEquals(listOf("configure", "heel_unloaded", "heel_loaded", "standing", "movement", "finish_movement", "start", "end"), commands.map { it["action"] })
            assertEquals(mapOf("index" to 2, "sign" to -1), (commands.first()["config"] as Map<*, *>)["shin_axis"])
        } finally { scope.cancel() }
    }

    @Test fun missingShinAllowsHeelCaptureAndPendingFailureCanRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val gate = CompletableDeferred<String>()
        var commands = 0
        val connection = WearableController(scope, {}, { null }, { commands++; if (commands == 1) gate.await() else response() }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { RehabSessionPanel(connection) } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample(shin = false)) }
            compose.onNodeWithText("Confirm setup").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Capture unloaded heels").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Capture loaded heels").assertIsNotEnabled()
            compose.onNodeWithText("Sending session command…").assertExists()
            gate.completeExceptionally(IllegalStateException("Wait for readings and retry."))
            compose.waitUntil(5000) { !connection.state.value.commandPending }
            compose.onNodeWithText("Wait for readings and retry.").assertExists()
            compose.onNodeWithText("Capture unloaded heels").performClick()
            compose.onNodeWithContentDescription("Estimated knee bend from standing: unavailable").performScrollTo().assertExists()
            assertEquals(2, commands)
        } finally { scope.cancel() }
    }

    @Test fun backgroundFreezesSummaryAndRouteExitStopsWithoutResumeReconnect() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        lateinit var registry: LifecycleRegistry; var connects = 0; var stops = 0
        val owner = object : LifecycleOwner { override val lifecycle: Lifecycle get() = registry }
        val summary = RehabSummary(2, 60.0, 12.0, listOf(2.1, 2.2), true)
        val connection = WearableController(scope, { connects++ }, { stops++; response(RehabState.interrupted, summary) }, { response() }, {}, { 0 })
        var showing by mutableStateOf(true)
        compose.runOnIdle { registry = LifecycleRegistry(owner); registry.currentState = Lifecycle.State.RESUMED }
        try {
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { if (showing) LiveSensorScreen(connection, store) }
            } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample(state = RehabState.active)); registry.currentState = Lifecycle.State.CREATED }
            compose.waitUntil(5000) { !connection.state.value.commandPending }
            compose.runOnIdle { registry.currentState = Lifecycle.State.RESUMED }
            compose.onNodeWithText("Calibration & setup").performClick()
            compose.onNodeWithText("Interrupted session summary").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("2 completed cycles").assertExists()
            compose.onNodeWithText("Start session").performScrollTo().assertIsNotEnabled()
            assertNull(connection.state.value.latest); assertTrue(connection.state.value.history.isEmpty()); assertEquals(1, connects)
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()); showing = false }
            compose.waitUntil(5000) { connection.state.value.status == WearableStatus.disconnected }
            assertTrue(stops >= 2); assertEquals(2, connects)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun gaitDiagnosticSeamUsesForefoot4095WithoutOwningDisconnect() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); var stops = 0
        val connection = WearableController(scope, {}, { stops++; null }, { response() }, {}, { 0 })
        var showing by mutableStateOf(true)
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { if (showing) SensorDetails(connection, gaitMode = true) } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()) }
            compose.onNodeWithText("Sensor details").performClick()
            compose.onNodeWithText("Forefoot ADC · last 10 seconds").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("ADC: 1200 / 4095").assertExists()
            compose.onNodeWithText("Left forefoot ADC · last 10 seconds").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Heel pressure").assertDoesNotExist()
            compose.runOnIdle { showing = false }
            assertEquals(0, stops); assertEquals(WearableStatus.live, connection.state.value.status)
        } finally { scope.cancel() }
    }

    @Test fun shellSensorsRouteDisconnectsAndPreservesFinalSummaryOnTabExit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val summary = RehabSummary(2, 60.0, 12.0, listOf(2.1, 2.2), true)
        val connection = WearableController(scope, {}, { response(RehabState.interrupted, summary) }, { response() }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { RehabApp(connection, store) } }
            compose.onNodeWithText("Sensors").performClick()
            compose.onNodeWithText("Connect wearable").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(state = RehabState.active)) }
            compose.onNodeWithText("Right leg more").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Home").performClick()
            compose.waitUntil(5000) { connection.state.value.status == WearableStatus.disconnected && !connection.state.value.commandPending }
            assertNull(connection.state.value.latest); assertTrue(connection.state.value.history.isEmpty())
            assertEquals(summary, connection.state.value.analytics?.summary)
            compose.onNodeWithText("Sensors").performClick()
            compose.onNodeWithText("Retry connection").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Calibration & setup").performScrollTo().performClick()
            compose.onNodeWithText("Interrupted session summary").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Start session").performScrollTo().assertIsNotEnabled()
        } finally { store.close(); scope.cancel() }
    }

    @Test fun managedChildKeepsPressureOutsideDetailsAndConnectionAcrossChildReturn() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store(); var stops = 0
        val connection = WearableController(scope, {}, { stops++; null }, { response() }, {}, { 0 })
        val controller = WorkoutController(connection, mapOf("squat" to 2, "sit_to_stand" to 2), store::saveSession, scope)
        withContext(Dispatchers.Main) { controller.start(); connection.connect(); connection.acceptEvent(sample()) }
        try {
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(16.dp)) { WorkoutSessionScreen(controller, store, onFinished = {}) }
            } } }
            compose.onNodeWithText("Squat").performScrollTo().performClick()
            compose.onNodeWithText("Thigh · MPU 0x69").assertDoesNotExist()
            compose.onNodeWithText("Right leg more").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onNodeWithText("Thigh · MPU 0x69").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onNodeWithText("Back to session").performScrollTo().performClick()
            compose.onNodeWithText("Choose an exercise").performScrollTo().assertIsDisplayed()
            assertEquals(0, stops); assertEquals(WearableStatus.live, connection.state.value.status)
        } finally { store.close(); scope.cancel() }
    }
}
