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

class GaitScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun store() = RehabStore(ExerciseReferenceStore(InstrumentationRegistry.getInstrumentation().targetContext, "gait_${UUID.randomUUID()}.db"))
    private fun reference(date: String = "2026-10-06T12:00:00Z") = GaitReference(date, 10, 11,
        gaitTimingKeys.associateWith { if (it == "cadence_spm") 120.0 else if (it.contains("stride")) 1.0 else .5 })
    private fun metrics() = GaitMetrics.fromJson(GaitMetrics.empty().toJson() + mapOf("duration_s" to 20.0,
        "right_strides" to 10, "left_strides" to 11, "right_steps" to 12, "left_steps" to 13, "speed_mps" to 1.5) + reference().metrics)
    private fun gait(state: String, preview: GaitReference? = null, summary: GaitSummary? = null, reason: String? = null) =
        GaitAnalytics(state, reason, .4, metrics(), referencePreview = preview, summary = summary)
    private fun response(value: GaitAnalytics) = JSONObject(RehabAnalytics(RehabState.setup, null, 0.0, gait = value).toJson()).toString()
    private fun sample(value: GaitAnalytics = gait("setup")) = JSONObject(
        SensorSample(1, false, listOf(.2, -.3, .4), listOf(4.0, 5.0, 6.0), listOf(7.0, 8.0, 9.0),
            listOf(10.0, 11.0, 12.0), 1200, 800, true).toJson() +
            mapOf("type" to "sample", "analytics" to RehabAnalytics(RehabState.setup, null, 0.0, gait = value).toJson())).toString()
    private fun emit(connection: WearableController, value: GaitAnalytics) = compose.runOnIdle {
        connection.acceptEvent(JSONObject(mapOf("type" to "analytics", "analytics" to
            RehabAnalytics(RehabState.setup, null, 0.0, gait = value).toJson())).toString())
    }
    private fun select(label: String, value: String) {
        compose.onNodeWithText(label).performScrollTo().performClick(); compose.onNodeWithText(value).performClick()
    }
    private fun setup() {
        select("Thigh hinge axis", "Y"); select("Shin hinge axis", "Z")
        select("Thigh axis direction", "Positive (+)"); select("Shin axis direction", "Negative (−)")
        compose.onNodeWithText("IMUs use ±2g and ±250°/s; FSR values use 0–4095").performScrollTo().performClick()
        compose.onNodeWithText("Right-leg mounting and signed axes verified").performScrollTo().performClick()
        compose.onNodeWithText("Left/right forefoot labels verified by loading each sensor").performScrollTo().performClick()
        compose.onNodeWithText("Confirm gait setup").performScrollTo().performClick()
    }

    @Test fun offlineSetupFitsNarrowLargeTextAndNeverFabricatesMeasurements() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val connection = WearableController(scope, {}, { null }, { error("No commands offline") }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(16.dp)) { GaitSessionScreen(connection, store, {}) }
            } } }
            compose.onNodeWithText("Gait sensor setup").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Thigh hinge axis").performScrollTo().assertIsEnabled()
            compose.onNodeWithText("Confirm gait setup").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("gait-distance").performScrollTo().performTextInput("NaN")
            compose.onNodeWithText("Start baseline walk").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Start comparison walk").assertIsNotEnabled()
            compose.onNodeWithText("Heel signal share").assertDoesNotExist()
            compose.onNodeWithText("Live walk measurements").assertDoesNotExist()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Forefoot ADC graph has no live readings.").performScrollTo().assertIsDisplayed()
        } finally { store.close(); scope.cancel() }
    }

    @Test fun realScreenManualCalibrationBaselineSaveAndComparisonCarryExactReference() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val sent = mutableListOf<Map<String, Any?>>()
        val preview = reference()
        var scale: Boolean? = null
        val connection = WearableController(scope, { scale = it }, { null }, {
            sent.add(it)
            response(when (it["action"]) {
                "gait_forefoot_unloaded" -> gait("forefoot_unloaded")
                "gait_forefoot_loaded" -> gait("forefoot_loaded")
                "gait_standing" -> gait("standing")
                "gait_reference_begin" -> gait("recording")
                "gait_reference_finish" -> gait("reference_ready", preview, GaitSummary(metrics(), null, emptyList(), false))
                "gait_session_begin" -> gait("active")
                "gait_session_end" -> gait("ended", summary = GaitSummary(metrics(), "within_reference", emptyList(), false))
                else -> gait("setup")
            })
        }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { GaitSessionScreen(connection, store, {}) } } }
            compose.onNodeWithText("Connect wearable").performScrollTo().performClick()
            assertEquals(true, scale)
            compose.runOnIdle { connection.acceptEvent(sample()) }; setup()
            assertEquals(true, (sent.first()["config"] as Map<*, *>)["forefoot_mapping_confirmed"])
            compose.onNodeWithText("Capture unloaded forefeet").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Gait calibration progress").assertExists()
            compose.onNodeWithText("Capture loaded forefeet").assertIsNotEnabled()
            emit(connection, gait("setup"))
            compose.onNodeWithText("Capture loaded forefeet").performScrollTo().performClick(); emit(connection, gait("setup"))
            compose.onNodeWithText("Calibrate standing").performScrollTo().performClick()
            assertFalse(sent.any { it["action"] == "gait_reference_begin" })
            emit(connection, gait("ready"))
            compose.onNodeWithTag("gait-distance").performScrollTo().performTextInput("12")
            compose.onNodeWithText("Start comparison walk").assertIsNotEnabled()
            compose.onNodeWithText("Start baseline walk").performScrollTo().performClick()
            compose.onNodeWithTag("gait-distance").assertIsNotEnabled()
            compose.onNodeWithText("Baseline walk recording").assertExists()
            compose.onAllNodesWithText("After Stop", useUnmergedTree = true).assertCountEquals(3)
            compose.onNodeWithText("Stop walk").performScrollTo().performClick()
            compose.onNodeWithText("Baseline preview — save only if this was your intended reference walk.").performScrollTo().assertIsDisplayed()
            assertNull(store.loadGait())
            compose.onNodeWithText("Save baseline").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Replace saved baseline").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Replace saved baseline").assertIsNotEnabled()
            assertEquals(preview, store.loadGait())
            compose.onNodeWithText("Start comparison walk").performScrollTo().performClick()
            val config = sent.last()["config"] as Map<*, *>
            assertEquals(12.0, config["distance_m"]); assertEquals(20.0, config["tolerance_pct"]); assertEquals(preview.toJson(), config["reference"])
            compose.onNodeWithText("Comparison walk recording").assertExists()
            compose.onNodeWithText("Stop walk").performScrollTo().performClick()
            compose.onNodeWithText("Within reference").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Trial average speed (m/s): 1.50").assertExists()
            assertEquals(listOf("gait_configure", "gait_forefoot_unloaded", "gait_forefoot_loaded", "gait_standing",
                "gait_reference_begin", "gait_reference_finish", "gait_session_begin", "gait_session_end"), sent.map { it["action"] })
            compose.onNodeWithText("Heel signal share").assertDoesNotExist()
            compose.onNodeWithText("Sensor details").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Forefoot ADC graph. 1 recent readings; latest 1200 out of 4095.").performScrollTo().assertIsDisplayed()
        } finally { store.close(); scope.cancel() }
    }

    @Test fun failedLoadAndReplacementRenderRetryAndRetainPriorBaseline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val connection = WearableController(scope, {}, { null }, { response(gait("setup")) }, {}, { 0 })
        val old = reference(); val preview = reference("2026-10-06T13:00:00Z")
        var loadFailed = true; var saveFailed = true; var saved = old
        lateinit var form: GaitSessionState
        try {
            compose.setContent { RehabTheme {
                form = remember { GaitSessionState(connection, { if (loadFailed) error("Load failed"); saved }, { if (saveFailed) error("Save failed"); saved = it; it }) }
                LaunchedEffect(form) { form.load() }
                DisposableEffect(form) { onDispose { form.dispose() } }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { GaitSessionContent(connection, form, {}) }
            } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample(gait("reference_ready", preview))) }
            compose.onNodeWithText("Could not load baseline. Retry loading before replacing it.").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Save baseline").assertIsNotEnabled()
            compose.runOnIdle { loadFailed = false }
            compose.onNodeWithText("Retry loading baseline").performScrollTo().performClick()
            compose.onNodeWithText("Replace saved baseline").performScrollTo().performClick()
            compose.onNodeWithText("Baseline was not saved. Your previous baseline is retained. Retry.").performScrollTo().assertIsDisplayed()
            assertEquals(old, saved); compose.onNodeWithText("Replace saved baseline").assertIsEnabled()
            compose.runOnIdle { saveFailed = false }
            compose.onNodeWithText("Replace saved baseline").performScrollTo().performClick()
            compose.onNodeWithText("Replace saved baseline").assertIsNotEnabled(); assertEquals(preview, saved)
        } finally { scope.cancel() }
    }

    @Test fun pendingCommandsBlockBackAndCalibrationCancelDoesNotStartWalking() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val gate = CompletableDeferred<String>(); var hold = false; var backs = 0
        val sent = mutableListOf<String>(); lateinit var form: GaitSessionState
        val connection = WearableController(scope, {}, { null }, {
            sent.add(it["action"] as String)
            if (hold) gate.await() else response(gait(if (it["action"] == "gait_standing") "standing" else "setup"))
        }, {}, { 0 })
        try {
            compose.setContent { RehabTheme {
                form = remember { GaitSessionState(connection, { null }, { it }) }
                LaunchedEffect(form) { form.load() }; DisposableEffect(form) { onDispose { form.dispose() } }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { GaitSessionContent(connection, form, { backs++ }) }
            } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()) }; setup()
            compose.onNodeWithText("Calibrate standing").performScrollTo().performClick()
            compose.onNodeWithText("Cancel calibration").performScrollTo().performClick()
            assertEquals("gait_cancel", sent.last()); assertFalse(form.configured)
            compose.onNodeWithText("Start baseline walk").assertIsNotEnabled()
            hold = true; compose.onNodeWithText("Confirm gait setup").performScrollTo().performClick()
            compose.onNodeWithText("Back to Home").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Confirm gait setup").assertIsNotEnabled()
            compose.onNodeWithText("Sending gait command…").assertExists(); assertEquals(0, backs)
            compose.runOnIdle { gate.completeExceptionally(IllegalStateException("Check readings and retry")) }
            compose.onNodeWithText("Check readings and retry").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Confirm gait setup").assertIsEnabled()
        } finally { scope.cancel() }
    }

    @Test fun summaryClassificationAndUnavailableMetricsUseHumanLabels() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val connection = WearableController(scope, {}, { null }, { response(gait("setup")) }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { GaitSessionScreen(connection, store, {}) } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample(gait("ended", summary = GaitSummary(metrics(), "insufficient_data", emptyList(), false)))) }
            compose.onNodeWithText("Insufficient data", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Right forefoot loaded, mean (s): unavailable").assertExists()
            emit(connection, gait("ended", summary = GaitSummary(metrics(), "outside_reference", listOf(GaitDeviation("cadence_spm", 25.0)), false)))
            compose.onNodeWithText("Outside reference").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Cadence (steps/min) differs by 25.0%.").assertExists()
            compose.onNodeWithText("cadence_spm").assertDoesNotExist(); compose.onNodeWithText("Abnormal").assertDoesNotExist()
            emit(connection, gait("ended", summary = GaitSummary(metrics(), null, emptyList(), false)))
            compose.onNodeWithText("Reference walk captured; no comparison made.").assertExists()
        } finally { store.close(); scope.cancel() }
    }

    @Test fun backgroundFreezesWalkSummaryResumeNeedsSetupAndRouteExitDisconnects() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store()
        val summary = GaitSummary(metrics(), "insufficient_data", emptyList(), true)
        var stops = 0; var connects = 0; var shown by mutableStateOf(true)
        val connection = WearableController(scope, { connects++ }, { stops++; response(gait("interrupted", summary = summary)) }, { response(gait("setup")) }, {}, { 0 })
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        try {
            compose.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { if (shown) GaitSessionScreen(connection, store, {}) }
            } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample(gait("active"))); owner.registry.currentState = Lifecycle.State.CREATED }
            compose.onNodeWithText("Interrupted walk summary").performScrollTo().assertIsDisplayed()
            assertEquals(summary, connection.state.value.gait?.summary); assertNull(connection.state.value.latest)
            compose.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
            assertEquals(1, connects); assertEquals(1, stops)
            compose.onNodeWithText("Start baseline walk").assertIsNotEnabled()
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()); shown = false }
            compose.waitUntil(5000) { connection.state.value.status == WearableStatus.disconnected }
            assertEquals(2, stops)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun homeOpensGaitAndBackReturnsWithConnectionCleanup() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); val store = store(); var stops = 0
        val connection = WearableController(scope, {}, { stops++; null }, { response(gait("setup")) }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { RehabApp(connection, store) } }
            compose.onNodeWithText("Gait analysis").performScrollTo().performClick()
            compose.onNodeWithText("Back to Home").assertIsDisplayed()
            compose.onNodeWithText("Gait sensor setup").assertExists()
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sample()) }
            compose.onNodeWithText("Back to Home").performClick()
            compose.onNodeWithText("Your session").assertExists()
            assertTrue(stops >= 1); assertEquals(WearableStatus.disconnected, connection.state.value.status)
            compose.onNodeWithText("Gait analysis").performScrollTo().performClick()
            compose.onNodeWithText("Back to Home").assertIsDisplayed()
            compose.onNodeWithText("Confirm gait setup").assertIsNotEnabled()
        } finally { store.close(); scope.cancel() }
    }
}
