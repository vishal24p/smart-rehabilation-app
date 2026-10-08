package com.example.rehab_monitor

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.rehab_monitor.ui.RehabApp
import com.example.rehab_monitor.ui.RehabTheme
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.UUID

class NativeAppTest {
    @get:Rule val compose = createComposeRule()
    @Test fun firstLaunchShowsThreeDestinationsAndEmptyStorage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RehabStore(ExerciseReferenceStore(context, "native_empty_${UUID.randomUUID()}.db"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            assertTrue(store.loadReferences().isEmpty())
            assertTrue(store.loadSessions().isEmpty())
            assertNull(store.loadGait())
            val controller = WearableController(scope, {}, { null }, { error("No sensor connected") }, {}, { 0 })
            compose.setContent { RehabTheme { RehabApp(controller, store) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("No sessions yet").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("Home", "Sensors", "Settings")) compose.onNode(hasText(label) and isSelectable()).assertIsDisplayed()
            compose.onNode(hasText("Register") and isSelectable()).assertDoesNotExist()
            compose.onNodeWithText("No sessions yet").assertIsDisplayed()
            compose.onNodeWithText("Start session").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("78%").assertDoesNotExist()
            compose.onNodeWithText("Gait analysis").performScrollTo().performClick()
            compose.onNodeWithText("Gait sensor setup").assertExists()
            assertTrue(store.loadSessions().isEmpty())
        } finally { store.close(); scope.cancel() }
    }
    @Test fun existingVersionFourDatabaseReloadsThroughNativeModels() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "native_reload_${UUID.randomUUID()}.db"
        val reference = ExerciseReference("squat", 70.0, 42.0, 10.0, "2026-10-06T06:00:00Z")
        val session = WorkoutSession("saved", Instant.parse("2026-10-06T12:00:00Z"))
        ExerciseReferenceStore(context, name).use { native ->
            native.save(reference.toJson())
            native.saveSettings(AppSettings("left", repTargets = mapOf("squat" to 20, "sit_to_stand" to 5)).toJson())
            native.saveSession(session.toJson())
            assertEquals(4, native.readableDatabase.version)
        }
        val store = RehabStore(ExerciseReferenceStore(context, name))
        try {
            assertEquals(listOf(reference), store.loadReferences())
            assertEquals("left", store.loadSettings().injuredLeg)
            assertEquals(20, store.loadSettings().repTargets["squat"])
            assertEquals(listOf(session), store.loadSessions())
        } finally { store.close() }
    }

    @Test fun settingsChildRetainsRecordingAndFormAcrossRailAndBottomResize() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RehabStore(ExerciseReferenceStore(context, "native_resize_${UUID.randomUUID()}.db"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var wide by mutableStateOf(true)
        var starts = 0
        var stops = 0
        val connection = WearableController(scope, {}, { stops++; null }, {
            if (it["action"] == "thigh_cancel") return@WearableController JSONObject(RehabAnalytics(RehabState.setup, null, 0.0,
                thigh = ThighAnalytics("idle")).toJson()).toString()
            starts++; assertEquals("sit_to_stand", (it["config"] as Map<*, *>)["exercise_id"])
            JSONObject(RehabAnalytics(RehabState.setup, null, 0.0,
                thigh = ThighAnalytics("zeroing", "sit_to_stand", zeroProgress = .4)).toJson()).toString()
        }, {}, { 0 })
        fun tab(label: String) = compose.onNode(hasText(label) and isSelectable())
        try {
            compose.setContent { RehabTheme {
                val density = context.resources.displayMetrics.widthPixels / if (wide) 700f else 390f
                CompositionLocalProvider(LocalDensity provides Density(density)) { RehabApp(connection, store) }
            } }
            tab("Settings").performClick()
            assertTrue(tab("Home").fetchSemanticsNode().boundsInRoot.center.y < tab("Settings").fetchSemanticsNode().boundsInRoot.center.y)
            compose.waitUntil(5000) { compose.onAllNodes(hasTestTag("squat-rep-target") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("squat-rep-target").performScrollTo().performTextReplacement("14")
            compose.onNodeWithText("Register exercise").performScrollTo().performClick()
            compose.onNodeWithText("Back to Settings").assertIsDisplayed()
            tab("Home").assertDoesNotExist()
            compose.onNodeWithText("Sensor details").assertDoesNotExist()
            compose.onNodeWithText("Squat").performScrollTo().performClick()
            compose.onNodeWithText("Sit-to-stand").performClick()
            compose.runOnIdle {
                connection.connect()
                connection.acceptEvent(JSONObject(SensorSample(1, false, listOf(0.0, 0.0, 1.0),
                    listOf(0.0, 0.0, 0.0), null, null, 12, null, true).toJson() + mapOf("type" to "sample")).toString())
            }
            compose.onNodeWithText("Record reference").performScrollTo().performClick()
            compose.onNodeWithText("Stand still").performScrollTo().assertIsDisplayed()
            compose.runOnIdle { wide = false }
            tab("Home").assertDoesNotExist()
            compose.onNodeWithText("Back to Settings").assertExists()
            compose.onNodeWithText("Sit-to-stand").assertExists()
            compose.onNodeWithText("Stand still").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Cancel recording").assertExists()
            assertEquals(1, starts)
            assertEquals(0, stops)
            assertEquals(WearableStatus.live, connection.state.value.status)
            compose.runOnIdle { wide = true }
            compose.onNodeWithText("Stand still").performScrollTo().assertIsDisplayed()
            assertEquals(1, starts)
            assertEquals(0, stops)
            compose.onNodeWithText("Back to Settings").performScrollTo().performClick()
            tab("Settings").assertIsSelected()
            compose.onNodeWithText("Register exercise").assertIsDisplayed()
            compose.onNodeWithTag("squat-rep-target").assertTextContains("14")
            assertEquals(0, stops)
            assertTrue(store.loadReferences().isEmpty())
            compose.runOnIdle { wide = false }
            assertEquals(tab("Home").fetchSemanticsNode().boundsInRoot.center.y,
                tab("Settings").fetchSemanticsNode().boundsInRoot.center.y, 1f)
            tab("Sensors").performClick()
            compose.onNodeWithText("Sensor details").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Register exercise").assertDoesNotExist()
            assertEquals(WearableStatus.disconnected, connection.state.value.status)
            assertTrue(stops >= 1)
        } finally { store.close(); scope.cancel() }
    }
}
